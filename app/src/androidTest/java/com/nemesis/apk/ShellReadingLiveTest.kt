package com.nemesis.apk

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom

/** Opt-in on the authorized free demo only. One new composer message, no replay. All media here are new artificial fixtures. */
@RunWith(AndroidJUnit4::class)
class ShellReadingLiveTest {
    private fun nodes(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(nodes(v.getChildAt(i)))}
    @Test fun programLookupAndReadingFromComposer(){
        val ins=InstrumentationRegistry.getInstrumentation();val c=ins.targetContext;assumeTrue(InstrumentationRegistry.getArguments().getString("harborLive")=="true" && c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE!=0 && File(c.filesDir,".harbor-public-preview").isFile && File(c.filesDir,".shell-vm-private").isFile)
        check(InferenceStore.engine(c)==InferenceStore.TH && InferenceStore.selected(c)=="mimo-v2.6-flash:free" && InferenceStore.hasKey(c));val model=requireNotNull(InferenceStore.model(c));val mods=model.optJSONArray("modalities");val advertised=mods?.let{(0 until it.length()).map{i->it.getString(i)}}.orEmpty();val cfg=InferenceStore.tuning(c)
        // Provision only this public demo's supported vision default. Never override an explicit opt-out or switch models.
        val imageCase=InstrumentationRegistry.getArguments().getString("exercise")=="code-image";val mode=if(imageCase)"code" else "work"
        val supported="image" in advertised || (imageCase && mods==null && InstrumentationRegistry.getArguments().getString("allowUndeclaredImages")=="true")
        if(supported && !cfg.has("images"))InferenceStore.update(c,InferenceStore.selected(c),cfg.put("images",true));val vision=supported && cfg.optBoolean("images")
        if(imageCase && !vision){ins.sendStatus(0,Bundle().apply{putString("verification","Vision non autorisée (catalogue ou option explicite) : aucun envoi.")});assumeTrue(false)}
        val a=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) as MainActivity
        val m=Python.getInstance().getModule("mobile_agent");val j=Python.getInstance().getModule("json");val sid=JSONObject(m.callAttr("create_session",mode).toString()).getString("id");val label=(if(imageCase)"Essai image Code " else "Essai atelier ")+java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.ROOT).format(java.util.Date());val numbers=SecureRandom();val paper=(10000+numbers.nextInt(40000)).toString();val pixel=(50000+numbers.nextInt(40000)).toString()
        try{assertTrue(JSONObject(m.callAttr("rename_session",sid,label).toString()).getBoolean("ok"));val root=File(m.callAttr("workspace_prepare",sid).toString());if(!imageCase){val args=JSONObject().put("filename","fiche-test.pdf").put("title","Fiche de vérification").put("paragraphs",org.json.JSONArray().put("Code de la fiche : $paper."));val result=m.callAttr("_dispatch_agent_tool","work",sid,"create_pdf",j.callAttr("loads",args.toString()),m.callAttr("_agent_inventory","work",sid));assertTrue(JSONObject(j.callAttr("dumps",result).toString()).getBoolean("verified"))}
            if(vision){val bmp=Bitmap.createBitmap(600,220,Bitmap.Config.ARGB_8888);val cv=Canvas(bmp);cv.drawColor(Color.WHITE);cv.drawText(pixel,42f,150f,Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=100f;typeface=Typeface.create("sans-serif",Typeface.BOLD)});File(root,"carte-test.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)};bmp.recycle()}
            val prompt=if(imageCase)"Vérifie avec Bash le chemin de Node dans ce projet. Ouvre ensuite carte-test.png avec read_file, lis sur l’image le nombre imprimé et donne le chemin mesuré et le nombre. N’installe rien." else "Vérifie avec le shell si sed et nemesis_inexistant_42 sont dans ton PATH. N’installe rien. Lis ensuite fiche-test.pdf"+(if(vision)" et carte-test.png" else "")+" avec read_file. Donne le résultat de la vérification et le code que tu lis dans chaque fichier."
            val show=MainActivity::class.java.getDeclaredMethod("showChat",String::class.java).apply{isAccessible=true};ins.runOnMainSync{show.invoke(a,sid)};awaitChat(a);ins.runOnMainSync{assertNull(JobRunner.busySession);assertEquals(InferenceStore.TH,InferenceStore.engine(c));val v=a.findViewById<EditText>(R.id.chat_input);assertEquals("",v.text.toString());v.setText(prompt);nodes(a.window.decorView).single{it.isClickable && it.isShown && it.contentDescription=="Envoyer le message"}.performClick();assertEquals(sid,JobRunner.busySession)}
            val until=SystemClock.elapsedRealtime()+155000;while(JobRunner.busySession==sid && SystemClock.elapsedRealtime()<until)Thread.sleep(160);assertNull("Envoi éventuellement soumis : ne pas rejouer",JobRunner.busySession)
            val rows=JSONObject(m.callAttr("get_session",sid).toString()).getJSONArray("messages");val data=(0 until rows.length()).map{rows.getJSONObject(it)};assertEquals(1,data.count{it.optString("role")=="user"});assertEquals(prompt,data.first().getString("text"));val tools=data.filter{it.optString("role")=="tool"}.map{JSONObject(it.getString("text"))};val names=tools.map{it.getString("name")};val last=data.last();assertEquals("Tour $label · $names · "+last.optString("text").take(180),"final",last.optString("phase"));val answer=last.getString("text");val shell=tools.filter{it.getString("name")=="bash"};if(imageCase){assertTrue(shell.any{it.getJSONObject("result").optString("executor")=="alpine-vm" && it.getJSONObject("result").optString("output").contains("/node")});assertTrue(answer.contains("/node"))}else{assertTrue(shell.any{it.getJSONObject("result").optString("executor")=="alpine-vm" && it.getJSONObject("result").optString("output").contains("/sed")});assertTrue(shell.any{it.getJSONObject("parameters").getString("command").contains("nemesis_inexistant_42")});assertTrue(answer.contains("sed",true) && answer.contains("nemesis_inexistant_42",true));assertTrue("Code PDF effectivement lu",answer.contains(paper));assertTrue(tools.any{it.getString("name")=="read_file" && it.getJSONObject("result").optString("content").contains(paper)})}
            if(vision){assertTrue(tools.any{it.getString("name")=="read_file" && it.getJSONObject("result").optBoolean("media_prepared")});assertTrue("Chiffres lus dans les pixels",answer.contains(pixel))}
            ins.sendStatus(0,Bundle().apply{putString("verification","$label · $names · "+(if(imageCase)"Node trouvé dans Bash" else "sed et absent vérifiés, code PDF relu")+(if(vision)", chiffres aléatoires de l’image également lus" else ", vision non annoncée ou désactivée (non testée en ligne)")+" ; un envoi.")})
        }finally{ins.runOnMainSync{a.finish()}}
    }
}
