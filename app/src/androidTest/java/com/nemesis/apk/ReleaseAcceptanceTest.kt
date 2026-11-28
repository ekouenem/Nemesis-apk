package com.nemesis.apk

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.system.Os
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.nemap.android.EmbeddedRuntime
import com.nemap.android.web.WebViewHost
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in only: disposable image with no account, no provider egress, and no preinstalled Alpine. */
@RunWith(AndroidJUnit4::class)
class ReleaseAcceptanceTest {
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val args get() = InstrumentationRegistry.getArguments()

    private fun disposableContext(): Context {
        assumeTrue(args.getString("releaseSandbox") == "true")
        val c = ins.targetContext
        check(!File(c.filesDir, ".harbor-public-preview").exists())
        assertEquals(0, c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE)
        return c
    }

    private fun proof(message: String) = ins.sendStatus(0, Bundle().apply { putString("proof", message) })
    private fun PyObject.json(name: String, vararg argv: Any) = JSONObject(callAttr(name, *argv).toString())

    private fun models(port: Int, authorized: Boolean): Int {
        val url = URL("http://127.0.0.1:$port/v1/models")
        val h = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        return try {
            h.connectTimeout = 10000; h.readTimeout = 10000
            if (authorized) h.setRequestProperty("Authorization", "Bearer " + EmbeddedRuntime.token())
            val status = h.responseCode
            if (authorized && status == 200) {
                val body = h.inputStream.bufferedReader().use { it.readText() }
                assertTrue(JSONObject(body).getJSONArray("data").length() > 0)
            }
            status
        } finally { h.disconnect() }
    }

    @Test fun embeddedNemApiOnLocalBlankPage() {
        val c = disposableContext()
        assertEquals(InferenceStore.NEM, InferenceStore.engine(c))
        assertFalse(EmbeddedRuntime.enabled)
        try {
            ins.runOnMainSync { WebViewHost.load("about:blank") }
            assertTrue(InferenceStore.select(c, InferenceStore.OFF))
            AgentRuntimeBootstrap.prepareSelectedProvider(c)
            assertFalse(EmbeddedRuntime.enabled)
            assertTrue(InferenceStore.select(c, InferenceStore.NEM))
            // Start heavy WebView construction on the main thread, as in the normal UI.
            ins.runOnMainSync { AgentRuntimeBootstrap.prepareSelectedProvider(c) }
            assertTrue(EmbeddedRuntime.enabled)
            val port = EmbeddedRuntime.port(); assertTrue(port > 0)
            assertTrue(models(port, false) in setOf(401, 403)); assertEquals(200, models(port, true))
            AgentRuntimeBootstrap.initialize(c)
            val agent = Python.getInstance().getModule("mobile_agent")
            assertEquals(port, agent["_PORT"]!!.toInt())
            ins.runOnMainSync { EmbeddedRuntime.stop() }
            AgentRuntimeBootstrap.initialize(c) // already-configured Python must recover its endpoint
            assertEquals(port, agent["_PORT"]!!.toInt()); assertEquals(200, models(port, true))
            assertEquals("about:blank", WebViewHost.currentUrl)
            proof("NemApi: default, OFF, local WebView, authenticated models 200, unauthenticated denied, Python bridge resumed.")
        } finally {
            ins.runOnMainSync { EmbeddedRuntime.stop() }
            InferenceStore.select(c, InferenceStore.NEM)
        }
    }

    /** Local gated turn: no provider request. Exercise the real JobRunner and Android services. */
    @Test fun idleBackgroundAndWake() {
        val c=disposableContext(); assertEquals(27,Build.VERSION.SDK_INT)
        val nm=c.getSystemService(android.app.NotificationManager::class.java)
        fun notice(id:Int)=nm.activeNotifications.any { it.id==id }
        fun until(label:String,f:()->Boolean){
            val end=SystemClock.elapsedRealtime()+60000
            while(!f() && SystemClock.elapsedRealtime()<end)SystemClock.sleep(150)
            assertTrue(label,f())
        }
        ins.runOnMainSync { WebViewHost.load("about:blank") }
        val open=android.content.Intent(c,MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        val activity=ins.startActivitySync(open) as MainActivity
        assertFalse(EmbeddedRuntime.enabled);assertFalse(notice(4101));assertFalse(notice(4103))
        assertNull(c.getSystemService(android.app.job.JobScheduler::class.java).getPendingJob(4102))
        val py=Python.getInstance();val m=py.getModule("mobile_agent"); val old=m["send"]!!
        val globals=py.getBuiltins().callAttr("dict")
        py.getBuiltins().callAttr("exec", """
            import threading,json
            gate=threading.Event(); started=threading.Event()
            def send(*args):
                started.set()
                return json.dumps({'ok':gate.wait(180)})
        """.trimIndent(),globals)
        val gate=globals.callAttr("__getitem__","gate");val started=globals.callAttr("__getitem__","started")
        var done=java.util.concurrent.CountDownLatch(1); var ok=false
        fun begin(){ins.runOnMainSync { assertTrue(JobRunner.start(c,"release-local-turn","local-test","[]","local-test",onComplete={success,_->ok=success;done.countDown()})) };assertTrue(started.callAttr("wait",90).toBoolean());assertEquals(200,models(EmbeddedRuntime.port(),true))}
        try {
            m.put("send",globals.callAttr("__getitem__","send"))
            begin();assertFalse(notice(4101));assertFalse(notice(4103))
            ins.runOnMainSync { assertTrue(activity.moveTaskToBack(true)) }
            until("Android protects only the active background task") { notice(4103) && !AppTaskNotifications.foreground }
            assertTrue(EmbeddedRuntime.enabled);assertNotNull(JobRunner.busySession)
            gate.callAttr("set"); assertTrue(done.await(90,java.util.concurrent.TimeUnit.SECONDS));assertTrue(ok)
            until("Runtime, WebView and active task notification stop at idle") { !EmbeddedRuntime.enabled && !WebViewHost.isCreated && !notice(4103) }
            assertFalse(notice(4101));c.startActivity(open);until("Activity returned"){AppTaskNotifications.foreground};assertFalse(EmbeddedRuntime.enabled)
            started.callAttr("clear");done=java.util.concurrent.CountDownLatch(1);ok=false; begin();assertTrue(done.await(90,java.util.concurrent.TimeUnit.SECONDS));assertTrue(ok);assertEquals("about:blank",WebViewHost.currentUrl)
            proof("No idle notice or periodic job; task survived Home, completed, port and renderer released; next local request woke NemApi. No provider message.")
        } finally { gate.callAttr("set");m.put("send",old);ins.runOnMainSync { activity.finish() } }
    }

    private fun testTerminal(m: PyObject, sid: String) {
        val start = m.json("environment_terminal_start", "alpine", 80, 24, sid)
        assertTrue(start.optString("error"), start.getBoolean("success"))
        val terminal = start.getString("session_id")
        try {
            // Marker is constructed by printf: a PTY echo of the input is not proof.
            val command = "p=\$(python3 -c 'print(6*7)') && n=\$(node -e 'console.log(7*7)') && printf 'REL_%s_%s_%s_%s\\n' PTY \"\$(/sbin/apk --print-arch)\" \"\$p\" \"\$n\"\n"
            val data = Base64.encodeToString(command.toByteArray(), Base64.NO_WRAP)
            assertTrue(m.json("environment_terminal_write", terminal, data, "alpine").getBoolean("success"))
            val output = StringBuilder(); val until = SystemClock.elapsedRealtime() + 120000
            while (SystemClock.elapsedRealtime() < until && !output.contains("REL_PTY_armhf_42_49")) {
                val part = m.json("environment_terminal_read", terminal, "alpine")
                assertTrue(part.optString("error"), part.getBoolean("success"))
                output.append(String(Base64.decode(part.getString("output_b64"), Base64.DEFAULT)))
                if (part.optBoolean("closed")) break
                SystemClock.sleep(250)
            }
            assertTrue(output.toString().takeLast(500), output.contains("REL_PTY_armhf_42_49"))
        } finally { m.callAttr("environment_terminal_close", terminal, "alpine") }
    }

    /** Run only against the previous, signed APK on its own blank throwaway disk. */
    @Test fun seedPreviousArm32() {
        val c=disposableContext(); assertEquals(27,Build.VERSION.SDK_INT)
        assertEquals(21,c.packageManager.getPackageInfo(c.packageName,0).versionCode)
        val abi=AgentRuntimeBootstrap.processAbi();assertEquals("armeabi-v7a",abi)
        if (!Python.isStarted()) Python.start(AndroidPlatform(c))
        val py=Python.getInstance();val m=py.getModule("mobile_agent");val rt=py.getModule("proot_runtime")
        m.callAttr("configure",c.filesDir.absolutePath,-1,"","",c.applicationInfo.nativeLibraryDir,abi,"")
        val g=File(rt.callAttr("_target_path","alpine").toString());assertFalse(g.exists())
        val r=m.json("environment_install","alpine");assertTrue(r.optString("error"),r.optBoolean("toolchain_ready"))
        assertEquals("3",File(g,".nemesis-toolchain-v3").readText().trim());assertFalse(File(g,".nemesis-arm-execution-v1").exists())
        val sid=m.json("create_session","code").getString("id");m.callAttr("rename_session",sid,"Migration-"+sid)
        val sentinel=File(g,"home/nemesis/.release-acceptance-fixture");assertTrue(sentinel.createNewFile());sentinel.writeText(sid)
        c.getSharedPreferences("n171-recipe",Context.MODE_PRIVATE).edit().putString("sid",sid).putLong("inode",Os.stat(sentinel.path).st_ino).commit()
        proof("Original beta.17 code 21 created a signed armhf Alpine volume, a conversation and a private sentinel before package update.")
    }

    @Test fun nativeArm32Alpine() {
        val c = disposableContext(); val abi = AgentRuntimeBootstrap.processAbi()
        assertEquals("armeabi-v7a", abi); assertEquals(abi, Build.SUPPORTED_ABIS.first())
        assertTrue(Build.SUPPORTED_64_BIT_ABIS.isEmpty()); assertFalse(android.os.Process.is64Bit())
        assertTrue(Os.uname().machine in setOf("armv7l","armv8l")); assertEquals(27,Build.VERSION.SDK_INT); assertTrue(Build.VERSION.RELEASE.startsWith("8.1"))
        if (!Python.isStarted()) Python.start(AndroidPlatform(c))
        val py = Python.getInstance(); val m = py.getModule("mobile_agent"); val rt = py.getModule("proot_runtime")
        m.callAttr("configure", c.filesDir.absolutePath, -1, "", "", c.applicationInfo.nativeLibraryDir, abi, "")
        val lib = File(c.applicationInfo.nativeLibraryDir, "libproot.so")
        assertEquals(abi, rt.callAttr("_native_abi", lib.path).toString())
        assertEquals(22,c.packageManager.getPackageInfo(c.packageName,0).versionCode)
        val migration=args.getString("expectMigration")=="true"; val g=File(rt.callAttr("_target_path","alpine").toString())
        val pref=c.getSharedPreferences("n171-recipe",Context.MODE_PRIVATE);val previous=pref.getString("sid",null)
        fun sameVolumeAndSession(){
            assertNotNull(previous);val f=File(g,"home/nemesis/.release-acceptance-fixture");assertEquals(previous,f.readText())
            assertEquals(pref.getLong("inode",-1),Os.stat(f.path).st_ino)
            val rows=org.json.JSONArray(m.callAttr("list_sessions").toString());assertEquals(1,(0 until rows.length()).count{rows.getJSONObject(it).let{row->row.getString("id")==previous && row.getString("title")=="Migration-"+previous}})
        }
        if(migration){assertTrue(rt.json("status","alpine").getBoolean("installed"));assertFalse(File(g,".nemesis-arm-execution-v1").exists());sameVolumeAndSession()}
        val second = args.getString("expectInstalled") == "true"
        assertEquals("Start from an empty disposable profile", second, rt.json("status", "alpine").optBoolean("toolchain_ready"))
        proof("Android ${Build.VERSION.RELEASE} API ${Build.VERSION.SDK_INT}, ${Os.uname().machine}, kernel ${Os.uname().release}, app UID ${android.os.Process.myUid()}, native PRoot $abi. Start installation, reopen=$second.")
        val result = m.json("environment_install", "alpine")
        assertTrue(result.optString("error").takeLast(2200), result.optBoolean("installed") && result.optBoolean("toolchain_ready"))
        if(migration){assertTrue(result.getBoolean("tools_updated"));assertTrue(File(g,".nemesis-arm-execution-v1").isFile);sameVolumeAndSession()}
        val progress = m.json("environment_install_progress", "alpine")
        assertEquals("complete", progress.getString("phase")); assertEquals(100, progress.getInt("percent"))
        assertTrue(m.json("environment_install_log", "alpine").getString("log").contains("[verify]"))
        assertTrue(m.json("environment_set", "alpine").getBoolean("success"))
        val sid = m.json("create_session", "code").getString("id")
        try {
            val cmd = """
                set -e; pwd; cat /etc/alpine-release
                python3 -c 'import hashlib,sqlite3,struct,ssl; print("pointer=",struct.calcsize("P")*8); print("PY="+str(sum(x*x for x in range(5))))'
                printf 'print("STDIN="+str(6*7))\n' | python3 -
                d=${'$'}(mktemp -d); python3 -m venv --without-pip "${'$'}d/v"; "${'$'}d/v/bin/python" -c 'print("VENV="+str(6*7))'; rm -rf "${'$'}d"; python3 -m pip --version
                node -e 'const assert=require("node:assert"); assert.equal(require("node:fs").readFileSync("/etc/alpine-release","utf8").trim(),"3.22.8"); console.log("JS="+[1,2,3].reduce((a,b)=>a+b))'; npm --version; git --version
                apk --no-cache update && apk --no-cache add sqlite && sqlite3 :memory: 'SELECT 40+2;' | grep -qx 42 && echo APK_SQL_OK
            """.trimIndent()
            val resp = m.callAttr("_execute_bash", cmd, 360, sid)
            val got = JSONObject(py.getModule("json").callAttr("dumps", resp).toString())
            assertTrue(got.optString("error", got.optString("output")).takeLast(400), got.optBoolean("success"))
            val lines = got.getString("output")
            assertTrue(lines.contains("3.22.8")); assertTrue(lines.contains("pointer= 32")); assertTrue(lines.contains("git version"))
            for(marker in listOf("PY=30","STDIN=42","JS=6","VENV=42","APK_SQL_OK"))assertTrue(marker+": "+lines.takeLast(750),lines.lineSequence().any{it==marker})
            testTerminal(m, sid)
            proof("Alpine: real Python -c/stdin, venv, pip, JS and npm; signed apk update/add + SQLite=42; PTY REL_PTY_armhf_42_49. reopen=$second, migration=$migration")
        } finally { m.callAttr("delete_session", sid) }
    }
}
