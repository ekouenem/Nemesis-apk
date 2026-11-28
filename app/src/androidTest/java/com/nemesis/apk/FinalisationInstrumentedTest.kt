package com.nemesis.apk

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import java.io.File
import java.net.ProxySelector
import java.net.URI
import java.time.Instant
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in via the provisioned demo. No provider request, no real user's session, no secret reads. */
@RunWith(AndroidJUnit4::class)
class FinalisationInstrumentedTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val ctx get()=ins.targetContext
    @org.junit.Before fun requireOperatorOptIn(){
        org.junit.Assume.assumeTrue("Réservé à l’AVD de démo et à un essai explicitement demandé",InstrumentationRegistry.getArguments().getString("finalisation")=="true" && File(ctx.filesDir,".harbor-public-preview").isFile)
    }
    private fun localActivity():MainActivity {
        check(File(ctx.filesDir,".harbor-public-preview").isFile && File(ctx.filesDir,".automations-preview-v1").isFile)
        check(InferenceStore.engine(ctx)!=InferenceStore.NEM)
        return ins.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
    }
    private val store get()=Python.getInstance().getModule("mobile_agent")
    private fun args(vararg kv:Pair<String,Any>)=JSONObject().apply{for((k,v) in kv)put(k,v)}
    private fun tool(mode:String,sid:String,name:String,obj:JSONObject=JSONObject()):JSONObject {
        val j=Python.getInstance().getModule("json");return JSONObject(j.callAttr("dumps",store.callAttr("_dispatch_agent_tool",mode,sid,name,j.callAttr("loads",obj.toString()),store.callAttr("_agent_inventory",mode,sid))).toString())
    }
    private fun ok(r:JSONObject):JSONObject {assertTrue(r.optString("error","opération refusée"),r.optBoolean("success"));return r}
    private fun pending(id:String):Boolean {
        val i=Intent(ctx,AutomationReceiver::class.java).setAction("com.nemesis.apk.AUTOMATION_DUE").setData(Uri.Builder().scheme("nemesis").authority("automation").appendPath(id).build())
        return PendingIntent.getBroadcast(ctx,id.hashCode() and 0x7fffffff,i,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)!=null
    }
    @Test fun phoneAndBothGuestRoutes(){
        val a=localActivity();val ids=mutableListOf<String>()
        try {
            val uri=URI("https://docs.python.org/3/");val proxies=ProxySelector.getDefault().select(uri);assertTrue("Android n’utilise pas le proxy déclaré",proxies.any{it.address()?.toString()?.contains(":39181")==true});val h=uri.toURL().openConnection() as HttpsURLConnection
            try{h.connectTimeout=12000;h.readTimeout=12000;assertEquals(200,h.responseCode);assertTrue(h.inputStream.use{it.read(ByteArray(256))}>0)}finally{h.disconnect()}
            // Negative route check: a non-routable, unlisted name must be rejected by the proxy itself.
            java.net.Socket().use { socket->socket.connect(java.net.InetSocketAddress("127.0.0.1",39181),3000);socket.soTimeout=5500;socket.getOutputStream().write("CONNECT not-allowed.invalid:443 HTTP/1.1\r\nHost: not-allowed.invalid:443\r\n\r\n".toByteArray(Charsets.US_ASCII));assertTrue(socket.getInputStream().bufferedReader().readLine().startsWith("HTTP/1.1 403")) }
            for (mode in listOf("work","code")) {
                val id=JSONObject(store.callAttr("create_session",mode).toString()).getString("id");ids.add(id);store.callAttr("rename_session",id,"Contrôle réseau "+UUID.randomUUID())
                val env=ok(tool(mode,id,"runtime_info"));assertEquals("development_https",env.getJSONObject("network").getString("policy"));assertEquals("alpine-vm",env.getString("executor"));val cmd=if(mode=="work") "python3 -c 'import urllib.request; r=urllib.request.urlopen(\"https://docs.python.org/3/\",timeout=15); print(r.status, len(r.read(128)))'" else "npm --fetch-retries=0 --fetch-timeout=20000 view is-number@7.0.0 version --registry=https://registry.npmjs.org";val got=ok(tool(mode,id,"bash",args("command" to cmd,"timeout" to 36)));assertEquals(if(mode=="work") "200 128" else "7.0.0",got.getString("output").trim())
            }
            ins.sendStatus(0,Bundle().apply{putString("preuve","Android TLS 200 ; Agent HTTPS 200/128 octets ; Code npm 7.0.0, dans la VM.")})
        }finally{for(id in ids)store.callAttr("delete_session",id);ins.runOnMainSync{a.finish()}}
    }
    @Test fun alarmsFromBothModesAndNativeDelivery(){
        val a=localActivity();val sessions=mutableListOf<String>();val alarms=mutableListOf<String>();val prefs=ctx.getSharedPreferences("automation-alarms",Context.MODE_PRIVATE)
        try{
            for(mode in listOf("work","code"))sessions.add(JSONObject(store.callAttr("create_session",mode).toString()).getString("id"))
            for((index,mode) in listOf("work","code").withIndex()){
                val sid=sessions[index];store.callAttr("rename_session",sid,"Contrôle alarmes "+UUID.randomUUID());val caps=JSONArray(store.callAttr("capability_list",mode,sid).toString());val names=(0 until caps.length()).map{caps.getJSONObject(it).getString("name")}.toSet();assertTrue(listOf("now","schedule","list","pause","resume","cancel","delete").all{"automation_"+it in names});ok(tool(mode,sid,"automation_now"))
                val whenAt=Instant.now().plusSeconds(7200).epochSecond;val repeat=if(index==0)"none" else "daily";val scheduled=ok(tool(mode,sid,"automation_schedule",args("title" to "Rappel de contrôle","prompt" to "Rappel local de contrôle.","run_at" to Instant.ofEpochSecond(whenAt).toString(),"repeat" to repeat)));val id=scheduled.getString("id");alarms.add(id);assertTrue(pending(id));assertEquals(id,ok(tool(mode,sid,"automation_list")).getJSONArray("automations").getJSONObject(0).getString("id"));assertFalse(tool(if(index==0)"code" else "work",sessions[1-index],"automation_cancel",args("id" to id)).getBoolean("success"))
                // Real AlarmManager delivery -> real receiver/service. The canonical task is two hours
                // in the future, so the service must re-arm it, never call a model during this check.
                val pulse=System.currentTimeMillis()+1800;assertTrue(AutomationScheduler.schedule(id,pulse,repeat));val deadline=SystemClock.elapsedRealtime()+24000
                while(SystemClock.elapsedRealtime()<deadline && JSONObject(prefs.getString(id,"{}")!!).optLong("at")!=whenAt*1000)Thread.sleep(200)
                assertEquals("Le réveil Android doit relire la tâche et réarmer",whenAt*1000,JSONObject(prefs.getString(id,"{}")!!).optLong("at"));assertEquals(0,ok(tool(mode,sid,"automation_list")).getJSONArray("automations").getJSONObject(0).getInt("run_count"))
                ok(tool(mode,sid,"automation_pause",args("id" to id)));assertFalse(pending(id));ok(tool(mode,sid,"automation_resume",args("id" to id)));assertTrue(pending(id));ok(tool(mode,sid,"automation_cancel",args("id" to id)));assertFalse(pending(id));ok(tool(mode,sid,"automation_delete",args("id" to id)));assertEquals(0,ok(tool(mode,sid,"automation_list")).getJSONArray("automations").length())
            };ins.sendStatus(0,Bundle().apply{putString("preuve","Agent et Code : 7 outils, inscription, isolement du fil, vrai réveil et réarmement, pause/reprise/annulation/suppression. Aucun envoi IA.")})
        }finally{for(id in alarms)AutomationScheduler.cancel(id);for(sid in sessions)store.callAttr("delete_session",sid);ins.runOnMainSync{a.finish()}}
    }
    private fun tree(v:android.view.View):Sequence<android.view.View> = sequence {
        yield(v);if(v is android.view.ViewGroup)for(i in 0 until v.childCount)yieldAll(tree(v.getChildAt(i)))
    }
    @Test fun bothComposersScheduleAndCompleteInOriginalThread(){
        val a=localActivity();assertEquals(InferenceStore.TH,InferenceStore.engine(ctx));assertTrue(InferenceStore.hasKey(ctx));assertEquals("mimo-v2.6-flash:free",InferenceStore.selected(ctx));assertNull(JobRunner.busySession)
        val stamp=UUID.randomUUID().toString();val py=Python.getInstance();val b=py.builtins;val ns=b.callAttr("dict");ns.callAttr("__setitem__","marker",stamp)
        val disposable=mutableListOf<String>();val alarms=mutableListOf<String>()
        val fixture=ins.context.assets.open("alarms_provider_fixture.py").bufferedReader().use{it.readText()};b.callAttr("exec",fixture,ns)
        try {
            for((mode,label) in listOf("work" to "Agent","code" to "Code")){
                val prompt="Vérification temporaire $label $stamp : programme un rappel de lecture de l’heure.";var sid=""
                ins.waitForIdleSync();ins.runOnMainSync {
                    fun find(desc:String)=tree(a.window.decorView).firstOrNull{it.isShown && it.isClickable && it.contentDescription?.toString()==desc}
                    if(find(label)==null)requireNotNull(find("Ouvrir le menu")).performClick()
                    requireNotNull(find(label)).performClick();requireNotNull(find("Paramètres"));val input=a.findViewById<android.widget.EditText>(R.id.chat_input);assertEquals("",input.text.toString());input.setText(prompt);requireNotNull(find("Envoyer le message")).performClick();sid=requireNotNull(JobRunner.busySession)
                };disposable.add(sid)
                fun entries()=JSONObject(store.callAttr("automation_list",sid).toString()).getJSONArray("automations")
                var end=SystemClock.elapsedRealtime()+15000;while(SystemClock.elapsedRealtime()<end && JobRunner.busySession==sid)Thread.sleep(100)
                assertNull("Tour initial non terminé : ne pas le rejouer",JobRunner.busySession);val first=entries();assertEquals("Une seule tâche doit être créée",1,first.length());val id=first.getJSONObject(0).getString("id");alarms.add(id);assertTrue(pending(id));assertEquals("scheduled",first.getJSONObject(0).getString("status"))
                end=SystemClock.elapsedRealtime()+75000;var row=first.getJSONObject(0);while(SystemClock.elapsedRealtime()<end && row.optString("status") in listOf("scheduled","running")){Thread.sleep(250);row=entries().getJSONObject(0)}
                assertEquals("État final du vrai rappel Android", "completed",row.getString("status"));assertEquals(1,row.getInt("run_count"));val msg=JSONObject(store.callAttr("get_session",sid).toString());assertEquals(mode,msg.getString("mode"));val arr=msg.getJSONArray("messages");val rows=(0 until arr.length()).map{arr.getJSONObject(it)};assertEquals(2,rows.count{it.optString("role")=="user"});val traces=rows.filter{it.getString("role")=="tool"}.map{JSONObject(it.getString("text"))};assertEquals(listOf("automation_schedule","automation_now"),traces.map{it.getString("name")});assertTrue(traces.all{it.getJSONObject("result").getBoolean("success")});assertTrue(rows.last().getString("text").contains(stamp));assertEquals("final",rows.last().getString("phase"));assertFalse(pending(id))
                ins.sendStatus(0,Bundle().apply{putString("preuve","$label : compositeur → appel typé → alarme système → tâche exécutée une fois → heure réelle et réponse dans le fil d’origine. Réponse modèle simulée localement, aucun appel fournisseur.")})
            }
        }finally{
            for(id in alarms){AutomationScheduler.cancel(id);ctx.getSystemService(android.app.NotificationManager::class.java).cancel(AutomationSchedulerNotification.id(id))}
            for(sid in disposable){val list=JSONObject(store.callAttr("automation_list",sid).toString()).getJSONArray("automations");for(i in 0 until list.length())AutomationScheduler.cancel(list.getJSONObject(i).getString("id"));val root=File(store.callAttr("workspace_root",sid).toString());if(root.parentFile?.parentFile?.name=="volumes" && root.name.startsWith("Vérification temporaire") && root.list()?.isEmpty()==true)root.delete();store.callAttr("delete_session",sid)}
            ns.callAttr("__getitem__","release").call();ins.runOnMainSync{a.finish()}
        }
    }
    @Test fun hashCollisionDoesNotReplaceAnAlarm(){
        val c=ctx;AutomationScheduler.init(c);val prefix="check-"+UUID.randomUUID();val left=prefix+"Aa";val right=prefix+"BB";assertEquals(left.hashCode(),right.hashCode());try{for(id in listOf(left,right))assertTrue(AutomationScheduler.schedule(id,System.currentTimeMillis()+7200000,"none"));AutomationScheduler.cancel(left);assertTrue(pending(right));assertFalse(pending(left))}finally{AutomationScheduler.cancel(left);AutomationScheduler.cancel(right)}
    }
    @Test fun androidAtomicRootfsActivation(){
        val a=localActivity();val dir=File(ctx.cacheDir,"atomic-"+UUID.randomUUID());assertTrue(dir.mkdir());try{val src=File(dir,"new");val dst=File(dir,"active");assertTrue(src.mkdir());File(src,"version").writeText("fixture");Python.getInstance().getModule("proot_runtime").callAttr("_activate_rootfs",src.path,dst.path);assertEquals("fixture",File(dst,"version").readText())}finally{dir.deleteRecursively();ins.runOnMainSync{a.finish()}}
    }
}
