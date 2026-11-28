package com.nemesis.apk

import android.content.Context
import android.os.Build
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.nemap.android.EmbeddedRuntime
import java.io.File

/** Same Python configuration for foreground sends and scheduled background turns. */
object AgentRuntimeBootstrap {
    /** WebView has main-thread affinity, and no inactive provider should load its login page. */
    fun prepareSelectedProvider(context:Context){
        val app=context.applicationContext
        if(InferenceStore.engine(app)!=InferenceStore.NEM)return
        if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper()) EmbeddedRuntime.start(app)
        else {
            val task=java.util.concurrent.FutureTask<Unit> { if(InferenceStore.engine(app)==InferenceStore.NEM) EmbeddedRuntime.start(app) }
            check(android.os.Handler(android.os.Looper.getMainLooper()).post(task))
            task.get(20,java.util.concurrent.TimeUnit.SECONDS)
        }
    }
    @Volatile private var dnsContext:Context?=null
    fun trackNetwork(c:Context) { dnsContext=c.applicationContext }
    @JvmStatic fun currentDns():String = try {
        val manager=dnsContext?.getSystemService(android.net.ConnectivityManager::class.java)
        manager?.activeNetwork?.let { manager.getLinkProperties(it)?.dnsServers }.orEmpty()
            .mapNotNull { it.hostAddress?.substringBefore('%') }.joinToString(",")
    } catch (_:SecurityException) { "" }
    fun processAbi():String=(if(android.os.Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).firstOrNull() ?: Build.SUPPORTED_ABIS.first()
    @Synchronized fun initialize(context:Context, forNemApi:Boolean = InferenceStore.engine(context)==InferenceStore.NEM){
        val app=context.applicationContext
        if(!Python.isStarted()) Python.start(AndroidPlatform(app))
        val module=Python.getInstance().getModule("mobile_agent")
        AutomationScheduler.init(app)
        if(forNemApi) prepareSelectedProvider(app)
        if(module.callAttr("runtime_configured").toString().equals("true",true)) {
            if(forNemApi)module.callAttr("configure_endpoint",EmbeddedRuntime.port(),EmbeddedRuntime.token())
            return
        }
        SshBridge.init(app);GoogleWorkspaceBridge.init(app);McpSecretBridge.init(app);AndroidComputerBridge.init(app)
        val manager=app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val dns=manager.activeNetwork?.let{network->manager.getLinkProperties(network)?.dnsServers.orEmpty().mapNotNull{it.hostAddress?.substringBefore('%')}.joinToString(",")}.orEmpty()
        module.callAttr("configure",app.filesDir.absolutePath,EmbeddedRuntime.port(),EmbeddedRuntime.token(),"",app.applicationInfo.nativeLibraryDir,processAbi(),dns)
        try{
            val skills=File(module.callAttr("skills_root").toString())
            copyAssets(app,"skills",skills)
        }catch(e:Exception){android.util.Log.w("NEMESIS-AUTO","Skills indisponibles pour l’automatisation",e)}
        AutomationScheduler.init(app)
    }
    private fun copyAssets(context:Context,assetPath:String,target:File){
        if(java.nio.file.Files.isSymbolicLink(target.toPath()))return
        val children=context.assets.list(assetPath)?: emptyArray()
        if(children.isEmpty()){
            if(!target.exists()){target.parentFile?.mkdirs();context.assets.open(assetPath).use{input->target.outputStream().use{input.copyTo(it)}}}
        }else{target.mkdirs();children.forEach{copyAssets(context,"$assetPath/$it",File(target,it))}}
    }
}
