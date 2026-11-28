package com.nemesis.apk

import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** No provider calls; intentionally exercises the installed Linux shell, not a mock. */
@RunWith(AndroidJUnit4::class)
class LinuxVolumeInstrumentedTest {
    @Test fun sameBytesAcrossToolsShellFilesAndAndroidControl(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        for(perm in listOf("android.permission.READ_EXTERNAL_STORAGE","android.permission.WRITE_EXTERNAL_STORAGE"))assertEquals(PackageManager.PERMISSION_DENIED,c.checkSelfPermission(perm))
        if(!Python.isStarted())Python.start(AndroidPlatform(c));val py=Python.getInstance();val m=py.getModule("mobile_agent");val j=py.getModule("json")
        m.callAttr("configure",c.filesDir.path,8090,"","",c.applicationInfo.nativeLibraryDir,Build.SUPPORTED_ABIS.first(),"");AndroidComputerBridge.init(c)
        val env=m.callAttr("_active_environment").toString();assumeTrue("Nécessite un Linux local actif",env=="alpine"||env=="debian")
        val sid=JSONObject(m.callAttr("create_session","code").toString()).getString("id");val title="Test Linux "+UUID.randomUUID().toString();m.callAttr("rename_session",sid,title)
        fun tool(n:String,args:JSONObject):JSONObject=JSONObject(m.callAttr("_tool",n,j.callAttr("loads",args.toString()),sid).toString())
        val name="preuve.txt";val root=File(m.callAttr("workspace_root",sid).toString());val scratch=File(c.cacheDir,"nemesis-xfer").apply{mkdirs()};val dest=File.createTempFile("ui-test-",".txt",scratch)
        try{
            val written=tool("write_file",JSONObject().put("path","/workspace/$name").put("content","agent:"));assertTrue(written.toString(),written.getBoolean("success"))
            val shell=tool("bash",JSONObject().put("command","test \"\$PWD\" = /workspace && test ! -e /sdcard/Nemesis && test ! -e /storage/emulated/0 && test \"\$(cat preuve.txt)\" = agent: && printf linux >> preuve.txt && pwd"));assertTrue(shell.toString(),shell.getBoolean("success"));assertTrue(shell.getString("output").contains("/workspace"));assertEquals("agent:linux",tool("read_file",JSONObject().put("path",name)).getString("content"));val rows=JSONArray(m.callAttr("library_files","session",sid,env).toString());assertEquals(name,rows.getJSONObject(0).getString("name"));m.callAttr("library_snapshot","session",sid,name,dest.path,env);assertEquals("agent:linux",dest.readText());assertFalse(tool("read_file",JSONObject().put("path","/sdcard/Download/file")).getBoolean("success"));val apps=tool("android_device",JSONObject().put("action","list_apps"));assertTrue(apps.toString(),apps.getBoolean("success"));assertTrue(apps.getInt("count")>0)
        }finally{dest.delete();if(root.parentFile?.parentFile?.name=="volumes" && root.name==title){File(root,name).delete();root.delete()};m.callAttr("delete_session",sid)}
    }
}
