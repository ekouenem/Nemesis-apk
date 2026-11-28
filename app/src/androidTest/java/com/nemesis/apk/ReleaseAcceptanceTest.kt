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

    private fun testTerminal(m: PyObject, sid: String) {
        val start = m.json("environment_terminal_start", "alpine", 80, 24, sid)
        assertTrue(start.optString("error"), start.getBoolean("success"))
        val terminal = start.getString("session_id")
        try {
            // Marker is constructed by printf: a PTY echo of the input is not proof.
            val command = "printf 'REL_%s_%s\\n' PTY \"\$(/sbin/apk --print-arch)\"\n"
            val data = Base64.encodeToString(command.toByteArray(), Base64.NO_WRAP)
            assertTrue(m.json("environment_terminal_write", terminal, data, "alpine").getBoolean("success"))
            val output = StringBuilder(); val until = SystemClock.elapsedRealtime() + 120000
            while (SystemClock.elapsedRealtime() < until && !output.contains("REL_PTY_armhf")) {
                val part = m.json("environment_terminal_read", terminal, "alpine")
                assertTrue(part.optString("error"), part.getBoolean("success"))
                output.append(String(Base64.decode(part.getString("output_b64"), Base64.DEFAULT)))
                if (part.optBoolean("closed")) break
                SystemClock.sleep(250)
            }
            assertTrue(output.toString().takeLast(500), output.contains("REL_PTY_armhf"))
        } finally { m.callAttr("environment_terminal_close", terminal, "alpine") }
    }

    @Test fun nativeArm32Alpine() {
        val c = disposableContext(); val abi = AgentRuntimeBootstrap.processAbi()
        assertEquals("armeabi-v7a", abi); assertEquals(abi, Build.SUPPORTED_ABIS.first())
        assertTrue(Build.SUPPORTED_64_BIT_ABIS.isEmpty()); assertFalse(android.os.Process.is64Bit())
        assertTrue(Os.uname().machine.startsWith("armv7")); assertTrue(Build.VERSION.SDK_INT >= 26)
        if (!Python.isStarted()) Python.start(AndroidPlatform(c))
        val py = Python.getInstance(); val m = py.getModule("mobile_agent"); val rt = py.getModule("proot_runtime")
        m.callAttr("configure", c.filesDir.absolutePath, -1, "", "", c.applicationInfo.nativeLibraryDir, abi, "")
        val lib = File(c.applicationInfo.nativeLibraryDir, "libproot.so")
        assertEquals(abi, rt.callAttr("_native_abi", lib.path).toString())
        val second = args.getString("expectInstalled") == "true"
        assertEquals("Start from an empty disposable profile", second, rt.json("status", "alpine").optBoolean("toolchain_ready"))
        proof("Android API ${Build.VERSION.SDK_INT}, ${Os.uname().machine}, app UID ${android.os.Process.myUid()}, native PRoot $abi. Start installation, reopen=$second.")
        val result = m.json("environment_install", "alpine")
        assertTrue(result.optString("error").takeLast(2200), result.optBoolean("installed") && result.optBoolean("toolchain_ready"))
        val progress = m.json("environment_install_progress", "alpine")
        assertEquals("complete", progress.getString("phase")); assertEquals(100, progress.getInt("percent"))
        assertTrue(m.json("environment_install_log", "alpine").getString("log").contains("[verify]"))
        assertTrue(m.json("environment_set", "alpine").getBoolean("success"))
        val sid = m.json("create_session", "code").getString("id")
        try {
            val cmd = "set -e; pwd; cat /etc/alpine-release; id -un; python3 -c 'import struct; print(\"pointer=\",struct.calcsize(\"P\")*8)'; node --version; npm --version; git --version"
            val resp = m.callAttr("_execute_bash", cmd, 360, sid)
            val got = JSONObject(py.getModule("json").callAttr("dumps", resp).toString())
            assertTrue(got.optString("error", got.optString("output")).takeLast(400), got.optBoolean("success"))
            val lines = got.getString("output")
            assertTrue(lines.contains("3.22.8")); assertTrue(lines.contains("pointer= 32")); assertTrue(lines.contains("git version"))
            testTerminal(m, sid)
            proof("Alpine: completed, verified, selected; PTY armhf. " + lines.takeLast(240))
        } finally { m.callAttr("delete_session", sid) }
    }
}
