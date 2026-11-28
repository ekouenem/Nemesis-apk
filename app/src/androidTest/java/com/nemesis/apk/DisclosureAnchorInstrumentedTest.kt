package com.nemesis.apk

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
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
import kotlin.math.abs

/** Real taps and frame coordinates (not just performClick or the ScrollView's old numerical scrollY). */
@RunWith(AndroidJUnit4::class)
class DisclosureAnchorInstrumentedTest {
    private fun nodes(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(nodes(v.getChildAt(i)))}
    @Test fun openingBandAndSwitchingLongCommandsKeepsTappedControlInView(){
        val ins=InstrumentationRegistry.getInstrumentation();val a=ins.startActivitySync(Intent(ins.targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val py=Python.getInstance().getModule("mobile_agent");val sid=JSONObject(py.callAttr("create_session","work").toString()).getString("id")
        fun ui(f:()->Unit)=ins.runOnMainSync(f)
        fun y(v:View):Int{val q=IntArray(2);v.getLocationOnScreen(q);return q[1]}
        fun waitFor(what:String,p:()->Boolean){val until=SystemClock.elapsedRealtime()+9000;var ok=false;while(!ok&&SystemClock.elapsedRealtime()<until){ui{ok=p()};if(!ok)Thread.sleep(55)};assertTrue(what,ok)}
        fun sc()=a.findViewById<TranscriptScroll>(R.id.chat_timeline)
        fun head()=nodes(sc()).first{it.contentDescription?.toString()?.contains("l’activité · 6 commandes")==true}
        fun row(i:Int)=nodes(sc()).first{v->v.contentDescription?.toString()?.startsWith("Détails de l’outil bash")==true && nodes(v).any{it is TextView&&it.text.toString()=="repère-$i"}}
        fun center(v:View){sc().scrollBy(0,y(v)-y(sc())-sc().height/3)}
        fun tap(get:()->View):Int{var x=0f;var yy=0f;var before=0;ui{val v=get();val loc=IntArray(2);v.getLocationOnScreen(loc);before=loc[1];x=loc[0]+v.width/2f;yy=loc[1]+v.height/2f;assertTrue("Cible tactile dans le fil",yy>y(sc())&&yy<y(sc())+sc().height)};val now=SystemClock.uptimeMillis();for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){val e=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,x,yy,0);ins.sendPointerSync(e);e.recycle()};ins.waitForIdleSync();return before}
        try{
            repeat(8){py.callAttr("_message",sid,"user","Lecture $it");py.callAttr("_message",sid,"assistant","Une ancienne réponse. ".repeat(13),1200)}
            py.callAttr("_message",sid,"user","Vérifie ces six étapes.");py.callAttr("_message",sid,"assistant","Je consulte le journal.",null,null,"progress")
            for(i in 1..6){val t=JSONObject().put("name","bash").put("parameters",JSONObject().put("command","repère-$i")).put("result",JSONObject().put("success",true).put("output",("sortie numéro $i — "+"ligne de résultat ".repeat(8)+"\n").repeat(21)));py.callAttr("_message",sid,"tool",t.toString())};py.callAttr("_message",sid,"assistant","Vérification terminée.",1200,null,"final")
            val show=MainActivity::class.java.getDeclaredMethod("showChat",String::class.java).apply{isAccessible=true};ui{show.invoke(a,sid)};awaitChat(a);waitFor("Au bas du fil avant le premier tap"){sc().height>0 && !sc().canScrollVertically(1)}
            val h=tap{head()};waitFor("Bande ouverte"){nodes(sc()).any{it is TextView && it.text=="repère-6"}};ui{assertTrue("Bande : $h -> ${y(head())}",abs(y(head())-h)<=5);assertFalse(sc().following);center(row(1))}
            val r=tap{row(1)};waitFor("Sortie réelle"){nodes(sc()).any{it is TextView&&it.text=="Résultat"}};ui{assertTrue("Première commande : $r -> ${y(row(1))}",abs(y(row(1))-r)<=5);center(row(2))}
            val next=tap{row(2)};waitFor("Deuxième résultat"){nodes(sc()).any{it is TextView && it.text.startsWith("{") && it.text.contains("sortie numéro 2")}};Thread.sleep(200);ui{assertTrue("Changement d’étape : $next -> ${y(row(2))}",abs(y(row(2))-next)<=5);assertFalse(sc().following);ins.sendStatus(0,android.os.Bundle().apply{putString("ancre","Commande touchée : $next → ${y(row(2))} px, détail ouvert sans retour à la fin.")})}
            val close=tap{row(2)};waitFor("Étape refermée"){nodes(sc()).none{it is TextView&&it.isShown&&it.text=="Résultat"}};ui{assertTrue("Fermeture locale",abs(y(row(2))-close)<=5);sc().followEnd();assertFalse(sc().canScrollVertically(1))}
        }finally{ui{a.finish()};py.callAttr("delete_session",sid)}
    }
}
