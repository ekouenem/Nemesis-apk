package com.nemesis.apk

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real Android dispatcher, private guest kernel, workspace round trip and live project server. No LLM. */
@RunWith(AndroidJUnit4::class)
class ShellWorkspaceInstrumentedTest {
    @Test fun shellProgramsCompilationAndPreviewAreRealAndScoped(){
        val ins=InstrumentationRegistry.getInstrumentation();val c=ins.targetContext;assumeTrue(File(c.filesDir,".shell-vm-private").isFile)
        val a=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val py=Python.getInstance();val m=py.getModule("mobile_agent");val json=py.getModule("json");val ids=mutableListOf<String>()
        fun create(mode:String):String=JSONObject(m.callAttr("create_session",mode).toString()).getString("id").also{ids+=it;m.callAttr("rename_session",it,"Test atelier $mode "+it.take(6))}
        fun tool(mode:String,sid:String,n:String,vararg kv:Pair<String,Any>):JSONObject{val args=JSONObject();for((k,v) in kv)args.put(k,v);val r=m.callAttr("_dispatch_agent_tool",mode,sid,n,json.callAttr("loads",args.toString()),m.callAttr("_agent_inventory",mode,sid));return JSONObject(json.callAttr("dumps",r).toString())}
        fun ok(r:JSONObject):JSONObject{assertTrue(r.optString("error",r.optString("output").take(160)),r.optBoolean("success"));return r}
        fun seen(n:AccessibilityNodeInfo?,word:String):Boolean{if(n==null)return false;if(n.text?.contains(word)==true||n.contentDescription?.contains(word)==true)return true;return (0 until n.childCount).any{seen(n.getChild(it),word)}}
        try{
            val work=create("work");val code=create("code")
            val run=ok(tool("work",work,"bash","command" to "set -eu\n[[ \$(sudo -n id -u) == 0 ]]\ncommand -v sed\ncommand -v nemesis_absent_fixture && exit 3\nprintf 'alpha\\nbeta\\n' | grep eta > resultat.txt\nprintf ok >/root/nemesis-persist-check\nprintf 'net=%s\\n' \"\$(ls /sys/class/net | sort | paste -sd, -)\"\nprintf 'default-route=%s\\n' \"\$(ip -4 route show default)\""));assertEquals("alpine-vm",run.getString("executor"));assertTrue(run.getString("output").contains("/sed"));val lines=run.getString("output").lines();val policy=run.getString("network_policy");assertTrue("Politique inconnue",policy in setOf("offline","development_https"));assertTrue("Interfaces conformes au profil annoncé",(if(policy=="development_https") "net=eth0,lo" else "net=lo") in lines);assertTrue("Pas de route Internet directe","default-route=" in lines);assertEquals("beta\n",ok(tool("work",work,"read_file","path" to "resultat.txt")).getString("content"));val absent=tool("work",work,"bash","command" to "command -v nemesis_absent_fixture");assertFalse(absent.getBoolean("success"));assertTrue(absent.toString(),absent.has("exit_code"));assertEquals(1,absent.getInt("exit_code"))
            ok(tool("work",work,"edit","path" to "resultat.txt","old_string" to "beta","new_string" to "gamma"));val matches=ok(tool("work",work,"grep","pattern" to "gamma")).getJSONArray("matches");assertTrue(matches.getString(0).contains("resultat.txt:1:"));assertEquals("gamma",ok(tool("work",work,"bash","command" to "cat resultat.txt")).getString("output").trim())
            ok(tool("code",code,"write_file","path" to "main.c","content" to "#include <stdio.h>\nint main(void){printf(\"%d\\n\",6*7);return 0;}\n"));val compiled=ok(tool("code",code,"bash","command" to "set -eu\ntest ! -e resultat.txt && test ! -e /root/nemesis-persist-check\nmkdir -p obj; gcc -Wall -Werror main.c -o obj/reponse; ./obj/reponse"));assertEquals("42",compiled.getString("output").trim());val exec=File(m.callAttr("workspace_root",code).toString(),"obj/reponse");assertTrue(exec.length()>1000 && exec.canExecute());assertTrue(exec.inputStream().use{it.read()==127})
            val show=MainActivity::class.java.getDeclaredMethod("showChat",String::class.java).apply{isAccessible=true};ins.runOnMainSync{show.invoke(a,code)};awaitChat(a)
            val sameConsole=JSONObject(m.callAttr("demo_console_run","alpine",code,"./obj/reponse").toString());assertEquals("42",ok(sameConsole).getString("output").trim())
            ok(tool("code",code,"write_file","path" to "assets/app.js","content" to "document.querySelector('h1').textContent = 'Aperçu local vérifié 427';"));ok(tool("code",code,"write_file","path" to "index.html","content" to "<!doctype html><meta charset=utf-8><title>Atelier</title><h1>Chargement</h1><script src=/assets/app.js></script>"));val start=ok(tool("code",code,"web_preview_start","path" to ".","port" to 8123,"command" to "python3 -m http.server 8123 --bind 127.0.0.1"));assertTrue(start.getBoolean("opened_in_app"));assertTrue(ok(tool("code",code,"web_preview_status")).getBoolean("running"));val fetched=JSONObject(m.callAttr("guest_preview_fetch",code,"/").toString());assertEquals(200,fetched.getInt("status"));assertTrue(String(android.util.Base64.decode(fetched.getString("data"),android.util.Base64.DEFAULT)).contains("/assets/app.js"))
            val until=SystemClock.elapsedRealtime()+12000;var page=false;while(!page&&SystemClock.elapsedRealtime()<until){page=seen(ins.uiAutomation.rootInActiveWindow,"vérifié 427");if(!page)Thread.sleep(160)};assertTrue("La page réelle du serveur doit être visible dans la WebView",page);ins.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);ok(tool("code",code,"web_preview_stop"));assertFalse(ok(tool("code",code,"web_preview_status")).getBoolean("running"));assertEquals("ok",ok(tool("work",work,"bash","command" to "cat /root/nemesis-persist-check","sync_workspace" to false)).getString("output"));ins.sendStatus(0,Bundle().apply{putString("verification","Agent : sudo UID 0, sed présent, témoin absent (code 1), pipe relu ; Code : GCC → 42, serveur Python/HTTP 200 affiché dans la WebView ; racines distinctes.")})
        }finally{ins.runOnMainSync{a.finish()};for(id in ids)m.callAttr("delete_session",id)}
    }
}
