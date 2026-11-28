package com.nemesis.apk

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android layout, database, pending→done and stream events. No provider traffic. */
@RunWith(AndroidJUnit4::class)
class TranscriptMotionTest {
    private fun nodes(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(nodes(v.getChildAt(i)))}
    @Test fun followPauseAnchorAndResumeAcrossToolsAndPagination(){
        val ins=InstrumentationRegistry.getInstrumentation();val ctx=ins.targetContext
        val a=ins.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val m=Python.getInstance().getModule("mobile_agent");val j=Python.getInstance().getModule("json");val sid=JSONObject(m.callAttr("create_session","code").toString()).getString("id")
        val busy=JobRunner::class.java.getDeclaredField("busySession").apply{isAccessible=true};val show=MainActivity::class.java.getDeclaredMethod("showChat",String::class.java).apply{isAccessible=true}
        fun await(why:String,f:()->Boolean){val end=SystemClock.elapsedRealtime()+9000;var yes=false;while(!yes && SystemClock.elapsedRealtime()<end){ins.runOnMainSync{yes=f()};if(!yes)Thread.sleep(60)};assertTrue(why,yes)}
        fun scroll()=a.findViewById<TranscriptScroll>(R.id.chat_timeline)
        fun has(t:String)=nodes(a.window.decorView).any{it is TextView && it.text.toString().contains(t)}
        try{
            for(i in 1..28)m.callAttr("_message",sid,"assistant","Repère $i. "+"Ligne de lecture du fil. ".repeat(10),1100)
            busy.set(JobRunner,sid);ins.runOnMainSync{show.invoke(a,sid)};awaitChat(a);await("Historique initial au bas du fil"){scroll().height>0 && scroll().scrollY>0 && !scroll().canScrollVertically(1)}
            val original=scroll();val composer=a.findViewById<EditText>(R.id.chat_input)
            m.callAttr("_set_live",sid,"Flux de réponse. ".repeat(110)+"FIN1");await("Suivi du flux quand le lecteur est au bas"){has("FIN1") && !original.canScrollVertically(1)}
            val args=j.callAttr("loads","{}");val key=m.callAttr("_tool_start",sid,"web_search",args).toString().toLong();m.callAttr("_set_live",sid,"");await("Une bande au lieu des commandes dans le fil"){original===scroll() && has("Action en cours…") && !original.canScrollVertically(1)}
            ins.runOnMainSync{nodes(a.window.decorView).first{it.contentDescription?.toString()?.startsWith("Afficher l’activité")==true}.performClick()}
            await("Les étapes se découvrent à la demande"){nodes(original).any{it.contentDescription=="Détails de l’outil web_search · en cours"}}
            ins.runOnMainSync{nodes(original).first{it.contentDescription=="Détails de l’outil web_search · en cours"}.performClick()}
            await("Le détail de la requête est ouvert"){has("Paramètres")}
            m.callAttr("_tool_finish",key,"web_search",args,j.callAttr("loads","{\"success\":true,\"results\":[]}"));await("Le détail ouvert reçoit le résultat réel"){has("0 résultat(s)") && has("Paramètres") && nodes(original).any{it.contentDescription=="Détails de l’outil web_search · terminé"}}
            ins.runOnMainSync{nodes(original).first{it.contentDescription?.toString()?.startsWith("Replier l’activité")==true}.performClick()}
            ins.runOnMainSync{
                // A real drag starts in the transcript, not in the composer or the overlay button.
                val t=SystemClock.uptimeMillis();fun event(action:Int,y:Float,dt:Long){val e=MotionEvent.obtain(t,t+dt,action,original.width*.35f,y,0);original.dispatchTouchEvent(e);e.recycle()}
                event(MotionEvent.ACTION_DOWN,70f,0);event(MotionEvent.ACTION_MOVE,140f,180);event(MotionEvent.ACTION_MOVE,355f,520);event(MotionEvent.ACTION_UP,355f,920)
                original.scrollTo(0,original.scrollY/2)
            }
            await("Le geste suspend le suivi"){!original.following && original.canScrollVertically(1)}
            lateinit var anchor:TranscriptScroll.Position;ins.runOnMainSync{anchor=original.mark()};assertTrue(anchor.message>0)
            for(i in 1..26)m.callAttr("_message",sid,"tool",JSONObject().put("name","étape_$i").put("parameters",JSONObject()).put("result",JSONObject().put("success",true)).toString());m.callAttr("_set_live",sid,"SUITE2 "+"texte ".repeat(150));await("Actions et texte ajoutés sous le lecteur"){has("27 actions effectuées") && !has("étape_26") && !a.findViewById<View>(R.id.chat_live).isShown}
            ins.runOnMainSync{assertSame(original,scroll());assertSame(composer,a.findViewById<EditText>(R.id.chat_input));assertEquals(anchor.message,original.mark().message);assertEquals(anchor.offset,original.mark().offset)}
            m.callAttr("_message",sid,"assistant","RÉPONSE FINALE",2400);busy.set(JobRunner,null);await("La fin réactive le même composeur sans déplacer le lecteur"){has("RÉPONSE FINALE") && composer.isEnabled && scroll()===original && scroll().mark().message==anchor.message && scroll().mark().offset==anchor.offset}
            ins.runOnMainSync{nodes(a.window.decorView).first{it.contentDescription=="Afficher les messages précédents"}.performClick()};awaitChat(a);await("L’ajout d’historique conserve le même message et son décalage"){has("Repère 1.") && scroll().mark().message==anchor.message && scroll().mark().offset==anchor.offset}
            ins.runOnMainSync{nodes(a.window.decorView).first{it.contentDescription=="Aller en bas de la discussion"}.performClick()};await("Reprise explicite du suivi"){scroll().following && !scroll().canScrollVertically(1)}
        }finally{busy.set(JobRunner,null);ins.runOnMainSync{a.finish()};m.callAttr("delete_session",sid)}
    }
    @Test fun rollingLiveExcerptDoesNotReplaceWordsBeingRead(){
        val ins=InstrumentationRegistry.getInstrumentation();val ctx=ins.targetContext
        val a=ins.startActivitySync(Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val m=Python.getInstance().getModule("mobile_agent");val sid=JSONObject(m.callAttr("create_session","work").toString()).getString("id");val busy=JobRunner::class.java.getDeclaredField("busySession").apply{isAccessible=true}
        fun await(f:()->Boolean){val end=SystemClock.elapsedRealtime()+8000;var done=false;while(!done && SystemClock.elapsedRealtime()<end){ins.runOnMainSync{done=f()};if(!done)Thread.sleep(75)};assertTrue("État de lecture attendu",done)}
        try{
            m.callAttr("_message",sid,"user","Question de lecture");m.callAttr("_set_live",sid,"Première partie du texte. ".repeat(600)+"FIN A");busy.set(JobRunner,sid)
            val show=MainActivity::class.java.getDeclaredMethod("showChat",String::class.java).apply{isAccessible=true};ins.runOnMainSync{show.invoke(a,sid)};awaitChat(a)
            val sc=a.findViewById<TranscriptScroll>(R.id.chat_timeline);val live=a.findViewById<TextView>(R.id.chat_live);await{live.text.endsWith("FIN A") && sc.scrollY>2*sc.height}
            var before="";var at=0;ins.runOnMainSync{sc.scrollBy(0,-sc.height);before=live.text.toString();at=sc.scrollY;assertFalse(sc.following)}
            m.callAttr("_set_live",sid,"Deuxième partie du texte. ".repeat(1000)+"FIN B");m.callAttr("_message",sid,"assistant","Réponse finale validée.",2000);busy.set(JobRunner,null)
            await{a.findViewById<EditText>(R.id.chat_input).isEnabled};ins.runOnMainSync{assertTrue(live.isShown);assertEquals(before,live.text.toString());assertEquals(at,sc.scrollY);nodes(a.window.decorView).first{it.contentDescription=="Aller en bas de la discussion"}.performClick()}
            await{!live.isShown && nodes(sc).any{it is TextView && it.text.toString()=="Réponse finale validée."} && sc.following && !sc.canScrollVertically(1)}
        }finally{busy.set(JobRunner,null);ins.runOnMainSync{a.finish()};m.callAttr("delete_session",sid)}
    }

}
