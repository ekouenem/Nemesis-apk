package com.nemesis.apk

import android.content.Context
import android.view.View
import android.widget.EditText
import android.widget.ListView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConversationSidebarTest {
    @Test fun sidebarProjectsAndModesDoNotCrossEvenInSearch(){val ins=InstrumentationRegistry.getInstrumentation();ins.runOnMainSync{
        val a=JSONArray();fun item(id:String,mode:String,p:String?){a.put(JSONObject().put("id",id).put("title","Même titre $id").put("mode",mode).put("project_id",p?:JSONObject.NULL))};item("a","work",null);item("b","code",null);item("c","chat",null);item("d","code","p");item("e","code","q")
        fun ids(section:String,proj:String?=null):List<String>{val v=ConversationSidebar(ins.targetContext,section,null,ConversationSidebar.Position("Même"),{},{},{},null,section,proj);v.bind(a);val ad=v.findViewById<ListView>(R.id.sidebar_threads).adapter;return (0 until ad.count).map{(ad.getItem(it) as JSONObject).getString("id")}}
        assertEquals(listOf("a","c"),ids("agent"));assertEquals(listOf("b"),ids("code"));assertEquals(listOf("d","e"),ids("projects"));assertEquals(listOf("e"),ids("projects","q"))
    }}
    @Test fun spaceForHistoryOnPhoneTabletAndShortViewports(){
        val ins=InstrumentationRegistry.getInstrumentation();val ctx=ins.targetContext
        ins.runOnMainSync{
            val density=ctx.resources.displayMetrics.density;fun px(n:Int)=(density*n+.5f).toInt()
            val data=JSONArray();for(i in 0..119)data.put(JSONObject().put("mode",if(i%2==0)"work" else "code").put("id","test-$i").put("title","Discussion $i"))
            for((width,height) in listOf(320 to 568,300 to 780,300 to 284)){
                val sidebar=ConversationSidebar(ctx,"agent",null,ConversationSidebar.Position(),{},{},{},if(width==320)({}) else null);sidebar.bind(data)
                fun layout(){sidebar.measure(View.MeasureSpec.makeMeasureSpec(px(width),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(px(height),View.MeasureSpec.EXACTLY));sidebar.layout(0,0,px(width),px(height))};layout()
                val a=sidebar.findViewById<View>(R.id.sidebar_quick);val b=sidebar.findViewById<View>(R.id.sidebar_history);val c=sidebar.findViewById<View>(R.id.sidebar_tools)
                assertTrue(kotlin.math.abs(a.height-c.height)<=2);assertTrue(kotlin.math.abs(2*a.height-b.height)<=3);assertTrue(a.bottom<=b.top&&b.bottom<=c.top)
                val list=sidebar.findViewById<ListView>(R.id.sidebar_threads);assertEquals(60,list.count);assertTrue(list.canScrollVertically(1));list.setSelectionFromTop(33,0);layout();assertTrue(list.firstVisiblePosition>=32);assertEquals(c.top,sidebar.findViewById<View>(R.id.sidebar_tools).top)
                sidebar.findViewById<EditText>(R.id.sidebar_search).setText("Discussion 117");layout();assertEquals(0,list.count);sidebar.findViewById<EditText>(R.id.sidebar_search).setText("Discussion 116");layout();assertEquals(1,list.count);assertEquals("test-116",(list.adapter.getItem(0)as JSONObject).getString("id"));assertEquals(0,list.firstVisiblePosition)
            }
        }
    }
}
