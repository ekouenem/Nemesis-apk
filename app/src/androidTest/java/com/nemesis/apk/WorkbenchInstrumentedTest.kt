package com.nemesis.apk

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** No inference calls. Compare the installed registry to the dispatcher and independently read produced files. */
@RunWith(AndroidJUnit4::class)
class WorkbenchInstrumentedTest {
    @Test fun installedRegistryAndWorkspaceArtifacts(){
        val ins=InstrumentationRegistry.getInstrumentation();val c=ins.targetContext
        assumeTrue(File(c.filesDir,".harbor-public-preview").isFile)
        val a=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val py=Python.getInstance();val m=py.getModule("mobile_agent");val j=py.getModule("json")
        val sid=JSONObject(m.callAttr("create_session","code").toString()).getString("id");val label="Contrôle local "+UUID.randomUUID().toString();m.callAttr("rename_session",sid,label)
        val root=File(m.callAttr("workspace_root",sid).toString());val artifacts=mutableListOf<File>()
        fun names(mode:String):Set<String>{val list=JSONArray(m.callAttr("capability_list",mode,"").toString());return (0 until list.length()).map{list.getJSONObject(it).getString("name")}.toSet()}
        fun args(vararg pairs:Pair<String,Any>):JSONObject=JSONObject().apply{for((k,v) in pairs)put(k,v)}
        fun tool(n:String,obj:JSONObject):JSONObject{val result=m.callAttr("_dispatch_agent_tool","code",sid,n,j.callAttr("loads",obj.toString()),m.callAttr("_agent_inventory","code",sid));return JSONObject(j.callAttr("dumps",result).toString())}
        fun call(n:String,obj:JSONObject):JSONObject=tool(n,obj).also{assertTrue("$n : $it",it.optBoolean("success"))}
        fun write(path:String,text:String){call("write_file",args("path" to path,"content" to text));artifacts.add(File(root,path))}
        try{
            val work=names("work");val code=names("code");assertTrue(code.containsAll(work));assertTrue(work.containsAll(listOf("web_search","web_fetch","create_pdf","create_document","create_spreadsheet","analyze_csv","read_lines","todo")));assertFalse("run_sql_tests" in work);assertTrue(code.containsAll(listOf("run_sql_tests","diff_files","code_outline","check_syntax")));assertEquals(File(c.filesDir,".shell-vm-private").isFile,"test_project" in code)
            write("data.csv","type;montant\nA;12.5\nB;3\n");assertEquals("15.5",call("analyze_csv",args("path" to "data.csv","delimiter" to ";")).getJSONArray("columns").getJSONObject(1).getString("sum"));assertEquals("A;12.5",call("read_lines",args("path" to "data.csv","start" to 2,"count" to 1)).getJSONArray("lines").getString(0))
            val office=call("create_document",args("filename" to "note.docx","title" to "Mesures","paragraphs" to JSONArray().put("Total : 15,5")));val doc=File(root,office.getString("path"));artifacts.add(doc);ZipFile(doc).use{z->assertTrue(z.getInputStream(z.getEntry("word/document.xml")).bufferedReader().readText().contains("Total : 15,5"))}
            val book=File(root,call("create_spreadsheet",args("filename" to "donnees.xlsx","rows" to JSONArray("[[\"total\"],[15.5]]"))).getString("path"));artifacts.add(book);ZipFile(book).use{z->assertTrue(z.getInputStream(z.getEntry("xl/worksheets/sheet1.xml")).bufferedReader().readText().contains("<v>15.5</v>"))}
            val paragraphs=JSONArray();repeat(55){paragraphs.put("Étape ${it+1}. Vérifier le dossier, relire le résultat et conserver la version validée.")};val pdfArgs=args("filename" to "fiche.pdf","title" to "Fiche de contrôle","paragraphs" to paragraphs)
            val first=call("create_pdf",pdfArgs);val f=File(root,first.getString("path"));artifacts.add(f);val original=f.readBytes();assertTrue(first.optBoolean("verified"));assertTrue(first.getInt("pages")>=2);android.os.ParcelFileDescriptor.open(f,android.os.ParcelFileDescriptor.MODE_READ_ONLY).use{fd->android.graphics.pdf.PdfRenderer(fd).use{doc->assertEquals(first.getInt("pages"),doc.pageCount)}}
            val pdfText=call("read_file",args("path" to first.getString("path"),"start_page" to 1,"count" to 1));assertTrue(pdfText.getString("content").contains("Fiche de contrôle"));assertEquals(first.getInt("pages"),pdfText.getInt("pages"));assertTrue(pdfText.getBoolean("more"));assertTrue(android.util.Base64.decode(PdfExport.pageImage(f.path,1),android.util.Base64.DEFAULT).size>1000);val second=call("create_pdf",pdfArgs);artifacts.add(File(root,second.getString("path")));assertNotEquals(first.getString("path"),second.getString("path"));assertArrayEquals(original,f.readBytes());assertFalse(tool("write_file",args("path" to "fiche.pdf","content" to "faux PDF")).getBoolean("success"))
            write("source.py","def total(x):\n    return x + 1\n");write("avant.py","def total(x):\n    return x\n");assertEquals("total",call("code_outline",args("path" to "source.py")).getJSONArray("symbols").getJSONObject(0).getString("name"));assertFalse(call("diff_files",args("before" to "avant.py","after" to "source.py")).getBoolean("equal"))
            write("test.sql","SELECT ? * 3");val sql=call("run_sql_tests",args("path" to "test.sql","cases" to JSONArray("[{\"params\":[5],\"expected\":[[15]]}]")));assertEquals(1,sql.getInt("passed"));assertFalse(tool("run_sql_tests",args("path" to "test.sql","cases" to JSONArray("[{\"params\":[5],\"expected\":[[16]]}]"))).getBoolean("success"))
            if("run_python_tests" in code){val tested=call("run_python_tests",args("path" to "source.py","function" to "total","cases" to JSONArray("[{\"args\":[7],\"expected\":8}]")));assertEquals(1,tested.getInt("passed"))}
            ins.sendStatus(0,android.os.Bundle().apply{putString("inventaire","Agent ${work.size} ; Code ${code.size} ; Word et Excel relus, stats CSV, sources et tests vérifiés.")})
        }finally{ins.runOnMainSync{a.finish()};if(root.parentFile?.parentFile?.name=="volumes" && root.name==label){artifacts.forEach{it.delete()};root.delete()};m.callAttr("delete_session",sid)}
    }
}
