package com.nemesis.apk

import android.content.Intent
import android.content.pm.ApplicationInfo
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

/** Opt-in only. Uses the real composer and its normal engine route; never reads, prints or provisions a key.
 * This leaves two clearly labelled demo conversations, not turns in an existing user discussion.
 */
@RunWith(AndroidJUnit4::class)
class HarborAgentLiveTest {
    private fun tree(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(tree(v.getChildAt(i)))
    }
    @Test fun fromComposersToDeviceAndBack() {
        val inst=InstrumentationRegistry.getInstrumentation();val ctx=inst.targetContext
        assumeTrue("Nécessite un accord explicite pour un essai réel", InstrumentationRegistry.getArguments().getString("harborLive")=="true")
        assumeTrue(ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && File(ctx.filesDir,".harbor-public-preview").isFile)
        val shellTask=InstrumentationRegistry.getArguments().getString("exercise")=="shell"
        val pdfTask=InstrumentationRegistry.getArguments().getString("exercise")=="pdf"
        val research=InstrumentationRegistry.getArguments().getString("exercise")=="research"
        val chosen=InstrumentationRegistry.getArguments().getString("demoMode") ?: "both"
        require(chosen in setOf("both","work","code"))
        fun checkRoute(){assertEquals(InferenceStore.TH,InferenceStore.engine(ctx)); assertEquals("mimo-v2.6-flash:free",InferenceStore.selected(ctx));assertTrue(InferenceStore.hasKey(ctx))}
        checkRoute()
        val a=inst.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) as MainActivity
        val m=Python.getInstance().getModule("mobile_agent"); val stamp=java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.ROOT).format(java.util.Date())
        try {
            for ((mode,label) in listOf("work" to "Agent","code" to "Code")) {
                if(chosen!="both" && chosen!=mode) continue
                if(pdfTask && mode!="work")continue
                val text=if(shellTask)"Essai logiciels $stamp — Dans ton environnement Linux, est-ce que sed et nemesis_inexistant_42 sont dans le PATH ? Fais la vérification et donne les résultats. N’installe rien." else if(pdfTask)"Essai PDF $stamp — Crée un PDF d’une page intitulé Préparer une réunion. Indique la date locale de l’appareil et trois étapes pratiques. Nomme le fichier fiche-reunion.pdf."
                    else if(research && mode=="work") "Essai recherche $stamp — Recherche sur le Web Alpine Linux distribution. Ouvre un résultat avec web_fetch, puis crée une note Word sources.docx avec deux faits vérifiés et l’URL de cette source. Cite le lien dans ta réponse."
                    else if(research) "Essai développement $stamp — Lis la page https://www.python.org/about/ avec web_fetch. Dans double.py, écris la fonction Python double(x) qui calcule x * 2. Avec run_python_tests vérifie 2 donnant 4 et -3 donnant -6, puis résume le résultat."
                    else "Essai $label $stamp — "+if(mode=="work") "Présente-toi en une phrase puis vérifie les informations système de ton environnement d’exécution. Donne la distribution, la version et le répertoire de travail mesurés." else "Vérifie ton environnement de développement. Crée temoin.json dans ton workspace avec le champ statut égal à ok. Vérifie la syntaxe du fichier avec l’outil disponible et donne le résultat."
                var sid="";inst.waitForIdleSync()
                inst.runOnMainSync {
                    checkRoute();assertNull(JobRunner.busySession)
                    fun find(s:String)=tree(a.window.decorView).firstOrNull{it.contentDescription?.toString()==s && it.isShown && it.isClickable}
                    if(find(label)==null) requireNotNull(find("Ouvrir le menu")).performClick()
                    requireNotNull(find(label)).performClick()
                    // Settings in the top bar identifies a draft, not a user's existing thread.
                    requireNotNull(find("Paramètres"));val input=a.findViewById<EditText>(R.id.chat_input);assertEquals("",input.text.toString());input.setText(text)
                    requireNotNull(find("Envoyer le message")).performClick();sid=requireNotNull(JobRunner.busySession)
                }
                val until=SystemClock.elapsedRealtime()+150000
                while(JobRunner.busySession==sid && SystemClock.elapsedRealtime()<until) Thread.sleep(180)
                assertNull("Tour non terminé ; ne pas rejouer", JobRunner.busySession)
                val session=JSONObject(m.callAttr("get_session",sid).toString());assertEquals(mode,session.getString("mode"));val msgs=session.getJSONArray("messages");val rows=(0 until msgs.length()).map{msgs.getJSONObject(it)}
                val tools=rows.filter{it.getString("role")=="tool"}.map{JSONObject(it.getString("text"))};val last=rows.last();val names=tools.map{it.getString("name")}
                val error=rows.lastOrNull{it.getString("role")=="error"}?.optString("text").orEmpty();assertTrue("Tour $label en échec ($names) : ${error.take(240)}",error.isEmpty())
                assertEquals("assistant",last.getString("role"));val answer=last.getString("text");assertEquals(1,rows.count{it.getString("role")=="user"});assertEquals(text,rows.first().getString("text"))
                if(shellTask){
                    val commands=tools.filter{it.getString("name")=="bash"};assertTrue("Probe Bash réelle requise : $names",commands.isNotEmpty());assertTrue(commands.all{it.getJSONObject("result").optString("executor")=="alpine-vm"});val evidence=commands.joinToString(" "){it.getJSONObject("result").optString("output")};assertTrue("Chemin mesuré de sed",evidence.contains("/sed"));assertTrue(commands.any{it.getJSONObject("parameters").getString("command").contains("nemesis_inexistant_42")});assertTrue(answer.contains("sed",true) && answer.contains("nemesis_inexistant_42",true));assertEquals("final",last.getString("phase"));inst.sendStatus(0,Bundle().apply{putString("verification","$label · $names · /bin/sed mesuré, programme témoin interrogé ; un seul envoi ; titre : Essai logiciels $stamp")});continue
                }
                if(pdfTask){
                    val made=tools.filter{it.optString("name")=="create_pdf" && it.getJSONObject("result").optBoolean("success")};assertEquals("Un seul PDF à remettre ; actions : $names",1,made.size)
                    val r=made.single().getJSONObject("result");assertTrue(r.getBoolean("verified"));val f=File(m.callAttr("workspace_root",sid).toString(),r.getString("path"));assertEquals("fiche-reunion.pdf",f.name);assertEquals(f.length(),r.getLong("bytes"));assertTrue(answer.contains(f.name,true));assertEquals("final",last.optString("phase"))
                    android.os.ParcelFileDescriptor.open(f,android.os.ParcelFileDescriptor.MODE_READ_ONLY).use{fd->android.graphics.pdf.PdfRenderer(fd).use{pdf->assertEquals(1,pdf.pageCount);pdf.openPage(0).use{pg->val bmp=android.graphics.Bitmap.createBitmap(595,842,android.graphics.Bitmap.Config.ARGB_8888);bmp.eraseColor(android.graphics.Color.WHITE);pg.render(bmp,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);var ink=0;for(y in 60 until 750 step 2)for(x in 48 until 550 step 2)if(android.graphics.Color.red(bmp.getPixel(x,y))<180)ink++;assertTrue("Page rendue avec contenu",ink>200);bmp.recycle()}}}
                    inst.sendStatus(0,Bundle().apply{putString("verification","Agent · $names · ${f.name} · ${f.length()} octets · page réellement rendue · un seul envoi utilisateur")});continue
                }
                if(research){
                    fun success(n:String)=tools.filter{it.optString("name")==n}.map{it.getJSONObject("result")}.firstOrNull{it.optBoolean("success")}
                    val page=success("web_fetch");assertNotNull("Pas de page lue : $names",page);requireNotNull(page);assertTrue(page.getString("content").length>80);val url=page.getString("url");assertTrue(url.startsWith("https://"));val root=File(m.callAttr("workspace_root",sid).toString())
                    if(mode=="work"){
                        val hits=requireNotNull(success("web_search")).getJSONArray("results");assertTrue(hits.length()>0);assertNotNull(success("create_document"));java.util.zip.ZipFile(File(root,"sources.docx")).use{z->val xml=z.getInputStream(z.getEntry("word/document.xml")).bufferedReader().readText();assertTrue(xml.contains("https://"))};assertTrue(answer.contains("https://"))
                    }else{val tested=requireNotNull(success("run_python_tests"));assertEquals(2,tested.optInt("passed"));assertTrue(File(root,"double.py").readText().contains("def double"))}
                    inst.sendStatus(0,Bundle().apply{putString("verification","$label · $names · ${java.net.URI(url).host} · "+(if(mode=="work")"document Word relu" else "2 tests Python WASI réussis"))});continue
                }
                val probe=tools.firstOrNull{it.getString("name")=="runtime_info"}?.optJSONObject("result")
                assertNotNull("Aucune mesure réelle ($names)",probe);requireNotNull(probe);assertTrue(probe.toString(),probe.optBoolean("probe_ran"));val facts=probe.getJSONObject("facts");assertEquals("alpine",facts.optString("ID"));assertEquals("/workspace",facts.optString("workspace"))
                if(mode=="work"){assertTrue(answer.contains("NEMESIS",true));assertTrue(answer.contains("Alpine",true));assertTrue(answer.contains(facts.getString("VERSION_ID")))} else {
                    assertTrue("Pas d’écriture réelle ($names)",tools.any{it.getString("name")=="write_file" && it.getJSONObject("result").optBoolean("success")})
                    assertTrue("Pas de validation syntaxique ($names)",tools.any{it.getString("name")=="check_syntax" && it.getJSONObject("result").optString("syntax")=="valid"});val root=File(m.callAttr("workspace_root",sid).toString());assertEquals("ok",JSONObject(File(root,"temoin.json").readText()).getString("statut"))
                }
                inst.sendStatus(0,Bundle().apply{putString("verification","$label : $names ; ${facts.optString("PRETTY_NAME")} ${facts.optString("VERSION_ID")}, ${facts.optString("architecture")}, ${facts.optString("workspace")}"+(if(mode=="code")" ; temoin.json relu : statut=ok" else ""))})
            }
        }finally{inst.runOnMainSync{a.finish()}}
    }
}
