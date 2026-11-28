package com.nemesis.apk

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ProjectScopeInstrumentedTest {
    private fun nodes(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(nodes(v.getChildAt(i)))}
    @Test fun actualMenuFiltersAndTwoThreadsShareOnlyTheirProjectDisk(){
        val ins=InstrumentationRegistry.getInstrumentation();val c=ins.targetContext;assumeTrue(File(c.filesDir,".shell-vm-private").isFile)
        val a=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) as MainActivity
        val py=Python.getInstance();val m=py.getModule("mobile_agent");val j=py.getModule("json");val tag="Tiroir-"+UUID.randomUUID().toString().take(9);val ps=mutableListOf<String>();val standalone=mutableListOf<String>()
        fun project(n:String)=JSONObject(m.callAttr("project_create","$tag $n").toString()).getString("id").also{ps+=it}
        fun session(n:String,mode:String,p:String?=null):String {val id=JSONObject(m.callAttr("create_session",mode,p).toString()).getString("id");if(p==null)standalone+=id;check(JSONObject(m.callAttr("rename_session",id,"$tag $n").toString()).getBoolean("ok"));return id}
        fun tool(sid:String,n:String,vararg pairs:Pair<String,Any>):JSONObject{val args=JSONObject();for((k,v)in pairs)args.put(k,v);val r=m.callAttr("_dispatch_agent_tool","code",sid,n,j.callAttr("loads",args.toString()),m.callAttr("_agent_inventory","code",sid));return JSONObject(j.callAttr("dumps",r).toString()).also{assertTrue(it.optString("error",it.optString("output").take(160)),it.optBoolean("success"))}}
        fun ui(f:()->Unit)=ins.runOnMainSync(f)
        fun await(label:String,f:()->Boolean){val until=SystemClock.elapsedRealtime()+7000;var done=false;while(!done&&SystemClock.elapsedRealtime()<until){ui{done=f()};if(!done)Thread.sleep(45)};assertTrue(label,done)}
        fun byDesc(label:String)=nodes(a.window.decorView).first{it.isShown && it.isClickable && it.contentDescription?.toString()==label}
        fun drawer(){ui{if(a.findViewById<View>(R.id.sidebar_search)==null)byDesc("Ouvrir le menu").performClick()};await("Tiroir visible"){a.findViewById<View>(R.id.sidebar_search)?.isShown==true}}
        fun nav(label:String){drawer();ui{byDesc(label).performClick()};ins.waitForIdleSync();drawer()}
        fun query()=a.findViewById<EditText>(R.id.sidebar_search)
        fun checkList(search:String,ids:Set<String>){ui{query().setText(search)};await("Liste filtrée : $search"){val list=a.findViewById<ListView>(R.id.sidebar_threads);(0 until list.count).map{(list.adapter.getItem(it)as JSONObject).getString("id")}.toSet()==ids}}
        try{
            val work=session("Agent","work");val code=session("Code","code");val p=project("A");val q=project("B");val first=session("P1","code",p);val second=session("P2","code",p);val other=session("Q1","code",q)
            tool(first,"bash","command" to "printf projet >/root/nemesis-projet; printf commun > partage.txt");tool(first,"write_file","path" to "test_calcul.py","content" to "import unittest\nclass Calcul(unittest.TestCase):\n    def test_somme(self): self.assertEqual(3+4,7)\n");assertEquals("projet/commun",tool(second,"bash","command" to "printf '%s/%s' \"\$(cat /root/nemesis-projet)\" \"\$(cat partage.txt)\"").getString("output"));val suite=tool(second,"test_project","runner" to "unittest");assertTrue(suite.getString("output").contains("Ran 1 test"));tool(other,"bash","command" to "test ! -e /root/nemesis-projet && test ! -e partage.txt")
            nav("Agent");checkList(tag,setOf(work));ui{query().setText("$tag Agent")};nav("Code");ui{assertFalse(query().text.toString().contains(tag))};checkList(tag,setOf(code));nav("Projets");checkList(tag,setOf(first,second,other));ui{byDesc("Fermer le menu").performClick();val txt=nodes(a.window.decorView).first{it is TextView && it.text=="$tag A"};var v:View=txt;while(!v.isClickable)v=v.parent as View;v.performClick()};drawer();checkList(tag,setOf(first,second));nav("Agent");ui{assertEquals("$tag Agent",query().text.toString())};checkList("$tag Agent",setOf(work));ins.sendStatus(0,Bundle().apply{putString("verification","Vrai tiroir : Agent 1, Code 1, Projets 3, projet A 2, recherche Agent restaurée. Deux fils du même projet : fichier et /root partagés, unittest 1/1 ; autre projet vierge.")})
        }finally{ui{a.finish()};for(p in ps)m.callAttr("project_delete",p);for(id in standalone)m.callAttr("delete_session",id)}
    }
}
