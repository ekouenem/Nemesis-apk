package com.nemesis.apk

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** UI only: synthesize a long real DB journal, never invoke a provider or execute its commands. */
@RunWith(AndroidJUnit4::class)
class TurnPresentationInstrumentedTest {
    private fun nodes(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(nodes(v.getChildAt(i)))}
    @Test fun oneBandPerTurnAndCopyOnlyLastFinalInBothModes(){
        val ins=InstrumentationRegistry.getInstrumentation();val ctx=ins.targetContext;val a=ins.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val py=Python.getInstance();val m=py.getModule("mobile_agent");val j=py.getModule("json");val show=MainActivity::class.java.getDeclaredMethod("showChat",String::class.java).apply{isAccessible=true};val ids=mutableListOf<String>()
        fun views()=nodes(a.window.decorView)
        fun has(t:String)=views().any{it is TextView && it.text.toString()==t && it.isShown}
        fun await(why:String,f:()->Boolean){val until=SystemClock.elapsedRealtime()+9000;var ok=false;while(!ok && SystemClock.elapsedRealtime()<until){ins.runOnMainSync{ok=f()};if(!ok)Thread.sleep(60)};assertTrue(why,ok)}
        try{for(mode in listOf("work","code")){
            val id=JSONObject(m.callAttr("create_session",mode).toString()).getString("id");ids+=id
            fun say(role:String,text:String,phase:String=""){m.callAttr("_message",id,role,text,null,null,phase)}
            fun tool(n:String,arg:JSONObject,res:JSONObject){val input=j.callAttr("loads",arg.toString());val k=m.callAttr("_tool_start",id,n,input).toString().toLong();m.callAttr("_tool_finish",k,n,input,j.callAttr("loads",res.toString()))}
            say("user","Première question");tool("runtime_info",JSONObject(),JSONObject().put("success",true));say("assistant","Première réponse.","final");say("user","Prépare la fiche.");say("assistant","Je vais vérifier les données.","progress")
            for(i in 1..22){tool("bash",JSONObject().put("command","mesure-$i"),JSONObject().put("success",i!=5).put(if(i==5)"error" else "output",if(i==5)"Valeur manquante" else "Résultat observé $i"));if(i==2)say("assistant","Note publique intermédiaire.","progress")};tool("create_pdf",JSONObject().put("filename","fiche.pdf"),JSONObject().put("success",true).put("path","fiche.pdf"));say("assistant","La fiche est prête.","final")
            ins.runOnMainSync{show.invoke(a,id)};awaitChat(a)
            await("Une seule bande pour les 23 outils, même avec seulement 20 lignes brutes chargées"){views().count{it.id==R.id.activity_band}==1 && has("23 actions · 1 échec") && has("Prépare la fiche.") && has("Je vais vérifier les données.") && !has("mesure-1") && !has("Note publique intermédiaire.")}
            ins.runOnMainSync{assertFalse(views().any{it.contentDescription=="Outils disponibles pour cette discussion"});assertEquals(1,views().count{it.contentDescription=="Ouvrir le fichier fiche.pdf"});views().single{it.contentDescription=="Copier la réponse"}.performClick();assertEquals("La fiche est prête.",(ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!.getItemAt(0).text.toString());views().first{it.contentDescription?.toString()?.startsWith("Afficher l’activité")==true}.performClick()}
            await("Les premiers outils restent accessibles hors fenêtre ; vraies sorties, notes et erreurs"){has("mesure-1") && has("Résultat observé 1") && has("Valeur manquante") && has("Note publique intermédiaire.")}
            ins.runOnMainSync{views().first{it.contentDescription=="Détails de l’outil bash · échec"}.performClick()};await("Détail de la commande en échec"){has("Résultat") && views().any{it is TextView && it.text.toString().contains("\"success\": false")}}
            ins.runOnMainSync{views().first{it.contentDescription=="Suivantes ›"}.performClick()};await("Page suivante de la même bande"){has("mesure-22") && has("Création du PDF")}
            ins.runOnMainSync{views().first{it.contentDescription?.toString()?.startsWith("Replier l’activité")==true}.performClick();views().first{it.contentDescription=="Afficher les messages précédents"}.performClick()};awaitChat(a)
            await("Une bande par tour après ajout de l’historique ; une seule copie"){views().count{it.id==R.id.activity_band}==2 && views().count{it.contentDescription=="Copier la réponse"}==1 && has("Je vais vérifier les données.") && has("Première étape : vérifier l’environnement de travail.") && !has("Note publique intermédiaire.")}
        }}finally{ins.runOnMainSync{a.finish()};for(id in ids)m.callAttr("delete_session",id)}
    }
}
