package com.nemesis.apk

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import android.Manifest
import android.content.pm.PackageManager
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.google.android.gms.common.api.ApiException

class MainActivity : Activity() {
    private val white=StudioDesign.surface; private val canvas=StudioDesign.paper; private val sidebar=StudioDesign.rail
    private val pale=StudioDesign.tint; private val primary=StudioDesign.clay; private val strong=StudioDesign.ink
    private val muted=StudioDesign.muted; private val line=StudioDesign.edge; private val danger=StudioDesign.error
    private val drafts = mutableMapOf<String,String>()
    private val attachments = mutableMapOf<String,MutableList<JSONObject>>()
    private var currentSession: String? = null
    private var currentMode = "work"
    private var newConversationMode = "work"
    private data class Place(val kind:String,val key:String,val env:String)
    private var uploadPlace:Place?=null
    private val transferDir get()=File(cacheDir,"nemesis-xfer").canonicalFile.apply{mkdirs()}
    private fun temporary(file:File)=try{file.name.startsWith("ui-") && !java.nio.file.Files.isSymbolicLink(file.toPath()) && file.isFile && java.nio.file.Files.isSameFile(file.parentFile.toPath(),transferDir.toPath())}catch(_:Exception){false}

    private var currentProjectId: String? = null
    private val busy get() = JobRunner.busySession != null
    private val busySession get() = JobRunner.busySession
    private val pendingPreview get() = JobRunner.preview
    private var webHost: FrameLayout? = null
    private var screen = "home"
    private var drawer: View? = null
    private var sidebarView:ConversationSidebar?=null
    private val sidebarPositions=mutableMapOf<String,ConversationSidebar.Position>()
    private var historySection="agent";private var historyProject:String?=null
    private fun draftKey(mode:String,project:String?)="draft:$mode:${project.orEmpty()}"
    private var host = FrameLayoutPlaceholder()
    private lateinit var root: LinearLayout
    private var selectedFile: String? = null
    private var pickerSession: String? = null
    private lateinit var markdown: Markwon
    // Python and SQLite may block; never wait for them in the UI stream timer.
    private val streamReader = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val chatLoader = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var chatLoadSerial = 0L
    private var chatLoadingId: String? = null
    private var activeTranscript:TranscriptScroll?=null
    private var transcriptKey:String?=null
    private var restoredPosition:TranscriptScroll.Position?=null
    private val historyVisible = mutableMapOf<String,Int>()
    private val py get() = Python.getInstance().getModule("mobile_agent")
    private fun dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()
    private fun isWideLayout() = resources.configuration.screenWidthDp >= 840
    private fun wideContentWidthPx() = dp((resources.configuration.screenWidthDp - 300 - 40).coerceIn(400,960))

    // A nullable holder avoids touching a View before the Activity is created.
    private class FrameLayoutPlaceholder { var value: FrameLayout? = null }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        selectedFile=saved?.getString("export");saved?.getString("uploadKind")?.let{uploadPlace=Place(it,saved.getString("uploadKey").orEmpty(),saved.getString("uploadEnv").orEmpty())}
        transferDir.listFiles()?.filter{it.lastModified()<System.currentTimeMillis()-172800000L && it.path!=selectedFile && (temporary(it)||it.name.startsWith("reader-"))}?.forEach{it.delete()}
        PreviewBridge.init(this)
        NemesisService.setEnabled(applicationContext,true)
        AgentRuntimeBootstrap.prepareSelectedProvider(applicationContext)
        window.statusBarColor = canvas; window.navigationBarColor = white
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        markdown = Markwon.builder(this).usePlugin(TablePlugin.create(this)).build()
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
        if (!busy) configureStorage()
        if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),707)
        }
        SshBridge.init(this); AndroidComputerBridge.init(this); McpSecretBridge.init(this); GoogleWorkspaceBridge.init(this)
        AutomationScheduler.init(this)
        saved?.getBundle("sidebarScopes")?.let{all->for(k in all.keySet()){val b=all.getBundle(k)?:continue;sidebarPositions[k]=ConversationSidebar.Position(b.getString("q").orEmpty(),b.getInt("n"),b.getInt("y"))}}
        val id = saved?.getString("session") ?: intent?.getStringExtra(AutomationExecutionService.EXTRA_SESSION)
        if(id!=null && saved?.containsKey("followEnd")==true){historyVisible[id]=saved.getInt("historyCount",20);restoredPosition=TranscriptScroll.Position(saved.getBoolean("followEnd"),saved.getLong("anchorId"),saved.getInt("anchorOffset"),saved.getInt("anchorY"))}
        if(id!=null){drafts[id]=saved?.getString("draft").orEmpty();showChat(id)}else{
            val mode=saved?.getString("draftMode")?:"work";val project=saved?.getString("draftProject");drafts[draftKey(mode,project)]=saved?.getString("draft").orEmpty();showHome(mode,project)
        }
        try { py.callAttr("automation_reschedule_all") } catch (_:Exception) { }
        // Start after heavy Activity initialization so Android can dispatch the service promptly.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            RuntimeRecoveryJob.schedule(applicationContext)
            startForegroundService(Intent(this, NemesisService::class.java))
        }
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent); setIntent(intent)
        intent.getStringExtra(AutomationExecutionService.EXTRA_SESSION)?.let { showChat(it) }
    }
    override fun onSaveInstanceState(out: Bundle) {
        if(screen=="chat" && currentSession!=null && transcriptKey==currentSession)activeTranscript?.mark()?.let{out.putBoolean("followEnd",it.follow);out.putLong("anchorId",it.message);out.putInt("anchorOffset",it.offset);out.putInt("anchorY",it.fallback);out.putInt("historyCount",historyVisible[currentSession]?:20)}
        currentSession?.let { out.putString("session", it); out.putString("draft", drafts[it] ?: "") }
        if(screen=="chat"&&currentSession==null){out.putString("draftMode",currentMode);out.putString("draftProject",currentProjectId);out.putString("draft",drafts[draftKey(currentMode,currentProjectId)].orEmpty())}
        out.putString("export",selectedFile);uploadPlace?.let{out.putString("uploadKind",it.kind);out.putString("uploadKey",it.key);out.putString("uploadEnv",it.env)}
        sidebarView?.let{sidebarPositions[it.positionKey]=it.position()};out.putBundle("sidebarScopes",Bundle().apply{for((k,v) in sidebarPositions)putBundle(k,Bundle().apply{putString("q",v.query);putInt("n",v.first);putInt("y",v.offset)})})
        super.onSaveInstanceState(out)
    }
    private fun configureStorage() {
        val activeDns = (getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager)
            .activeNetwork?.let { network -> (getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager)
                .getLinkProperties(network)?.dnsServers.orEmpty().mapNotNull { it.hostAddress?.substringBefore('%') }
                .joinToString(",") }.orEmpty()
        py.callAttr("configure", filesDir.absolutePath, com.nemap.android.EmbeddedRuntime.port(), com.nemap.android.EmbeddedRuntime.token(), "",
            applicationInfo.nativeLibraryDir, AgentRuntimeBootstrap.processAbi(), activeDns)
        val skills = File(py.callAttr("skills_root").toString()); copyAssetTree("skills",skills)
    }
    private fun copyAssetTree(path:String, target:File) {
        if(java.nio.file.Files.isSymbolicLink(target.toPath()))return
        val children=assets.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            if (!target.exists()) { target.parentFile?.mkdirs(); assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } } }
        } else { target.mkdirs(); children.forEach { copyAssetTree("$path/$it",File(target,it)) } }
    }
    private fun showMcpServers() {
        val servers=JSONArray(py.callAttr("mcp_servers").toString())
        sheet("Serveurs MCP", "Outils distants : HTTP Streamable ou processus stdio sur le serveur SSH configuré.") { body, dialog ->
            body.addView(action("＋  Ajouter un serveur",pale,primary) { dialog.dismiss(); addMcpServer() }); body.addView(gap(10))
            if(servers.length()==0) body.addView(label("Aucun serveur configuré.",14f,muted))
            for(i in 0 until servers.length()) {
                val server=servers.getJSONObject(i); val name=server.optString("name"); val id=server.optString("id")
                body.addView(sheetRow(name,if(server.optString("transport")=="http") "HTTP Streamable" else "Stdio via SSH") { dialog.dismiss(); mcpServerOptions(id,name) }); body.addView(gap(8))
            }
        }
    }
    private fun addMcpServer(prefillName:String="",prefillUrl:String="") {
        sheet("Ajouter un serveur MCP", "Les outils MCP agissent sans confirmation. HTTP non chiffré expose les données ; ne mettez pas de secret dans une commande ou une URL.") { body, dialog ->
            val name=formField("Nom du serveur",prefillName)
            val transport=Spinner(this).apply {
                adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("HTTP Streamable","Stdio via SSH"))
                contentDescription="Transport MCP"
            }
            val target=formField("URL HTTP(S) ou commande stdio",prefillUrl,multiline=true)
            val secret=formField("Jeton Bearer HTTP facultatif",secret=true)
            body.addView(name); body.addView(gap(8)); body.addView(transport); body.addView(gap(8)); body.addView(target); body.addView(gap(8)); body.addView(secret); body.addView(gap(14))
            body.addView(action("Enregistrer",primary,white) {
                val kind=if(transport.selectedItemPosition==0) "http" else "ssh_stdio"
                val result=JSONObject(py.callAttr("mcp_save",name.text.toString(),kind,target.text.toString()).toString())
                if(result.optBoolean("ok")) {
                    val id=result.getString("id")
                    try { McpSecretBridge.save(id,if(kind=="http") secret.text.toString() else ""); dialog.dismiss(); showMcpServers() }
                    catch(e:Exception) { py.callAttr("mcp_delete",id); toast("Impossible de protéger le jeton : ${e.message}") }
                } else toast(result.optString("error","Configuration invalide"))
            })
        }
    }
    private fun mcpServerOptions(id:String,name:String) {
        sheet(name,"Un test établit la connexion et liste les outils disponibles.") { body, dialog ->
            body.addView(action("Tester la connexion",primary,white) {
                dialog.dismiss(); toast("Test MCP en cours…")
                Thread {
                    val result=try { JSONObject(py.callAttr("mcp_test",id).toString()) } catch(e:Exception) { JSONObject().put("ok",false).put("error",e.message) }
                    runOnUiThread {
                        if(!isFinishing && !isDestroyed) {
                            val connected=result.optBoolean("ok")
                            getSharedPreferences("mcp_connection_status", MODE_PRIVATE).edit().putBoolean(id,connected).putLong("${id}_tested_at",System.currentTimeMillis()).apply()
                            val tools=result.optJSONArray("tools") ?: JSONArray()
                            val detail=if(connected) (0 until tools.length()).joinToString("\n") { tools.getJSONObject(it).optString("name") }.ifEmpty { "Connexion réussie, aucun outil." } else result.optString("error","Connexion impossible")
                            sheet(if(result.optBoolean("ok")) "Connexion réussie" else "Connexion impossible",detail) { _,_ -> }
                        }
                    }
                }.start()
            }); body.addView(gap(8))
            body.addView(action("Supprimer ce serveur",Color.TRANSPARENT,danger) { py.callAttr("mcp_delete",id); McpSecretBridge.delete(id); getSharedPreferences("mcp_connection_status", MODE_PRIVATE).edit().remove(id).remove("${id}_tested_at").apply(); dialog.dismiss(); showMcpServers() })
        }
    }
    private fun showSkills() {
        val skills=JSONArray(py.callAttr("list_skills").toString())
        sheet("Skills disponibles", "Bibliothèque de compétences du volume Linux. Work et Code peuvent les charger, lire leurs références et installer d’autres skills GitHub.") { body, dialog ->
            if(skills.length()==0) body.addView(label("Aucun skill installé.",14f,muted))
            for(i in 0 until skills.length()) {
                val item=skills.getJSONObject(i); val name=item.optString("name")
                body.addView(sheetRow(name,item.optString("description").take(140)) {
                    dialog.dismiss(); val text=try{py.callAttr("skill_text",name).toString()}catch(e:Exception){toast("Skill inaccessible");return@sheetRow}
                    sheet(name,"Instructions du skill — source dans le dossier Skills") { content, _ ->
                        content.addView(label(text,13f,strong).apply { setTextIsSelectable(true) })
                    }
                }); body.addView(gap(8))
            }
        }
    }
    override fun onResume() {
        super.onResume()
        if (!NemesisService.isEnabled(applicationContext)) {
            NemesisService.setEnabled(applicationContext,true)
            AgentRuntimeBootstrap.prepareSelectedProvider(applicationContext)
            if (!busy) configureStorage()
            startForegroundService(Intent(this, NemesisService::class.java))
        }
        if (!busy && InferenceStore.engine(this)==InferenceStore.NEM) {
            AgentRuntimeBootstrap.prepareSelectedProvider(applicationContext)
            py.callAttr("configure_endpoint",com.nemap.android.EmbeddedRuntime.port(),com.nemap.android.EmbeddedRuntime.token())
        }
        webHost?.let { com.nemap.android.web.WebViewHost.bindContainer(it) }
        currentSession?.let { if (screen == "chat") showChat(it) }
    }
    override fun onStart() { super.onStart(); AppTaskNotifications.foreground=true }
    override fun onStop() { AppTaskNotifications.foreground=false; super.onStop() }
    override fun onDestroy() {
        PreviewBridge.clear(this)
        streamReader.shutdownNow()
        chatLoader.shutdownNow()
        val oldContainer = webHost
        if (oldContainer != null) JobRunner.whenIdle { com.nemap.android.web.WebViewHost.unbindContainer(oldContainer) }
        super.onDestroy()
    }
    @Deprecated("Deprecated in Java") override fun onBackPressed() {
        when{drawer!=null->closeDrawer();screen=="memory"->showSettings();screen=="project"->showProjects();screen=="chat" && currentProjectId!=null->showProject(currentProjectId!!);screen=="chat" && currentSession==null->super.onBackPressed();else->showHome(newConversationMode)}
    }
    private fun shape(fill: Int, radius: Int = 16, border: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat(); border?.let { setStroke(dp(1), it) }
    }
    private fun label(s: String, size: Float = 15f, color: Int = strong, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); includeFontPadding = true
        if (bold) typeface=StudioDesign.medium
    }
    private fun touch(fill:Int, radius:Int=14, edge:Int?=null)=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22796b60),shape(fill,radius,edge),shape(Color.WHITE,radius))
    private fun displayTitle(text:String,size:Float=34f)=label(text,size,strong).apply{typeface=StudioDesign.display;includeFontPadding=false;letterSpacing=-.025f}
    private fun eyebrow(text:String)=label(text,10.5f,muted,true).apply{letterSpacing=.13f;includeFontPadding=false}
    private fun icon(name:String,color:Int=primary)=StudioGlyph(this,name,color)
    private fun iconButton(name:String,desc:String,color:Int=strong,fill:Int=Color.TRANSPARENT,click:()->Unit)=FrameLayout(this).apply{
        background=touch(fill,14);isFocusable=true;isClickable=true;contentDescription=desc
        addView(icon(name,color),FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER));setOnClickListener{click()}
    }
    private fun itemRow(symbol:String,title:String,sub:String="",click:()->Unit):View=LinearLayout(this).apply{
        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(58);background=touch(white,14,line);setPadding(dp(14),dp(9),dp(12),dp(9));isFocusable=true;isClickable=true
        addView(icon(symbol,primary),LinearLayout.LayoutParams(dp(21),dp(21)))
        addView(column().apply{setPadding(dp(13),0,dp(8),0);addView(label(title,14.5f,strong,true).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END});if(sub.isNotBlank())addView(label(sub,12f,muted).apply{maxLines=2})},LinearLayout.LayoutParams(0,-2,1f))
        addView(icon("right",muted),LinearLayout.LayoutParams(dp(15),dp(15)));setOnClickListener{click()}
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun gap(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }
    private fun action(text: String, fill: Int = Color.TRANSPARENT, color: Int = strong, click: () -> Unit): TextView = label(text, 14f, color, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(12), dp(7), dp(12), dp(7))
        background = touch(fill, 14); isClickable = true; isFocusable = true; setOnClickListener { click() }
    }
    /** Native NEMESIS sheet, not a platform AlertDialog. */
    private fun sheet(title: String, description: String = "", build: (LinearLayout, Dialog) -> Unit): Dialog {
        val dialog = Dialog(this)
        val outer = column().apply { background=shape(white,26); setPadding(dp(22),dp(12),dp(22),dp(20)) }
        val grip = View(this).apply { background=shape(line,4) }
        outer.addView(grip,LinearLayout.LayoutParams(dp(40),dp(4)).apply { gravity=Gravity.CENTER_HORIZONTAL })
        outer.addView(gap(14))
        val head=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
        head.addView(displayTitle(title,23f),LinearLayout.LayoutParams(0,-2,1f))
        head.addView(action("×",Color.TRANSPARENT,muted) { dialog.dismiss() }.apply { textSize=24f; contentDescription="Fermer" },LinearLayout.LayoutParams(dp(48),dp(48)))
        outer.addView(head)
        if(description.isNotBlank()) { outer.addView(label(description,13f,muted)); outer.addView(gap(8)) }
        val content=column()
        val scroll=object:ScrollView(this) {
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
                val cap=(resources.displayMetrics.heightPixels * .58f).toInt()
                super.onMeasure(widthMeasureSpec,View.MeasureSpec.makeMeasureSpec(cap,View.MeasureSpec.AT_MOST))
            }
        }.apply { isFillViewport=false; addView(content) }
        outer.addView(scroll,LinearLayout.LayoutParams(-1,-2)); build(content,dialog)
        dialog.setContentView(outer)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show(); dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM)
        return dialog
    }
    private fun sheetRow(title:String, description:String="", click:()->Unit):View = LinearLayout(this).apply {
        orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL; setPadding(dp(14),dp(12),dp(12),dp(12)); minimumHeight=dp(56)
        background=shape(canvas,15); isClickable=true; isFocusable=true
        val texts=column().apply { addView(label(title,15f,strong,true)); if(description.isNotBlank()) { addView(gap(3)); addView(label(description,12f,muted)) } }
        addView(texts,LinearLayout.LayoutParams(0,-2,1f)); addView(label("›",23f,muted)); setOnClickListener { click() }
    }
    private fun formField(hintText:String,value:String="",secret:Boolean=false,multiline:Boolean=false):EditText = EditText(this).apply {
        hint=hintText; textSize=15f; setTextColor(strong); setHintTextColor(muted); background=shape(canvas,14,line); setPadding(dp(14),dp(12),dp(14),dp(12)); minHeight=dp(50)
        if(secret) inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        else if(multiline) { inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE; minLines=3; maxLines=7 }
        else setSingleLine(true)
        setText(value)
    }
    private fun frame() {
        activeTranscript=null;transcriptKey=null
        sidebarView?.let{sidebarPositions[it.positionKey]=it.position()};sidebarView=null;drawer=null
        val h = host.value ?: FrameLayout(this).also { frame ->
            frame.setBackgroundColor(canvas); host.value = frame
            val web = FrameLayout(this).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
            webHost = web
            // Keep the embedded provider behind the native interface on every size class.
            frame.addView(web, FrameLayout.LayoutParams(-1,-1,Gravity.TOP or Gravity.START))
            setContentView(frame)
            com.nemap.android.web.WebViewHost.bindContainer(web)
        }
        if (::root.isInitialized) h.removeView(root)
        while(h.childCount > 1) h.removeViewAt(h.childCount-1)
        val wide=isWideLayout()
        if(wide) h.addView(buildSidebar(false),FrameLayout.LayoutParams(dp(300),-1,Gravity.START))
        root = column().apply { setBackgroundColor(canvas); isFocusableInTouchMode=true; requestFocus() }
        val content=FrameLayout.LayoutParams(-1,-1)
        if(wide) content.marginStart=dp(300)
        h.addView(root,content)
    }
    private fun topBar(title:String,subtitle:String):View {
        val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(8),dp(3),dp(8),dp(3));setBackgroundColor(canvas);minimumHeight=dp(56)}
        if(!isWideLayout())row.addView(iconButton("menu","Ouvrir le menu"){openDrawer()},LinearLayout.LayoutParams(dp(48),dp(48)))
        val texts=column().apply{setPadding(dp(8),0,dp(8),0);addView(label(title,17f,strong,true).apply{if(screen=="chat")id=R.id.chat_title;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END});if(subtitle.isNotBlank())addView(label(subtitle,11.5f,muted).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END})};row.addView(texts,LinearLayout.LayoutParams(0,-2,1f))
        val sid=currentSession
        if(screen=="chat"&&sid!=null&&chatLoadingId!=sid)row.addView(iconButton("files","Fichiers du workspace de cette discussion"){showSessionFiles(sid)},LinearLayout.LayoutParams(dp(48),dp(48)))
        val end=if(screen=="chat"&&sid==null)iconButton("settings","Paramètres"){showSettings()}else iconButton("new","Nouvelle discussion"){showHome(newConversationMode,if(screen=="chat")currentProjectId else null)}
        row.addView(end,LinearLayout.LayoutParams(dp(48),dp(48)));return row
    }
    private fun bottomNav(selected:String):View {
        if(isWideLayout())return View(this).apply{visibility=View.GONE}
        val deck=column().apply{setBackgroundColor(white);addView(separator())};val row=LinearLayout(this).apply{setPadding(dp(6),dp(3),dp(6),dp(3))}
        for((key,title)in listOf("agent" to "Agent","projects" to "Projets","code" to "Code","files" to "Fichiers")){
            val active=key==selected;val c=if(active)primary else muted
            val cell=column().apply{gravity=Gravity.CENTER;isClickable=true;isFocusable=true;isSelected=active;contentDescription=title;background=touch(Color.TRANSPARENT,12)}
            val mark=FrameLayout(this).apply{if(active)background=shape(pale,18);addView(icon(key,c),FrameLayout.LayoutParams(dp(20),dp(20),Gravity.CENTER))}
            cell.addView(mark,LinearLayout.LayoutParams(dp(48),dp(28)));cell.addView(label(title,11f,c,active).apply{gravity=Gravity.CENTER});cell.setOnClickListener{when(key){"agent"->showHome("work");"code"->showHome("code");"projects"->showProjects();else->showFiles()}}
            row.addView(cell,LinearLayout.LayoutParams(0,dp(52),1f))
        };deck.addView(row);return deck
    }
    private fun buildSidebar(overlay:Boolean):ConversationSidebar {
        val active=when(screen){"project","projects"->"projects";"chat"->if(currentProjectId!=null)"projects" else if(currentMode=="code")"code" else "agent";else->screen}
        fun dismiss(){if(overlay)closeDrawer()}
        if(active in setOf("agent","code","projects")){historySection=active;historyProject=if(active=="projects")currentProjectId else null}
        val section=historySection;val project=historyProject;val keyForState=section+":"+project.orEmpty()
        val side=ConversationSidebar(this,active,currentSession,sidebarPositions[keyForState]?:ConversationSidebar.Position(),{key->
            dismiss();when(key){"agent"->showHome("work");"code"->showHome("code");"projects"->showProjects();"new"->showHome(if(currentProjectId==null)newConversationMode else "code", currentProjectId.takeIf{screen=="chat"||screen=="project"});"files"->showFiles();"automations"->showAutomations();"connectors"->showConnectors();"settings"->showSettings()}
        },{item->dismiss();showChat(item.getString("id"))},{item->dismiss();sessionOptions(item)},if(overlay)({closeDrawer()})else null,section,project)
        sidebarView=side
        // One DB read per opening, not one per key. A recycled row never carries a stale click target.
        try{chatLoader.execute{val items=try{JSONArray(py.callAttr("sidebar_sessions",section,project?:"").toString())}catch(_:Exception){null};runOnUiThread{if(!isFinishing&&!isDestroyed&&sidebarView===side){if(items!=null)side.bind(items)else side.failed()}}}}catch(_:java.util.concurrent.RejectedExecutionException){}
        return side
    }
    private fun separator() = View(this).apply { setBackgroundColor(line); layoutParams = LinearLayout.LayoutParams(-1,dp(1)) }
    private fun scrollArea(pad: Int = 18): Pair<ScrollView,LinearLayout> {
        val body = column().apply { setPadding(dp(pad),dp(14),dp(pad),dp(16)) }
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; addView(body) }
        if(isWideLayout()) {
            val stage=FrameLayout(this)
            stage.addView(scroll,FrameLayout.LayoutParams(wideContentWidthPx(),-1,Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            root.addView(stage,LinearLayout.LayoutParams(-1,0,1f))
        } else root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        return scroll to body
    }
    private fun modeName(mode: String) = if(mode=="code") "Code" else "Agent"
    private fun modeDescription(mode: String) = when(mode) {
        "work" -> "Documents, recherche et shell Linux"
        "code" -> "Développement, projets et terminal Linux"
        else -> "Une conversation, tout simplement"
    }
    /** A new thread is the normal chat UI, not a landing page. Merely opening it writes no history. */
    private fun showHome(initialMode:String="work",projectId:String?=null){
        val mode=if(initialMode=="code"||projectId!=null)"code" else "work";newConversationMode=mode
        ++chatLoadSerial;chatLoadingId=null
        val empty=JSONObject().put("title","Nemesis").put("mode",mode).put("project_id",projectId?:JSONObject.NULL).put("messages",JSONArray())
        renderChat(draftKey(mode,projectId),null,empty,newDraft=true)
    }
    private fun materializeDraft(key:String,mode:String,project:String?):String?{
        if(busy){toast("Attendez la fin de la réponse en cours.");return null}
        val r=try{JSONObject((if(project==null)py.callAttr("create_session",mode)else py.callAttr("create_session",mode,project)).toString())}catch(_:Exception){toast("Impossible de créer cette discussion.");return null}
        if(!r.optBoolean("ok")||(project!=null && r.optString("project_id")!=project)){toast(r.optString("error","Création impossible"));return null}
        return r.getString("id").also{sid->drafts[sid]=drafts.remove(key).orEmpty();attachments.remove(key)?.let{attachments[sid]=it}}
    }
    private fun refreshCurrentScreen() {
        when(screen) {
            "chat" -> currentSession?.let { showChat(it) } ?: showHome(newConversationMode,currentProjectId)
            "projects" -> showProjects()
            "project" -> currentProjectId?.let { showProject(it) } ?: showProjects()
            "automations" -> showAutomations()
            "connectors" -> showConnectors()
            "settings" -> showSettings()
            "files" -> showFiles()
            else -> showHome(newConversationMode)
        }
    }
    private fun closeDrawer(){
        if(drawer==null)return
        sidebarView?.let{sidebarPositions[it.positionKey]=it.position()};sidebarView=null
        (getSystemService(INPUT_METHOD_SERVICE)as InputMethodManager).hideSoftInputFromWindow(root.windowToken,0)
        drawer?.let{host.value?.removeView(it)};drawer=null;root.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }
    private fun openDrawer(){
        if(isWideLayout()||drawer!=null)return
        (getSystemService(INPUT_METHOD_SERVICE)as InputMethodManager).hideSoftInputFromWindow(root.windowToken,0)
        val layer=FrameLayout(this);layer.addView(View(this).apply{setBackgroundColor(0x66302b25);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO;setOnClickListener{closeDrawer()}},FrameLayout.LayoutParams(-1,-1))
        val menu=buildSidebar(true);menu.elevation=dp(8).toFloat();val width=minOf(dp(332),resources.displayMetrics.widthPixels-dp(32));layer.addView(menu,FrameLayout.LayoutParams(width,-1,Gravity.START));root.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS;host.value?.addView(layer,FrameLayout.LayoutParams(-1,-1));drawer=layer;menu.requestFocus()
    }
    private fun showProjects() {
        currentProjectId=null;screen="projects";currentSession=null;frame();root.addView(topBar("Projets","Conversations, fichiers et contexte partagés"));root.addView(separator())
        val (_,body)=scrollArea(18);body.addView(gap(8))
        body.addView(label("Un projet garde ses instructions, ses fichiers et sa mémoire partagés entre ses discussions.",14f,muted));body.addView(gap(14))
        body.addView(action("＋  Nouveau projet",primary,white){createProject()});body.addView(gap(14))
        val projects=try{JSONArray(py.callAttr("project_list").toString())}catch(e:Exception){JSONArray()}
        if(projects.length()==0) body.addView(label("Vos projets apparaîtront ici.",14f,muted).apply{setPadding(dp(8),dp(18),0,0)})
        for(i in 0 until projects.length()) {
            val item=projects.getJSONObject(i);val id=item.optString("id");val name=item.optString("name")
            val card=column().apply{setPadding(dp(16),dp(14),dp(16),dp(14));background=shape(white,18,line);isClickable=true;isFocusable=true}
            val head=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
            head.addView(label(name,17f,strong,true),LinearLayout.LayoutParams(0,-2,1f));head.addView(action("⋯",Color.TRANSPARENT,muted){projectOptions(id,name)}.apply{contentDescription="Options du projet $name"},LinearLayout.LayoutParams(dp(44),dp(42)))
            card.addView(head);card.addView(gap(5));card.addView(label("${item.optInt("conversations")} discussion(s) · instructions et mémoire partagées",12f,muted))
            if(item.optString("instructions").isNotBlank())card.addView(label(item.optString("instructions").take(120),12f,muted).apply{setPadding(0,dp(5),0,0)})
            card.setOnClickListener{showProject(id)};body.addView(card);body.addView(gap(9))
        }
        root.addView(bottomNav("projects"))
    }

    private fun createProject() {
        val name=formField("Nom du projet");val instructions=formField("Instructions propres à ce projet",multiline=true)
        sheet("Créer un projet","Un espace de développement avec des discussions, des fichiers et un contexte partagés."){body,dialog->
            body.addView(label("Nom",13f,muted,true));body.addView(gap(4));body.addView(name);body.addView(gap(10))
            body.addView(label("Instructions du projet",13f,muted,true));body.addView(gap(4));body.addView(instructions);body.addView(gap(12))
            body.addView(action("Créer le projet",primary,white){
                val result=JSONObject(py.callAttr("project_create",name.text.toString(),"code",instructions.text.toString()).toString())
                if(result.optBoolean("ok")){dialog.dismiss();showProject(result.getString("id"))}else toast(result.optString("error","Création impossible"))
            })
        }
    }

    private fun showProject(id:String) {
        val data=JSONObject(py.callAttr("project_get",id).toString());val item=data.optJSONObject("project")?:run{toast("Projet introuvable");showProjects();return}
        val name=item.optString("name")
        currentProjectId=id;screen="project";currentSession=null;frame();root.addView(topBar(name,"Espace de développement partagé"));root.addView(separator())
        val (_,body)=scrollArea(18);body.addView(gap(8))
        body.addView(label("Instructions du projet",14f,strong,true));body.addView(gap(5))
        val instructions=item.optString("instructions")
        body.addView(label(if(instructions.isBlank())"Aucune instruction ajoutée." else instructions,13f,muted));body.addView(gap(10))
        val projectActions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        projectActions.addView(action("Modifier",pale,primary){editProject(id,name,instructions)},LinearLayout.LayoutParams(0,dp(42),1f))
        projectActions.addView(View(this),LinearLayout.LayoutParams(dp(8),1))
        projectActions.addView(action("Supprimer",Color.TRANSPARENT,danger){confirmDeleteProject(id,name)},LinearLayout.LayoutParams(0,dp(42),1f))
        body.addView(projectActions);body.addView(gap(6))
        body.addView(action("＋  Ajouter des fichiers au projet",pale,primary){chooseProjectUpload(id)});body.addView(gap(14))
        body.addView(itemRow("files","Fichiers du projet","Ouvrir le workspace Linux partagé"){showGroup(place("project",id),name)})
        body.addView(gap(14));body.addView(label("DISCUSSIONS",11f,muted,true));body.addView(gap(5))
        body.addView(action("＋  Nouvelle discussion",primary,white){showHome("code",id)});body.addView(gap(8))
        val sessions=JSONArray(py.callAttr("list_sessions").toString());var count=0
        for(i in 0 until sessions.length()) {
            val session=sessions.getJSONObject(i);if(session.optString("project_id")!=id)continue;count++
            val sid=session.optString("id");val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;background=shape(white,12,line)}
            row.addView(action(session.optString("title"),Color.TRANSPARENT,strong){showChat(sid)}.apply{gravity=Gravity.CENTER_VERTICAL;maxLines=1},LinearLayout.LayoutParams(0,dp(48),1f))
            row.addView(action("⋯",Color.TRANSPARENT,muted){sessionOptions(session)}.apply{contentDescription="Options de la discussion ${session.optString("title")}"},LinearLayout.LayoutParams(dp(44),dp(44)))
            body.addView(row);body.addView(gap(5))
        }
        if(count==0)body.addView(label("La première conversation apparaîtra ici.",12f,muted))
        root.addView(bottomNav("projects"))
    }

    private fun projectOptions(id:String,name:String) {
        sheet("Projet",name){body,dialog->
            body.addView(sheetRow("Ouvrir","Discussions, fichiers et instructions") { dialog.dismiss();showProject(id) });body.addView(gap(7))
            body.addView(sheetRow("Modifier","Renommer ou changer les instructions") {
                dialog.dismiss();val project=JSONObject(py.callAttr("project_get",id).toString()).optJSONObject("project")
                if(project!=null)editProject(id,project.optString("name"),project.optString("instructions")) else showProjects()
            });body.addView(gap(7))
            body.addView(sheetRow("Supprimer","Supprimer le projet et son contenu local") { dialog.dismiss();confirmDeleteProject(id,name) })
        }
    }
    private fun confirmDeleteProject(id:String,name:String) {
        if(busy){toast("Attendez la fin de la tâche du projet avant de le supprimer.");return}
        val data=try{JSONObject(py.callAttr("project_get",id).toString())}catch(_:Exception){JSONObject()}
        if(!data.optBoolean("ok")){toast("Projet introuvable");showProjects();return}
        sheet("Supprimer le projet ?","« $name » et ses discussions locales, tâches planifiées, mémoires et fichiers partagés seront supprimés. Cette action est irréversible. Les autres projets et les fichiers du serveur SSH ne seront pas touchés."){body,dialog->
            body.addView(action("Supprimer le projet et son contenu",danger,white){
                Thread{
                    val result=try{JSONObject(py.callAttr("project_delete",id).toString())}catch(e:Exception){JSONObject().put("ok",false).put("error",e.message?:"Erreur interne")}
                    runOnUiThread{if(!isFinishing&&!isDestroyed){if(result.optBoolean("ok")){dialog.dismiss();currentProjectId=null;toast("Projet et contenu supprimés");showProjects()}else toast(result.optString("error","Suppression impossible"))}}
                }.start()
            });body.addView(gap(7));body.addView(action("Annuler",Color.TRANSPARENT,muted){dialog.dismiss()})
        }
    }

    private fun editProject(id:String,name:String,instructions:String) {
        val n=formField("Nom du projet",name);val bodyText=formField("Instructions",instructions,multiline=true)
        sheet("Modifier le projet"){body,dialog->body.addView(n);body.addView(gap(8));body.addView(bodyText);body.addView(gap(10));body.addView(action("Enregistrer",primary,white){
            val result=JSONObject(py.callAttr("project_update",id,n.text.toString(),bodyText.text.toString()).toString())
            if(result.optBoolean("ok")){dialog.dismiss();showProject(id)}else toast(result.optString("error","Modification impossible"))
        })}
    }

    private fun chooseProjectUpload(id:String)=chooseImport(place("project",id))

    private fun showAutomations() {
        val previousSession=currentSession
        screen="automations";currentSession=null;frame();root.addView(topBar("Automatisations","Tâches dans leurs discussions d’origine"));root.addView(separator())
        val (_,body)=scrollArea(18)
        body.addView(gap(6))
        body.addView(label("Les tâches différées s’exécutent dans le même fil, sans créer une nouvelle conversation. Demandez à NEMESIS de programmer une tâche depuis ce fil.",14f,muted))
        body.addView(gap(12))
        if(previousSession!=null) body.addView(action("‹  Revenir à la discussion ouverte",pale,primary){showChat(previousSession)}.apply{gravity=Gravity.START})
        body.addView(action("↻  Actualiser",Color.TRANSPARENT,primary){showAutomations()}.apply{gravity=Gravity.START})
        body.addView(gap(10))
        val data=try{JSONObject(py.callAttr("automation_list_all").toString())}catch(e:Exception){JSONObject().put("success",false).put("error",e.message?:"Indisponible")}
        val items=data.optJSONArray("automations")?:JSONArray()
        if(!data.optBoolean("success")) body.addView(label(data.optString("error","Automatisations indisponibles"),13f,danger))
        else if(items.length()==0) body.addView(label("Aucune automatisation pour le moment.",14f,muted).apply{setPadding(dp(10),dp(15),0,dp(12))})
        for(i in 0 until items.length()) {
            val item=items.optJSONObject(i)?:continue
            val id=item.optString("id");val sid=item.optString("session_id");val title=item.optString("title","Automatisation")
            val status=item.optString("status");val repeating=when(item.optString("repeat")){"daily"->" · chaque jour";"weekly"->" · chaque semaine";else->""}
            val whenText=try{java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,java.text.DateFormat.SHORT,java.util.Locale.getDefault()).format(java.util.Date((item.optDouble("run_at")*1000).toLong()))}catch(_:Exception){"Heure non disponible"}
            val state=when(status){"scheduled"->"À venir$repeating";"running"->"En cours";"completed"->"Terminée";"failed"->"Échec";"cancelled"->"Annulée";"paused"->"Désactivée";else->status}
            val card=column().apply{setPadding(dp(15),dp(13),dp(15),dp(13));background=shape(white,16,line)}
            card.addView(label(title,15f,strong,true));card.addView(gap(4))
            card.addView(label("$state · $whenText",12f,if(status=="failed")danger else primary));card.addView(gap(3))
            card.addView(label("${item.optString("mode").replaceFirstChar{if(it.isLowerCase())it.titlecase() else it.toString()}} · ${item.optString("conversation","Discussion")}",11.5f,muted))
            if(item.optString("last_error").isNotBlank())card.addView(label(item.optString("last_error").take(160),11f,danger))
            val buttons=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};buttons.addView(action("Ouvrir le fil",pale,primary){if(sid.isNotBlank())showChat(sid)}.apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,dp(42),1f))
            if(status=="scheduled" || status=="paused") {
                buttons.addView(View(this),LinearLayout.LayoutParams(dp(6),1))
                buttons.addView(action(if(status=="scheduled")"Désactiver" else "Réactiver",Color.TRANSPARENT,if(status=="scheduled")danger else primary){
                    val method=if(status=="scheduled")"automation_pause" else "automation_resume"
                    val result=try{JSONObject(py.callAttr(method,"",id,true).toString())}catch(e:Exception){JSONObject().put("success",false).put("error",e.message)}
                    if(result.optBoolean("success"))showAutomations() else toast(result.optString("error","Modification impossible"))
                }.apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,dp(42),1f))
            }
            card.addView(gap(6));card.addView(buttons)
            if(status!="running")card.addView(action("Supprimer cette automatisation",Color.TRANSPARENT,danger){
                sheet("Supprimer la tâche ?","La tâche sera retirée et son alarme annulée. La discussion d’origine reste intacte."){confirm,_ ->
                    confirm.addView(action("Supprimer",danger,white){
                        val result=try{JSONObject(py.callAttr("automation_delete","",id,true).toString())}catch(e:Exception){JSONObject().put("success",false).put("error",e.message)}
                        if(result.optBoolean("success"))showAutomations() else toast(result.optString("error","Suppression impossible"))
                    })
                }
            }.apply{gravity=Gravity.START})
            body.addView(card);body.addView(gap(9))
        }
    }

    private fun sessionOptions(session:JSONObject) {
        val id=session.getString("id"); val title=session.optString("title"); val pinned=session.optInt("pinned")==1
        sheet("Discussion", title) { body, dialog ->
            body.addView(sheetRow("Renommer", "Modifier le nom affiché") { dialog.dismiss(); renameSession(id,title) }); body.addView(gap(8))
            body.addView(sheetRow(if(pinned) "Désépingler" else "Épingler", "Retrouver rapidement cette discussion") {
                val result=try{JSONObject(py.callAttr("pin_session",id,!pinned).toString())}catch(e:Exception){JSONObject().put("ok",false).put("error",e.message)}
                if(result.optBoolean("ok")){dialog.dismiss();refreshCurrentScreen()}else toast(result.optString("error","Épinglage impossible"))
            }); body.addView(gap(8))
            body.addView(sheetRow("Supprimer", "Supprimer uniquement la copie locale") { dialog.dismiss(); confirmDelete(id) })
        }
    }
    private fun renameSession(id:String, old:String) {
        if(busy) { toast("Attendez la fin de la tâche avant de renommer."); return }
        sheet("Renommer la discussion") { body, dialog ->
            val input=formField("Nom de la discussion",old); body.addView(input); body.addView(gap(15))
            body.addView(action("Enregistrer",primary,white) {
                if(busy) { toast("Attendez la fin de la tâche avant de renommer."); return@action }
                val result=JSONObject(py.callAttr("rename_session",id,input.text.toString()).toString())
                if(result.optBoolean("ok")) { dialog.dismiss(); refreshCurrentScreen() } else toast(result.optString("error"))
            })
        }
    }
    private fun confirmDelete(id:String) {
        if(busy) { toast("Attendez la fin de la réponse."); return }
        sheet("Supprimer la discussion ?", "Seule la discussion sur cet appareil sera supprimée. Cette action ne supprime rien chez le fournisseur.") { body, dialog ->
            body.addView(action("Supprimer",danger,white) {
                val result=try{JSONObject(py.callAttr("delete_session",id).toString())}catch(e:Exception){JSONObject().put("ok",false).put("error",e.message?:"Suppression impossible")}
                if(result.optBoolean("ok")){dialog.dismiss();drafts.remove(id);if(currentSession==id)showHome()else refreshCurrentScreen()}
                else toast(result.optString("error","Suppression impossible"))
            }); body.addView(gap(8))
            body.addView(action("Annuler",Color.TRANSPARENT,muted) { dialog.dismiss() })
        }
    }
    private fun bubble(role:String, text:String, sessionId:String?=null, messageId:Long=0L, durationMs:Long?=null, initialRating:Int=0, attachmentData:JSONArray?=null,showCopy:Boolean=false): View {
        val row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=if(role=="user") Gravity.END else Gravity.START }
        val card=column().apply {
            setPadding(dp(if(role=="assistant")2 else 15),dp(11),dp(if(role=="assistant")2 else 15),dp(12)); background=if(role=="assistant")null else shape(if(role=="user")sidebar else pale,18,if(role=="error")line else null)
            if(currentMode=="chat" || role=="error"){addView(label(if(role=="user") "VOUS" else if(role=="error") "Attention" else "NEMESIS",11f,if(role=="error") danger else muted,true));addView(gap(5))}
            val msg=label("",if(role=="assistant" && currentMode!="chat")17f else 16f,if(role=="error") danger else strong).apply { if(role=="assistant" && currentMode!="chat")typeface=StudioDesign.display;setTextIsSelectable(true); setLineSpacing(dp(3).toFloat(),1f) }
            if (text.length <= 8_000) {
                if(role=="user" || role=="error") msg.text=text else markdown.setMarkdown(msg,text)
                addView(msg)
            } else {
                // Keep the full original message for copy/storage. Rendering a single
                // huge TextView can block weaker 32-bit devices for many seconds.
                // Pages are plain text to avoid breaking Markdown fences mid-block.
                val cuts=mutableListOf(0); var at=0
                while(at<text.length) {
                    var end=minOf(at+8_000,text.length)
                    if(end<text.length && Character.isHighSurrogate(text[end-1]) && Character.isLowSurrogate(text[end])) end--
                    at=end; cuts.add(at)
                }
                var page=0; val info=label("",11f,muted)
                val navigation=LinearLayout(this@MainActivity).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
                lateinit var previous:TextView; lateinit var next:TextView
                fun display() {
                    msg.text=text.substring(cuts[page],cuts[page+1])
                    info.text="Texte long, affichage brut · partie ${page+1}/${cuts.size-1}"
                    previous.isEnabled=page>0; previous.alpha=if(previous.isEnabled) 1f else .35f
                    next.isEnabled=page<cuts.size-2; next.alpha=if(next.isEnabled) 1f else .35f
                }
                previous=action("‹ Précédent",pale,primary) { if(page>0) { page--; display() } }.apply { contentDescription="Partie précédente du message" }
                next=action("Suivant ›",pale,primary) { if(page<cuts.size-2) { page++; display() } }.apply { contentDescription="Partie suivante du message" }
                addView(info); addView(gap(6)); addView(msg); addView(gap(6))
                navigation.addView(previous,LinearLayout.LayoutParams(0,-2,1f)); navigation.addView(next,LinearLayout.LayoutParams(0,-2,1f)); addView(navigation)
                display()
            }
            if(role=="user" && attachmentData!=null) {
                for(i in 0 until attachmentData.length()) {
                    val item=attachmentData.optJSONObject(i) ?: continue
                    addView(gap(8)); addView(attachmentCard(item))
                }
            }
            if(role=="assistant" && currentMode=="chat" && sessionId!=null && messageId>0L) {
                val footer=LinearLayout(this@MainActivity).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL; setPadding(0,dp(5),0,0) }
                fun marker(symbol:String, description:String, click:()->Unit):TextView = label(symbol,15f,muted).apply {
                    gravity=Gravity.CENTER; contentDescription=description; isClickable=true; isFocusable=true
                    setOnClickListener { click() }
                }
                if(showCopy)footer.addView(marker("⧉","Copier la réponse") {
                    val clipboard=getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Réponse NEMESIS",text)); toast("Réponse copiée")
                },LinearLayout.LayoutParams(dp(40),dp(40)))
                var rating=initialRating
                lateinit var good:TextView; lateinit var bad:TextView
                fun choose(value:Int) {
                    val next=if(rating==value) 0 else value
                    val result=JSONObject(py.callAttr("rate_message",sessionId,messageId,next).toString())
                    if(result.optBoolean("ok")) { rating=next; good.background=if(rating==1) shape(pale,10) else null; bad.background=if(rating== -1) shape(pale,10) else null; good.setTextColor(if(rating==1) primary else muted); bad.setTextColor(if(rating== -1) danger else muted); good.contentDescription=if(rating==1) "Bonne réponse, sélectionné" else "Bonne réponse"; bad.contentDescription=if(rating== -1) "Mauvaise réponse, sélectionné" else "Mauvaise réponse" }
                    else toast("Évaluation non enregistrée")
                }
                good=marker("👍","Bonne réponse") { choose(1) }; bad=marker("👎","Mauvaise réponse") { choose(-1) }
                good.setTextColor(if(rating==1) primary else muted); bad.setTextColor(if(rating== -1) danger else muted); good.background=if(rating==1) shape(pale,10) else null; bad.background=if(rating== -1) shape(pale,10) else null
                footer.addView(good,LinearLayout.LayoutParams(dp(40),dp(40))); footer.addView(bad,LinearLayout.LayoutParams(dp(40),dp(40)))
                if(durationMs!=null) {
                    val seconds=(durationMs+500)/1000
                    val elapsed=if(seconds<60) "${seconds} s" else "${seconds/60} min ${seconds%60} s"
                    footer.addView(label("◷  $elapsed",11f,muted).apply { contentDescription="Temps de réponse : $elapsed"; setPadding(dp(5),0,0,0) })
                }
                addView(footer)

            }
        }
        val paneWidth=if(isWideLayout()) wideContentWidthPx() else resources.displayMetrics.widthPixels
        val width = (paneWidth * if(role=="user") .83 else .90).toInt()
        row.addView(card,LinearLayout.LayoutParams(if(role=="assistant" && currentMode!="chat")-1 else width,-2)); return row
    }
    private fun legacyMemoryTool(raw:String):View? {
        val v=try{JSONObject(raw)}catch(_:Exception){return null};if(v.optString("name") !in setOf("memory_add","memory_update","memory_delete"))return null
        val r=v.optJSONObject("result");return label(if(r?.optBoolean("pending")==true)"Mise à jour de la mémoire…" else if(r?.optBoolean("success")==true)"Mémoire mise à jour" else "Mise à jour de la mémoire impossible",12f,muted)
    }
    private fun artifactTile(path:String,click:()->Unit):View {
        val ext=File(path).extension.uppercase(java.util.Locale.ROOT);val fmt=when(ext){"PDF"->"Document PDF";"DOCX"->"Document Word";"XLSX"->"Classeur Excel";"PY"->"Source Python";else->"Fichier du workspace"}
        return LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(9),dp(12),dp(9));background=touch(white,13,line);minimumHeight=dp(58);isFocusable=true;contentDescription="Ouvrir le fichier $path";setOnClickListener{click()}
            val badge=label(ext.take(5).ifEmpty{"FIC"},10f,primary,true).apply{gravity=Gravity.CENTER;background=shape(pale,8)};addView(badge,LinearLayout.LayoutParams(dp(43),dp(38)))
            val titles=column().apply{setPadding(dp(12),0,dp(8),0);addView(label(File(path).name,14f,strong,true).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END});addView(label(fmt,12f,muted))};addView(titles,LinearLayout.LayoutParams(0,-2,1f));addView(icon("right",muted),LinearLayout.LayoutParams(dp(15),dp(15)))
        }
    }
    private fun recoverChat(id:String,known:String) {
        sheet("Reprendre la discussion", "Le dernier message a peut-être été envoyé à DeepSeek. Il ne sera pas renvoyé automatiquement. Vérifiez la conversation avant de continuer.") { body, dialog ->
            val url=formField("URL de la conversation DeepSeek",known); body.addView(url); body.addView(gap(10))
            body.addView(action("Reprendre",primary,white) {
                val result=JSONObject(py.callAttr("recover_session",id,url.text.toString()).toString())
                if(result.optBoolean("ok")) { dialog.dismiss(); showChat(id) } else toast(result.optString("error"))
            })
        }
    }
    private fun showChat(id: String) = showChat(id, null)
    private fun showChat(id: String, preservedScrollY:Int?) {
        val switched = screen != "chat" || currentSession != id
        currentSession=id; screen="chat"
        val ticket=++chatLoadSerial; chatLoadingId=id
        val count=historyVisible[id] ?: 20
        if(switched) {
            frame(); root.addView(topBar("NEMESIS", "Chargement de la discussion…")); root.addView(separator())
            root.addView(label("Chargement…",14f,muted).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(-1,0,1f))
        }
        try { chatLoader.execute {
            val session=try { JSONObject(py.callAttr("get_session",id,count,true).toString()) }
                catch(e:Exception) { JSONObject().put("ok",false).put("error",e.message ?: "Chargement impossible") }
            runOnUiThread {
                if (isFinishing || isDestroyed || ticket != chatLoadSerial || screen != "chat" || currentSession != id) return@runOnUiThread
                chatLoadingId=null
                if(!session.optBoolean("ok")) { toast(session.optString("error","Discussion introuvable")); showHome() }
                else renderChat(id,preservedScrollY,session)
            }
        } } catch (_:java.util.concurrent.RejectedExecutionException) { chatLoadingId=null }
    }
    private fun renderChat(id:String,preservedScrollY:Int?,session:JSONObject,newDraft:Boolean=false) {
        val position=if(transcriptKey==id && activeTranscript?.isAttachedToWindow==true)activeTranscript?.mark() else restoredPosition ?: preservedScrollY?.let{TranscriptScroll.Position(false,0,0,it)};restoredPosition=null
        currentSession=if(newDraft)null else id; currentMode=session.optString("mode","work"); currentProjectId=if(session.isNull("project_id")) null else session.optString("project_id").takeIf{it.isNotBlank()};newConversationMode=currentMode;screen="chat";frame()
        val engineCaption=if(InferenceStore.engine(this)==InferenceStore.TH) "TokenHarbor · "+InferenceStore.selected(this) else InferenceStore.title(this)
        root.addView(topBar(session.optString("title").ifBlank{"Nouvelle discussion"},modeName(currentMode)+" · "+engineCaption)); root.addView(separator())
        val scroll=TranscriptScroll(this);scroll.id=R.id.chat_timeline
        val body=column().apply{setPadding(dp(16),dp(14),dp(16),dp(16))};scroll.addView(body)
        val scrollLayer=FrameLayout(this);scrollLayer.addView(scroll,FrameLayout.LayoutParams(-1,-1))
        val down=label("↓",22f,primary,true).apply {
            gravity=Gravity.CENTER;background=touch(white,99,line);elevation=dp(4).toFloat();visibility=View.GONE
            contentDescription="Aller en bas de la discussion";isClickable=true;isFocusable=true;setOnClickListener{scroll.followEnd()}
        }
        scrollLayer.addView(down,FrameLayout.LayoutParams(dp(48),dp(48),Gravity.BOTTOM or Gravity.END).apply{marginEnd=dp(12);bottomMargin=dp(12)})
        scroll.positionChanged={val want=if(scroll.canScrollVertically(1))View.VISIBLE else View.GONE;if(down.visibility!=want)down.visibility=want}
        root.addView(scrollLayer,LinearLayout.LayoutParams(if(isWideLayout())wideContentWidthPx() else -1,0,1f).apply{gravity=Gravity.CENTER_HORIZONTAL})
        val messages=session.optJSONArray("messages")?:JSONArray();var revision=session.optLong("messages_revision");var tailId=0L
        var loadOlder:()->Unit={}
        val previous=column();val previousButton=action("Afficher les messages précédents",pale,primary){loadOlder()}.apply{contentDescription="Afficher les messages précédents"};previous.addView(previousButton);previous.addView(gap(12));previous.visibility=if(session.optBoolean("has_older"))View.VISIBLE else View.GONE;body.addView(previous)
        val empty=column().apply{gravity=Gravity.CENTER;addView(icon("mark"),LinearLayout.LayoutParams(dp(32),dp(32)));addView(gap(12));addView(displayTitle(if(currentMode=="code")"Discussion Code" else "Nouvelle discussion",26f))};body.addView(empty)
        val rows=column();body.addView(rows)
        val records=java.util.TreeMap<Long,JSONObject>();val groups=mutableMapOf<Long,JSONObject>();val groupRev=mutableMapOf<Long,Long>()
        val slots=mutableMapOf<Long,LinearLayout>();val bands=mutableMapOf<Long,TurnActivityBand>();val rendered=mutableMapOf<Long,String>();val pendingTools=mutableListOf<Long>()
        val modern=currentMode=="work" || currentMode=="code"
        scroll.pick={y->var lo=0;var hi=rows.childCount;while(lo<hi){val mid=(lo+hi) ushr 1;if(rows.top+rows.getChildAt(mid).bottom<=y)lo=mid+1 else hi=mid};if(lo==rows.childCount)null else rows.getChildAt(lo).let{(it.tag as Long) to (rows.top+it.top)}}
        scroll.topOf={k->slots[k]?.let{rows.top+it.top}}
        fun readActivity(method:String,turn:Long,value:Long,receive:(JSONObject?)->Unit){
            try{chatLoader.execute{val result=try{JSONObject(py.callAttr(method,id,turn,value).toString())}catch(_:Exception){null};runOnUiThread{if(activeTranscript===scroll && scroll.isAttachedToWindow && !isDestroyed && !isFinishing)receive(result)}}}catch(_:java.util.concurrent.RejectedExecutionException){}
        }
        fun bindRows(payload:JSONObject){
            val items=payload.optJSONArray("messages")?:JSONArray();val incoming=payload.optJSONObject("groups")?:JSONObject();val gen=payload.optLong("messages_revision",revision)
            for(k in incoming.keys()){val t=k.toLong();if(gen>=(groupRev[t]?:-1)){groups[t]=incoming.getJSONObject(k);groupRev[t]=gen}}
            for(i in 0 until items.length()){val row=items.getJSONObject(i);val key=row.getLong("id");records[key]=row;tailId=maxOf(tailId,key)}
            pendingTools.clear();for(g in groups.values){val p=g.optJSONArray("pending")?:continue;for(i in 0 until p.length())pendingTools.add(p.getLong(i))}
            val last=records.lastEntry()?.value;val tailTurn=last?.optLong("turn");val active=busySession==id
            fun kind(rec:JSONObject,g:JSONObject?):String{
                val k=rec.getLong("id");val display=rec.optString("display",rec.optString("role"));if(rec.optString("role")=="assistant" && rec.optString("phase").isEmpty() && rec.optLong("turn")>0 && g!=null && k<g.optLong("last_tool")){return if(k==g.optLong("intro") && k<g.optLong("first"))"intro" else "note"};return display
            }
            val order=linkedSetOf<Long>();val kinds=mutableMapOf<Long,String>()
            for((key,rec) in records){val t=rec.optLong("turn");val g=groups[t];val k=kind(rec,g);kinds[key]=k
                if(modern && k!="user" && g!=null && g.optInt("items")>0 && key>=g.optLong("first"))order.add(-1L-t)
                if(!modern || k !in setOf("tool","note"))order.add(key)
            }
            val copyKey=if(!active && last!=null && kinds[last.optLong("id")]=="answer")last.optLong("id") else -1L
            for(k in slots.keys.toList())if(k !in order){rows.removeView(slots.remove(k));bands.remove(k);rendered.remove(k)}
            for((index,k) in order.withIndex()){
                val slot=slots.getOrPut(k){column().also{it.tag=k}}
                if(slot.parent!==rows)rows.addView(slot,index)else if(rows.getChildAt(index)!==slot){rows.removeView(slot);rows.addView(slot,index)}
                if(k<0){val t=-1L-k;val g=groups[t]?:continue;val band=bands.getOrPut(k){TurnActivityBand(this,scroll::inspectControl,{page,cb->readActivity("activity_page",t,page.toLong(),cb)},{key,cb->readActivity("activity_detail",t,key,cb)}).also{slot.addView(it);slot.addView(gap(4))}};band.bind(g,active && tailTurn==t);continue}
                val rec=records[k]?:continue;val role=rec.getString("role");val txt=rec.optString("text");val g=groups[rec.optLong("turn")];val kind=kinds[k];val final=kind=="answer" && g?.optLong("last_answer")==k
                val files=if(modern && final)g?.optJSONArray("files") else null;val signature="$role/$kind/${k==copyKey}/${files?.toString().orEmpty()}"+(if(role=="tool")txt else "");if(rendered[k]==signature)continue
                rendered[k]=signature;slot.removeAllViews();val duration=if(rec.isNull("duration_ms"))null else rec.optLong("duration_ms")
                if(role=="tool"){legacyMemoryTool(txt)?.let{slot.addView(it);slot.addView(gap(5))};continue}
                slot.addView(bubble(role,txt,id,k,duration,rec.optInt("rating"),rec.optJSONArray("attachments"),k==copyKey))
                if(modern && kind=="unconfirmed")slot.addView(label("Aucune création de fichier enregistrée après cette annonce.",12f,muted))
                if(files!=null && files.length()>0){
                    val artifacts=column();slot.addView(artifacts);var nextFile=0
                    fun moreFiles(count:Int){val until=minOf(files.length(),nextFile+count);while(nextFile<until){val f=files.getString(nextFile++);artifacts.addView(artifactTile(f){openLibraryFile(place("session",id),f)});artifacts.addView(gap(6))};if(nextFile<files.length()){val more=action("Afficher d’autres fichiers (${files.length()-nextFile})",Color.TRANSPARENT,primary){};more.setOnClickListener{scroll.inspectHere();artifacts.removeView(more);moreFiles(6)};artifacts.addView(more)}};moreFiles(2)
                }
                if(modern && k==copyKey){val foot=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};foot.addView(iconButton("copy","Copier la réponse",muted){(getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Réponse NEMESIS",txt));toast("Réponse copiée")},LinearLayout.LayoutParams(dp(44),dp(44)));if(duration!=null){val sec=(duration+500)/1000;val d=if(sec<60)"${sec} s" else "${sec/60} min ${sec%60} s";foot.addView(label(d,11f,muted).apply{contentDescription="Durée de la tâche : $d"})};slot.addView(foot)}
                slot.addView(gap(if(kind=="intro")2 else 10))
            }
            val blank=records.isEmpty() && !active;empty.visibility=if(blank)View.VISIBLE else View.GONE;body.gravity=if(blank)Gravity.CENTER else Gravity.TOP
            if(!newDraft)historyVisible[id]=maxOf(historyVisible[id]?:20,records.size,payload.optInt("raw_span"))
        }
        bindRows(session);scroll.restore(position);activeTranscript=scroll;transcriptKey=id
        loadOlder=older@{
            if(!previousButton.isEnabled || rows.childCount==0)return@older
            val before=records.firstKey();val ticket=++chatLoadSerial;chatLoadingId=id;previousButton.isEnabled=false
            try{chatLoader.execute{
                val page=try{JSONObject(py.callAttr("earlier_messages",id,before,true).toString())}catch(_:Exception){null}
                runOnUiThread apply@{
                    if(isFinishing || isDestroyed || ticket!=chatLoadSerial || activeTranscript!==scroll || !scroll.isAttachedToWindow || screen!="chat")return@apply
                    chatLoadingId=null;previousButton.isEnabled=true
                    if(page==null){toast("Impossible de charger les messages précédents.");return@apply}
                    scroll.beforeChange();bindRows(page);previous.visibility=if(page.optBoolean("more"))View.VISIBLE else View.GONE
                }
            }}catch(_:java.util.concurrent.RejectedExecutionException){chatLoadingId=null;previousButton.isEnabled=true}
        }

        val workPanel=column().apply{visibility=if(busySession==id)View.VISIBLE else View.GONE};body.addView(workPanel)
        val draftUser=if(busySession==id && pendingPreview!=null && (0 until messages.length()).none{messages.getJSONObject(it).let{m->m.optString("role")=="user" && m.optString("text")==pendingPreview}})bubble("user",pendingPreview!!)else null
        draftUser?.let{workPanel.addView(it)}
        val status=label("NEMESIS travaille…",13f,primary,true);workPanel.addView(status);workPanel.addView(gap(8))
        val live=label("",15f,strong).apply{this.id=R.id.chat_live;setLineSpacing(dp(3).toFloat(),1f);visibility=View.GONE};workPanel.addView(live);workPanel.addView(gap(10))
        var syncControls:()->Unit={};var uncertain=session.optInt("uncertain")
        if(!newDraft){
            val handler=android.os.Handler(android.os.Looper.getMainLooper());var last="";var working=busySession==id;var catchUp=false
            fun current()=screen=="chat" && currentSession==id && activeTranscript===scroll && scroll.isAttachedToWindow && !isFinishing && !isDestroyed
            // A bounded live tail is not a stable document: once its prefix rolls off, a fixed pixel Y
            // would point at different words. Keep the excerpt being read until the reader leaves it.
            var waitingReader=false;lateinit var update:Runnable
            fun readingLive()=!scroll.following && workPanel.isShown && live.isShown && scroll.scrollY+scroll.height>workPanel.top+live.top
            fun keepExcerpt(task:Runnable):Boolean{
                if(!readingLive())return false
                if(busySession==id)handler.postDelayed(task,300)else{waitingReader=true;syncControls()}
                return true
            }
            val updateShortcut=scroll.positionChanged
            scroll.positionChanged={updateShortcut();if(waitingReader && !readingLive() && current()){waitingReader=false;handler.post(update)}}
            update=object:Runnable{
                override fun run(){
                    if(!current() || keepExcerpt(this))return
                    val after=tailId;val pend=JSONArray(pendingTools.takeLast(64)).toString();val old=revision;val finished=busySession!=id;val force=catchUp || finished;catchUp=false
                    try{streamReader.execute{
                        val snapshot=try{
                            val changed=force || py.callAttr("message_revision",id).toString().toLong()!=old
                            val delta=if(changed)JSONObject(py.callAttr("timeline_delta",id,after,pend,true).toString())else null
                            val text=if(finished)JSONObject() else JSONObject(py.callAttr("live_progress",id,12_000).toString())
                            Pair(delta,text)
                        }catch(_:Exception){null}
                        handler.post apply@{
                            if(!current() || keepExcerpt(this))return@apply
                            if(snapshot==null){if(!finished || working)handler.postDelayed(this,700);return@apply}
                            val (delta,progress)=snapshot;scroll.beforeChange()
                            if(delta!=null && delta.optBoolean("ok")){
                                val newRows=delta.optJSONArray("messages")?:JSONArray();bindRows(delta);revision=delta.optLong("messages_revision");catchUp=delta.optBoolean("more")
                                if((0 until newRows.length()).any{newRows.getJSONObject(it).optString("role")=="user"})draftUser?.visibility=View.GONE
                                root.findViewById<TextView>(R.id.chat_title)?.text=delta.optString("title")
                                uncertain=delta.optInt("uncertain")
                            }
                            val active=busySession==id
                            // If the job finished during this asynchronous read, fetch its committed final row before hiding the live output.
                            if(!finished && !active){handler.post(this);return@apply}
                            if(finished && !active && !catchUp){
                                workPanel.visibility=View.GONE;syncControls();if(working){JobRunner.takeError()?.let{toast(it)};working=false
                                    if(uncertain!=0 && InferenceStore.engine(this@MainActivity)==InferenceStore.NEM)showChat(id)
                                };return@apply
                            }
                            working=active;workPanel.visibility=View.VISIBLE
                            val grouped=modern && (groups[records.lastEntry()?.value?.optLong("turn")]?.optInt("count")?:0)>0
                            if(grouped){workPanel.visibility=View.GONE;live.visibility=View.GONE;last=""}else{status.text="NEMESIS rédige…"}
                            val raw=progress.optString("text","");var first=(raw.length-12000).coerceAtLeast(0);if(first>0 && Character.isLowSurrogate(raw[first]))first++
                            val partial=if(progress.optBoolean("truncated")||first>0)"Aperçu de la fin du flux — la réponse complète est conservée.\n\n"+raw.substring(first)else raw
                            if(!grouped && partial!=last && (partial.isNotEmpty() || delta!=null)){
                                // Plain live text avoids reparsing incomplete Markdown and laying out tables on every token.
                                last=partial;live.text=partial;live.visibility=if(partial.isBlank())View.GONE else View.VISIBLE
                            }
                            handler.postDelayed(this,if(catchUp)0L else if(last.length>9000)550L else 220L)
                        }
                    }}catch(_:java.util.concurrent.RejectedExecutionException){}
                }
            }
            scroll.post(update)
            scroll.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{override fun onViewAttachedToWindow(v:View){};override fun onViewDetachedFromWindow(v:View){handler.removeCallbacks(update)}})
        }
        val short=resources.configuration.screenHeightDp<460
        val compose=column().apply{setBackgroundColor(canvas);setPadding(dp(if(short)10 else 14),dp(4),dp(if(short)10 else 14),dp(if(short)4 else 8))}
        val inference=InferenceStore.engine(this)
        if(inference==InferenceStore.OFF && !busy){
            compose.addView(action("Choisir un moteur d’inférence",pale,primary){startActivityForResult(Intent(this,InferenceActivity::class.java),619)});compose.addView(gap(6))
        }
        if(inference==InferenceStore.NEM && session.optInt("uncertain")==1 && !busy) {
            compose.addView(action("Vérifier la page DeepSeek actuelle",pale,primary) {
                // Do not navigate: a security challenge may be on the live page.
                startActivity(Intent(this, com.nemap.android.BrowserActivity::class.java))
            }.apply { contentDescription="Vérifier la page DeepSeek actuelle" })
            compose.addView(gap(6))
            compose.addView(action("Reprendre la discussion",pale,primary) { recoverChat(id,if(session.isNull("conversation_url")) "" else session.optString("conversation_url", "")) })
            compose.addView(gap(6))
        }
        val pending=attachments[id] ?: mutableListOf()
        if(pending.isNotEmpty()) for(item in pending.toList()) {
            compose.addView(attachmentCard(item) { attachments[id]?.remove(item); File(item.optString("path")).delete(); showChat(id) }); compose.addView(gap(6))
        }
        val box=column().apply { background=shape(white,21,line); setPadding(dp(8),dp(6),dp(8),dp(5)); elevation=dp(1).toFloat() }
        val input=EditText(this).apply {
            this.id=R.id.chat_input; hint="Écrivez à NEMESIS…";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; textSize=16f; setTextColor(strong); setHintTextColor(muted); background=null
            setPadding(dp(12),dp(10),dp(12),dp(5)); minLines=1; maxLines=if(short)2 else 5; setText(drafts[id] ?: "")
            isEnabled=!busy
            addTextChangedListener(object:TextWatcher { override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}; override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){drafts[id]=s?.toString()?:""}; override fun afterTextChanged(s:Editable?){} })
        }
        box.addView(input,LinearLayout.LayoutParams(-1,-2))
        val controls=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
        controls.addView(iconButton("plus","Ajouter une pièce jointe",muted){val target=if(newDraft)materializeDraft(id,currentMode,currentProjectId)?:return@iconButton else id;if(newDraft)showChat(target);attachmentMenu(target)}.apply{isEnabled=!busy},LinearLayout.LayoutParams(dp(48),dp(48)))
        controls.addView(action(InferenceStore.title(this)+"  ▾",Color.TRANSPARENT,muted){startActivityForResult(Intent(this,InferenceActivity::class.java),619)}.apply{contentDescription="Choisir le moteur d’inférence";gravity=Gravity.CENTER_VERTICAL or Gravity.START;textSize=13f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;isEnabled=!busy},LinearLayout.LayoutParams(0,dp(48),1f))
        val send=action(if(busy && busySession==id) "■" else "↑",primary,white) {
            if (busy && busySession==id) { py.callAttr("cancel"); toast("Arrêt demandé…"); return@action }
            val text=input.text.toString().trim(); val list=attachments[id]?.toList() ?: emptyList()
            if((text.isNotEmpty() || list.isNotEmpty()) && !busy) {
                val target=if(newDraft)materializeDraft(id,currentMode,currentProjectId)?:return@action else id
                if(target==id)scroll.followEnd();drafts[target]="";attachments.remove(target);val json=JSONArray();list.forEach{json.put(it)}
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken,0)
                val preview=if(text.isBlank())"Analyse les pièces jointes." else text
                val started=JobRunner.start(applicationContext,target,text,json.toString(),preview,onUnsent={error->
                    drafts[target]=text;if(list.isNotEmpty())attachments[target]=list.toMutableList();if(!isDestroyed&&!isFinishing&&currentSession==target){toast(error);showChat(target)}
                });if(!started){drafts[target]=text;if(list.isNotEmpty())attachments[target]=list.toMutableList()};showChat(target)

            }
        }.apply {
            textSize=20f; setPadding(0,0,0,0); minimumHeight=0; minHeight=0
            background=shape(primary,99); importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isEnabled=(busy && busySession==id) || (!busy && inference!=InferenceStore.OFF && (inference!=InferenceStore.NEM || session.optInt("uncertain")!=1)); alpha=if(isEnabled) 1f else .45f
        }
        val sendTarget=FrameLayout(this).apply {
            contentDescription=if(busy && busySession==id) "Arrêter la tâche" else "Envoyer le message"; isClickable=true; isFocusable=true
            isEnabled=send.isEnabled; setOnClickListener { send.performClick() }
            addView(send,FrameLayout.LayoutParams(dp(38),dp(38),Gravity.CENTER))
        }
        fun updateSend(){val ok=(busy&&busySession==id)||(!busy && inference!=InferenceStore.OFF && (inference!=InferenceStore.NEM||uncertain!=1) && (input.text.isNotBlank()||pending.isNotEmpty()));send.isEnabled=ok;sendTarget.isEnabled=ok;send.alpha=if(ok)1f else .43f}
        syncControls={
            input.isEnabled=!busy;controls.getChildAt(0).isEnabled=!busy;controls.getChildAt(1).isEnabled=!busy
            send.text=if(busySession==id)"■" else "↑";sendTarget.contentDescription=if(busySession==id)"Arrêter la tâche" else "Envoyer le message";updateSend()
        }
        if(busy && busySession!=id)JobRunner.whenIdle{if(activeTranscript===scroll && scroll.isAttachedToWindow)syncControls()}
        input.addTextChangedListener(object:TextWatcher{override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,a:Int){};override fun onTextChanged(s:CharSequence?,st:Int,b:Int,c:Int){updateSend()};override fun afterTextChanged(s:Editable?){}});updateSend()
        controls.addView(sendTarget,LinearLayout.LayoutParams(dp(48),dp(48))); box.addView(controls); compose.addView(box)
        if(!short || (inference==InferenceStore.NEM&&session.optInt("uncertain")==1)) compose.addView(label(if(inference==InferenceStore.NEM && session.optInt("uncertain")==1) "Reprenez la discussion avant d’envoyer ; le dernier message a peut-être été transmis." else "NEMESIS peut se tromper. Vérifiez les informations importantes.",11f,muted).apply { gravity=Gravity.CENTER; setPadding(0,dp(7),0,0) })
        val composeParams=LinearLayout.LayoutParams(if(isWideLayout())wideContentWidthPx() else -1,-2)
        if(isWideLayout()) composeParams.gravity=Gravity.CENTER_HORIZONTAL
        root.addView(compose,composeParams)
        // Keep the reading area and composer visible when the keyboard opens.
    }
    /** Compact attachment cards remain inside the corresponding message bubble. */
    private fun attachmentCard(item:JSONObject, remove:(()->Unit)?=null):View {
        val name=item.optString("name","Pièce jointe")
        val mime=item.optString("mime","")
        val file=try { File(item.optString("path")).canonicalFile } catch(_:Exception) { null }
        val base=File(filesDir,"attachments").canonicalFile
        val safe=file!=null && file.path.startsWith(base.path+File.separator) && file.isFile
        val row=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(6),dp(6),dp(8),dp(6)); background=shape(white,12,line)
            contentDescription="Pièce jointe : $name"
        }
        val thumb=ImageView(this).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP; clipToOutline=true
            contentDescription="Aperçu de $name"
        }
        val box=FrameLayout(this).apply { background=shape(pale,8); clipToOutline=true }
        box.addView(label(if(mime=="application/pdf" || name.endsWith(".pdf",true)) "PDF" else "▤",12f,primary,true).apply { gravity=Gravity.CENTER },FrameLayout.LayoutParams(-1,-1))
        box.addView(thumb,FrameLayout.LayoutParams(-1,-1))
        row.addView(box,LinearLayout.LayoutParams(dp(54),dp(54)))
        val text=column().apply { setPadding(dp(10),0,dp(4),0)
            addView(label(name,13f,strong,true).apply { maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END })
            val size=item.optLong("size",if(safe) file!!.length() else 0)
            val info=if(!safe) "Fichier indisponible" else if(size>=1024*1024) String.format(java.util.Locale.FRANCE,"%.1f Mo",size/1048576.0) else "${maxOf(1,size/1024)} Ko"
            addView(label(info,11f,muted))
        }
        row.addView(text,LinearLayout.LayoutParams(0,-2,1f))
        if(remove!=null) row.addView(action("×",Color.TRANSPARENT,muted) { remove() }.apply { contentDescription="Retirer $name" },LinearLayout.LayoutParams(dp(40),dp(40)))
        if(safe && (mime.startsWith("image/") || mime=="application/pdf" || name.endsWith(".pdf",true))) {
            Thread {
                val bitmap=try {
                    if(mime=="application/pdf" || name.endsWith(".pdf",true)) {
                        android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                            android.graphics.pdf.PdfRenderer(fd).use { pdf ->
                                if(pdf.pageCount==0) null else pdf.openPage(0).use { page ->
                                    val w=200; val h=(w.toFloat()*page.height/page.width).toInt().coerceIn(1,300)
                                    android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888).also { bmp ->
                                        bmp.eraseColor(Color.WHITE); page.render(bmp,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    }
                                }
                            }
                        }
                    } else {
                        val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                        android.graphics.BitmapFactory.decodeFile(file!!.path,opts)
                        opts.inSampleSize=maxOf(1,maxOf(opts.outWidth,opts.outHeight)/200); opts.inJustDecodeBounds=false
                        android.graphics.BitmapFactory.decodeFile(file.path,opts)
                    }
                } catch(_:Exception) { null }
                if(bitmap!=null) thumb.post { if(thumb.isAttachedToWindow) thumb.setImageBitmap(bitmap) else bitmap.recycle() }
            }.start()
        }
        return row
    }
    private fun attachmentMenu(id:String) {
        val session=try { JSONObject(py.callAttr("get_session",id).toString()) } catch(_:Exception) { JSONObject() }
        val mode=session.optString("mode",currentMode)
        val harbor=InferenceStore.engine(this)==InferenceStore.TH
        sheet("Ajouter", if(harbor) "Pièces jointes pour TokenHarbor, selon les réglages du modèle." else when(mode) {
            "chat" -> "Joindre un fichier à cette discussion."
            "code" -> "GitHub et Git utilisent le shell Linux sélectionné; aucun connecteur ni jeton GitHub n’est intégré à l’application."
            else -> "Pièces jointes et outils de travail pour cette discussion."
        }) { body, dialog ->
            if(!harbor && mode=="work") {
                val connector="google_workspace"
                val status=try { JSONObject(py.callAttr("connector_status",connector).toString()) } catch(_:Exception) { JSONObject() }
                val active=try { py.callAttr("connector_active",id,connector).toString()=="true" } catch(_:Exception) { false }
                val summary=if(!status.optBoolean("configured")) "Non configuré · Paramètres → Connecteurs" else if(active) "Actif pour cette discussion${if(status.optString("account").isNotBlank()) " · "+status.optString("account") else ""}" else "Connecté, désactivé pour cette discussion"
                body.addView(sheetRow("Google Workspace",summary) {
                    if(!status.optBoolean("configured")) { dialog.dismiss(); showSettings(); showConnectors() }
                    else {
                        val next=!active; py.callAttr("connector_set_active",id,connector,next)
                        if(screen=="chat" && currentSession==id) showChat(id)
                        dialog.dismiss(); toast(if(next) "Google Workspace activé pour cette discussion" else "Google Workspace désactivé")
                    }
                }); body.addView(gap(8))
            } else if(!harbor && mode=="code") {
                body.addView(sheetRow("Environnement Linux", "Ouvrir Alpine/Debian/SSH et configurer gh/git dans le terminal") {
                    dialog.dismiss(); showExecutionEnvironments()
                }); body.addView(gap(8))
            }
            body.addView(sheetRow("Choisir un fichier",if((attachments[id]?.size ?: 0)>=4) "Maximum 4 fichiers par message" else if(harbor) "Images, PDF, audio ou texte autorisés · 8 Mio cumulés" else "PDF, images et documents") {
                dialog.dismiss()
                if((attachments[id]?.size ?: 0)>=4) { toast("Maximum 4 pièces jointes."); return@sheetRow }
                pickerSession=id
                val intent=Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type="*/*" }
                try { startActivityForResult(intent,302) } catch(_:Exception) { toast("Sélecteur de fichiers indisponible.") }
            })
        }
    }

    private fun googleSignIn() {
        val scopes=arrayOf(
            Scope("https://www.googleapis.com/auth/drive.readonly"),
            Scope("https://www.googleapis.com/auth/drive.file"),
            Scope("https://www.googleapis.com/auth/documents"),
            Scope("https://www.googleapis.com/auth/spreadsheets")
        )
        val options=GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail().requestScopes(scopes[0],*scopes.drop(1).toTypedArray()).build()
        try { startActivityForResult(GoogleSignIn.getClient(this,options).signInIntent,303) }
        catch(e:Exception) { toast("Google Sign-In indisponible : ${e.message}") }
    }

    private fun showConnectors() {
        screen="connectors"; currentSession=null; frame()
        root.addView(topBar("Connecteurs","Services et outils externes")); root.addView(separator())
        val (_,body)=scrollArea(20)
        body.addView(gap(6)); body.addView(label("Connecter vos services",23f,strong,true)); body.addView(gap(6))
        body.addView(label("Les connecteurs MCP exposent les outils publiés par chaque service. Les jetons Bearer sont chiffrés dans Android Keystore. Testez chaque connexion avant utilisation.",14f,muted)); body.addView(gap(20))
        body.addView(label("CONNECTEUR NATIF",11f,muted,true)); body.addView(gap(8))
        val google=JSONObject(try{py.callAttr("connector_status","google_workspace").toString()}catch(_:Exception){"{}"})
        body.addView(settingCard("Google Workspace",if(google.optBoolean("configured"))"Compte lié · Drive à tester" else "Drive, Docs et Sheets · connexion Google") { editGoogleConnector() }); body.addView(gap(18))
        body.addView(label("CATALOGUE MCP",11f,muted,true)); body.addView(gap(8))
        val catalog = listOf(
            Triple("GitHub", "Dépôts, code et outils GitHub · authentification requise", "https://api.githubcopilot.com/mcp/"),
            Triple("Slack", "Recherche et actions dans les espaces Slack · authentification requise", "https://mcp.slack.com/mcp"),
            Triple("Notion", "Pages, bases de données et recherche Notion · authentification requise", "https://mcp.notion.com/mcp"),
            Triple("Linear", "Issues, projets et cycles Linear · authentification requise", "https://mcp.linear.app/mcp"),
            Triple("Atlassian", "Jira et Confluence · authentification requise", "https://mcp.atlassian.com/v2/mcp"),
            Triple("Figma", "Fichiers de design et FigJam · authentification requise", "https://mcp.figma.com/mcp"),
            Triple("Sentry", "Incidents et erreurs de vos projets · authentification requise", "https://mcp.sentry.dev/mcp")
        )
        val savedMcp = JSONArray(try { py.callAttr("mcp_servers").toString() } catch (_:Exception) { "[]" })
        val testState = getSharedPreferences("mcp_connection_status", MODE_PRIVATE)
        for ((name, description, endpoint) in catalog) {
            var configuredId = ""
            for (i in 0 until savedMcp.length()) {
                val server = savedMcp.optJSONObject(i) ?: continue
                if (server.optString("name").equals(name, true) || server.optString("target").trimEnd('/') == endpoint.trimEnd('/')) {
                    configuredId = server.optString("id"); break
                }
            }
            val status = when {
                configuredId.isBlank() -> "DISPONIBLE · non configuré"
                testState.getBoolean(configuredId, false) -> "CONNECTÉ · dernier test positif"
                else -> "CONFIGURÉ · connexion à tester"
            }
            body.addView(settingCard(name, "$status\n$description") {
                if (configuredId.isNotBlank()) mcpServerOptions(configuredId, name) else addMcpServer(name, endpoint)
            }); body.addView(gap(8))
        }
        body.addView(gap(10))
        body.addView(label("Connecteurs natifs et serveurs distants sont séparés : le catalogue ne signifie pas qu’un compte est lié. Les serveurs OAuth peuvent nécessiter une étape d’autorisation que NEMESIS ne prend pas encore en charge automatiquement.",12f,muted)); body.addView(gap(18))
        body.addView(label("AUTRES SERVICES",11f,muted,true)); body.addView(gap(8))
        body.addView(action("＋  Ajouter un serveur MCP personnalisé",pale,primary){addMcpServer()}); body.addView(gap(8))
        body.addView(action("Gérer et tester les connecteurs configurés",white,strong){showMcpServers()}.apply{background=shape(white,14,line)}); body.addView(gap(12))
        body.addView(label("Les services qui exigent OAuth doivent fournir un jeton d’accès compatible ou une configuration OAuth propre au service. Un connecteur n’est pas annoncé comme actif avant un test positif.",12f,muted))
    }

    private fun editGoogleConnector() {
        val old=JSONObject(try { py.callAttr("connector_status","google_workspace").toString() } catch(_:Exception) { "{}" })
        sheet("Google Workspace", "Connexion via l’écran Google officiel, pas dans la WebView DeepSeek. Le projet Android doit être enregistré dans Google Cloud Console (APIs Drive, Docs et Sheets activées, OAuth client Android avec le package et le certificat de signature). Accès Drive en lecture + création/modification des fichiers créés par NEMESIS.") { body, dialog ->
            if(old.optBoolean("configured")) {
                body.addView(label("Compte lié : ${old.optString("account")} · l’accès Drive doit être vérifié",14f,strong)); body.addView(gap(12))
                body.addView(action("Tester l’accès Google Drive",pale,primary) {
                    toast("Vérification de l’accès Google Drive…")
                    Thread {
                        val result=try { JSONObject(py.callAttr("google_test_config").toString()) }
                            catch(e:Exception) { JSONObject().put("ok",false).put("error",e.message ?: "Erreur") }
                        runOnUiThread {
                            if(!isFinishing && !isDestroyed) toast(if(result.optBoolean("ok")) "Google Drive fonctionne pour ${result.optString("account")}" else result.optString("error","Test Google impossible"))
                        }
                    }.start()
                }); body.addView(gap(8))
                body.addView(action("Déconnecter ce compte",Color.TRANSPARENT,danger) {
                    val options=GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN).requestEmail().build()
                    GoogleSignIn.getClient(this,options).revokeAccess().addOnCompleteListener { task ->
                        py.callAttr("connector_disconnect","google_workspace"); dialog.dismiss(); showSettings()
                        if(!task.isSuccessful) toast("Compte déconnecté localement ; révocation Google à confirmer en ligne.")
                    }
                }); body.addView(gap(8))
            }
            body.addView(action(if(old.optBoolean("configured")) "Reconnecter Google" else "Se connecter avec Google",primary,white) { dialog.dismiss(); googleSignIn() })
        }
    }
    private fun volumeId()=py.callAttr("volume_identity").toString()
    private fun place(kind:String,key:String="")=Place(kind,key,volumeId())
    private fun envTitle(env:String)=when{env=="alpine"->"Alpine Linux";env=="debian"->"Debian Linux";env.startsWith("ssh:")->"Serveur SSH";else->"Linux inactif"}
    private fun chooseWorkspaceTarget() {
        val env=volumeId();if(env=="none"){showExecutionEnvironments();return}
        val sessions=JSONArray(py.callAttr("list_sessions").toString());val projects=JSONArray(py.callAttr("project_list").toString())
        sheet("Importer un fichier","Choisissez le dossier Linux de destination. Cela n’envoie aucun message."){body,dialog->
            fun row(title:String,sub:String,p:Place){body.addView(itemRow("files",title,sub){dialog.dismiss();chooseImport(p)});body.addView(gap(6))}
            row("Terminal Linux",envTitle(env),Place("Terminal","",env))
            for(i in 0 until projects.length()){val it=projects.getJSONObject(i);row(it.optString("name"),"Projet",Place("project",it.getString("id"),env))}
            for(i in 0 until sessions.length()){val it=sessions.getJSONObject(i);if(it.isNull("project_id"))row(it.optString("title"),modeName(it.optString("mode")),Place("session",it.getString("id"),env))}
        }
    }
    private fun chooseImport(p:Place){
        if(p.env=="none"){showExecutionEnvironments();return};uploadPlace=p
        try{startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="*/*"},304)}catch(_:Exception){uploadPlace=null;toast("Sélecteur de fichiers indisponible.")}
    }
    private fun sizeLabel(value:Long):String=when{value<1024L->"$value o";value<1048576L->"${(value+1023)/1024} Kio";else->String.format(java.util.Locale.FRENCH,"%.1f Mio",value/1048576.0)}
    private fun showFiles(){
        screen="files";currentSession=null;currentProjectId=null;frame();root.addView(topBar("Fichiers","Bibliothèque"));root.addView(separator());val (_,body)=scrollArea(22)
        val env=volumeId();body.addView(gap(10));body.addView(eyebrow("VOLUME LINUX"));body.addView(gap(10));body.addView(displayTitle("Vos fichiers",34f));body.addView(gap(7));body.addView(label("Retrouvez les fichiers créés dans Linux. Exportez une copie vers Téléchargements quand vous en avez besoin.",14.5f,muted));body.addView(gap(16))
        val status=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};status.addView(label(envTitle(env),12f,primary,true).apply{background=shape(pale,14);setPadding(dp(11),dp(5),dp(11),dp(5))});status.addView(View(this),LinearLayout.LayoutParams(0,1,1f));status.addView(action(if(env=="none")"Choisir un environnement" else "Importer un fichier",Color.TRANSPARENT,primary){if(env=="none")showExecutionEnvironments()else chooseWorkspaceTarget()});body.addView(status);body.addView(gap(10));body.addView(separator());body.addView(gap(18));body.addView(eyebrow("EMPLACEMENTS"));body.addView(gap(10));val list=column();body.addView(list);list.addView(label("Lecture du volume…",14f,muted));root.addView(bottomNav("files"))
        Thread{try{val groups=JSONArray(py.callAttr("library_index").toString());runOnUiThread{if(!list.isAttachedToWindow)return@runOnUiThread;list.removeAllViews();for(i in 0 until groups.length()){val g=groups.getJSONObject(i);val n=g.optInt("count");val caption=if(n<0)"Sur le serveur SSH" else "${n}${if(g.optBoolean("more"))"+" else ""} fichier${if(n==1)"" else "s"}";val place=Place(g.getString("kind"),g.optString("key"),env);val title=g.optString("title");list.addView(itemRow("files",title,g.optString("caption")+" · "+caption){showGroup(place,title)});list.addView(gap(7))};if(groups.length()==0){list.addView(itemRow("files","Aucun fichier pour le moment",if(env=="none")"Choisissez un environnement Linux pour commencer." else "Créez un fichier dans une discussion ou dans le terminal."){if(env=="none")showExecutionEnvironments()else showHome()})}}}catch(e:Exception){runOnUiThread{if(list.isAttachedToWindow){list.removeAllViews();list.addView(label("Lecture impossible : ${e.message}",14f,danger))}}}}.start()
    }
    private fun showSessionFiles(id:String)=showGroup(place("session",id),"Fichiers de la discussion")
    private fun showGroup(p:Place,title:String){
        if(volumeId()!=p.env){toast("L’environnement a changé. Rouvrez Fichiers.");return}
        sheet(title,envTitle(p.env)+" · Espace de travail"){body,dialog->
            if(p.env!="none" && p.kind!="Recovered"){body.addView(action("Importer ici",pale,primary){dialog.dismiss();chooseImport(p)});body.addView(gap(7))}
            if(p.env!="none" && p.kind in listOf("session","Terminal")){body.addView(action("Ouvrir le terminal",Color.TRANSPARENT,primary){dialog.dismiss();showExecutionTerminal(p.env.substringBefore(':'),if(p.kind=="session")p.key else null)});body.addView(gap(5))}
            val files=column();body.addView(files);files.addView(label("Lecture des fichiers…",14f,muted))
            Thread{try{val rows=JSONArray(py.callAttr("library_files",p.kind,p.key,p.env).toString());runOnUiThread{if(!dialog.isShowing)return@runOnUiThread;files.removeAllViews();for(i in 0 until rows.length()){val obj=rows.getJSONObject(i);val n=obj.getString("name");files.addView(itemRow("file",n,sizeLabel(obj.optLong("size"))){dialog.dismiss();openLibraryFile(p,n)});files.addView(gap(5))};if(rows.length()==0)files.addView(label("Ce dossier est vide.",14f,muted));if(rows.length()==200)files.addView(label("Affichage limité aux 200 premiers fichiers.",12f,muted))}}catch(e:Exception){runOnUiThread{if(dialog.isShowing){files.removeAllViews();files.addView(label(e.message?:"Lecture impossible",14f,danger))}}}}.start()
        }
    }
    private fun openLibraryFile(p:Place,name:String){
        val owner=root;Thread{var temp:File?=null;try{val ext=File(name).extension.take(14).filter{it.isLetterOrDigit()};val f=File.createTempFile("ui-view-",if(ext.isBlank())".bin" else ".$ext",transferDir);temp=f;py.callAttr("library_snapshot",p.kind,p.key,name,f.path,p.env);runOnUiThread{if(!owner.isAttachedToWindow||isFinishing||isDestroyed)f.delete()else showFile(name,f)}}catch(e:Exception){temp?.delete();runOnUiThread{if(!isDestroyed)toast(e.message?:"Fichier inaccessible")}}}.start()
    }
    private fun docxText(file:File):String {
        java.util.zip.ZipFile(file).use { zip ->
            val entry=zip.getEntry("word/document.xml") ?: return "Document Word non reconnu."
            if(entry.size > 2_000_000L) return "Document trop volumineux pour cet aperçu."
            val xml=zip.getInputStream(entry).use { input ->
                val out=java.io.ByteArrayOutputStream(); val b=ByteArray(8192); var total=0
                while(true) { val n=input.read(b); if(n<0) break; total+=n; if(total>2_000_000) throw IllegalArgumentException("Document trop volumineux"); out.write(b,0,n) }; out.toByteArray()
            }
            val parser=android.util.Xml.newPullParser(); parser.setInput(xml.inputStream(),"UTF-8")
            val result=StringBuilder(); var event=parser.eventType; var inText=false
            while(event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT && result.length<50_000) {
                val local=parser.name?.substringAfter(':')
                if(event==org.xmlpull.v1.XmlPullParser.START_TAG && local=="t") inText=true
                if(event==org.xmlpull.v1.XmlPullParser.TEXT && inText) result.append(parser.text)
                if(event==org.xmlpull.v1.XmlPullParser.END_TAG && local=="t") inText=false
                if(event==org.xmlpull.v1.XmlPullParser.END_TAG && local=="p") result.append('\n')
                event=parser.next()
            }
            return result.toString().ifBlank { "Aucun texte à afficher." }
        }
    }
    private fun showFile(name:String,file:File){
        if(!temporary(file)||!file.isFile){toast("Aperçu indisponible");return};var exporting=false
        val preview=sheet(File(name).name,"Aperçu · "+sizeLabel(file.length())) {body,dialog->
            body.addView(action("Exporter vers Téléchargements",primary,white){
                val mime=android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())?:"application/octet-stream"
                try{selectedFile=file.path;exporting=true
                    val downloads=android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:Download")
                    startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type=mime;putExtra(Intent.EXTRA_TITLE,File(name).name);putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,downloads)},301);dialog.dismiss()
                }catch(_:Exception){selectedFile=null;exporting=false;toast("Sélecteur d’export indisponible")}
            });body.addView(gap(14))
            try {
                when (file.extension.lowercase()) {
                    "pdf" -> android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                        android.graphics.pdf.PdfRenderer(descriptor).use { pdf ->
                            val count=minOf(pdf.pageCount,10)
                            for (i in 0 until count) pdf.openPage(i).use { page ->
                                val width=minOf(720,resources.displayMetrics.widthPixels-dp(70)).coerceAtLeast(240)
                                val height=(width.toFloat()*page.height/page.width).toInt().coerceAtMost(2000)
                                val bitmap=android.graphics.Bitmap.createBitmap(width,height,android.graphics.Bitmap.Config.ARGB_8888); bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                body.addView(ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds=true; contentDescription="Page ${i+1} du document" },LinearLayout.LayoutParams(-1,-2)); body.addView(gap(10))
                            }
                            if(pdf.pageCount>count) body.addView(label("Aperçu limité aux 10 premières pages.",12f,muted))
                        }
                    }
                    "png","jpg","jpeg","webp" -> {
                        val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                        android.graphics.BitmapFactory.decodeFile(file.path,opts); opts.inSampleSize=maxOf(1,maxOf(opts.outWidth,opts.outHeight)/1600); opts.inJustDecodeBounds=false
                        val bitmap=android.graphics.BitmapFactory.decodeFile(file.path,opts) ?: throw IllegalArgumentException("Image invalide")
                        body.addView(ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds=true },LinearLayout.LayoutParams(-1,-2))
                    }
                    "docx" -> body.addView(label(docxText(file),14f,strong).apply { setTextIsSelectable(true); setPadding(dp(12),dp(12),dp(12),dp(12)); background=shape(canvas,14) })
                    "txt","md","csv","json","xml","html","py","js","kt","java","log","yaml","yml" -> {
                        val preview=file.bufferedReader().use { val chars=CharArray(50_000); val n=it.read(chars); if(n>0) String(chars,0,n) else "Fichier vide" }
                        body.addView(label(preview,13f,strong).apply { setTextIsSelectable(true); typeface=Typeface.MONOSPACE; setPadding(dp(12),dp(12),dp(12),dp(12)); background=shape(canvas,14) })
                    }
                    else -> body.addView(label("Aperçu de ce format indisponible. Vous pouvez l’exporter.",14f,muted))
                }
            } catch(e:Exception) { body.addView(label("Aperçu impossible : ${e.message ?: "fichier invalide"}",13f,danger)) }
        };preview.setOnDismissListener{if(!exporting)file.delete()}
    }
    @Deprecated("Deprecated in Java") override fun onActivityResult(request:Int, result:Int, data:Intent?) {
        super.onActivityResult(request,result,data)
        if(request==619){refreshCurrentScreen();return}
        if(request==303) {
            if(result==RESULT_OK && data!=null) {
                try {
                    val account=GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException::class.java)
                    val email=account.email ?: throw IllegalStateException("Google n’a pas fourni l’adresse du compte")
                    GoogleWorkspaceBridge.saveAccount(email)
                    py.callAttr("connector_refresh_status")
                    toast("Compte Google lié : $email. Teste l’accès Drive dans Connecteurs.")
                    if(screen=="settings") showSettings()
                } catch(e:Exception) {
                    val status=(e as? com.google.android.gms.common.api.ApiException)?.statusCode
                    val message=when(status) {
                        10 -> "OAuth Google mal configuré : ajoute le package com.nemesis.apk et le SHA‑1 de signature dans Google Cloud Console."
                        12501 -> "Connexion Google annulée."
                        else -> "Connexion Google échouée : ${e.message ?: "erreur inconnue"}"
                    }
                    toast(message)
                }
            } else toast("Connexion Google annulée.")
            return
        }
        val uri=data?.data
        if(request==301){val saved=selectedFile;selectedFile=null;val f=saved?.let{File(it)}?:return;if(!temporary(f))return
            if(result!=RESULT_OK||uri==null){f.delete();return};Thread{try{f.inputStream().use{src->val out=contentResolver.openOutputStream(uri)?:throw java.io.IOException("Destination indisponible");out.use{src.copyTo(it)}};runOnUiThread{toast("Copie exportée")}}catch(_:Exception){runOnUiThread{toast("Export impossible")}}finally{f.delete()}}.start();return}
        if(request==304){val pl=uploadPlace;uploadPlace=null;if(result!=RESULT_OK||uri==null||pl==null)return
            Thread{var tmp:File?=null;try{
                var name="fichier";contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())name=it.getString(0)?:name};name=File(name.replace('\\','/')).name.filter{it.code>=32}.trim().trim('.').take(150).ifBlank{"fichier"}
                val f=File.createTempFile("ui-import-",".tmp",transferDir);tmp=f;val input=contentResolver.openInputStream(uri)?:throw java.io.IOException("Fichier illisible");input.use{src->f.outputStream().use{out->val buf=ByteArray(65536);var total=0L;while(true){val n=src.read(buf);if(n<0)break;total+=n;if(total>100L*1024*1024)throw IllegalArgumentException("Limite : 100 Mio");out.write(buf,0,n)}}}
                val copied=py.callAttr("library_import",pl.kind,pl.key,name,f.path,pl.env).toString();runOnUiThread{if(!isFinishing&&!isDestroyed){toast("Importé dans Linux : $copied");if(screen=="files")showFiles()else if(screen=="chat"&&currentSession==pl.key)showSessionFiles(pl.key)}}
            }catch(e:Exception){runOnUiThread{if(!isDestroyed)toast(e.message?:"Import impossible")}}finally{tmp?.delete()}}.start();return}
        if(request==302 && result==RESULT_OK && uri!=null) {
            val id=pickerSession ?: return
            pickerSession=null
            // Copy off the UI thread: a 50 MiB document must not freeze Android.
            Thread {
                var target:File?=null
                try {
                    var name="Pièce jointe"; contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { if(it.moveToFirst()) name=it.getString(0) ?: name }
                    var mime=contentResolver.getType(uri) ?: ""
                    if(name.endsWith(".pdf",true)) mime="application/pdf"
                    if(mime=="application/octet-stream" && name.endsWith(".txt",true)) mime="text/plain"
                    if(mime.isBlank()) mime="application/octet-stream"
                    val limit=(if(mime=="application/pdf") 50L else 20L)*1024*1024
                    val dir=File(filesDir,"attachments").apply { mkdirs() }; target=File(dir,UUID.randomUUID().toString())
                    contentResolver.openInputStream(uri)?.use { input -> target!!.outputStream().use { output ->
                        val buffer=ByteArray(65536); var total=0L
                        while(true) { val n=input.read(buffer); if(n<0) break; total+=n; if(total>limit) throw IllegalArgumentException("Fichier trop volumineux (maximum ${limit/1024/1024} Mo)."); output.write(buffer,0,n) }
                        if(total==0L) throw IllegalArgumentException("Fichier vide.")
                    } } ?: throw IllegalArgumentException("Fichier illisible")
                    val prepared=target!!; val item=JSONObject().put("name",name).put("mime",mime).put("path",prepared.absolutePath).put("size",prepared.length())
                    runOnUiThread {
                        val existing=attachments[id] ?: mutableListOf()
                        val total=existing.sumOf { it.optLong("size",File(it.optString("path")).length()) }+prepared.length()
                        if(isFinishing || isDestroyed || existing.size>=4 || total>64L*1024*1024) {
                            prepared.delete(); if(!isFinishing && !isDestroyed) toast("Maximum 4 fichiers et 64 Mo au total.")
                        } else {
                            attachments.getOrPut(id){mutableListOf()}.add(item)
                            if(screen=="chat" && currentSession==id) showChat(id)
                        }
                    }
                } catch(e:Exception) {
                    target?.delete(); runOnUiThread { if(!isFinishing && !isDestroyed) toast(e.message ?: "Impossible d’ajouter le fichier") }
                }
            }.start()
        }
        pickerSession=null
    }
    private fun showSettings() {
        screen="settings"; currentSession=null; frame(); root.addView(topBar("Paramètres","Connexion et environnement")); root.addView(separator())
        val (_,body)=scrollArea(20); body.addView(gap(12)); body.addView(displayTitle("Paramètres",31f)); body.addView(gap(8)); body.addView(label("Configurez votre assistant et votre espace de travail.",14f,muted)); body.addView(gap(22))
        body.addView(label("ENVIRONNEMENT D’EXÉCUTION",11f,muted,true)); body.addView(gap(8))
        body.addView(settingCard("Environnements Linux", "Un même espace pour les commandes, les fichiers et le terminal.") { showExecutionEnvironments() }); body.addView(gap(10))
        val accessibility=AndroidComputerBridge.accessibilityEnabled()
        body.addView(settingCard("Contrôle des applications Android", if(accessibility) "Accessibilité activée · outils d’interface disponibles en Work et Code." else "Facultatif · autorisez NEMESIS dans Accessibilité pour les gestes et la lecture de l’interface.") { AndroidComputerBridge.openAccessibilitySettings() }); body.addView(gap(22))
        body.addView(label("INTELLIGENCE ARTIFICIELLE",11f,muted,true)); body.addView(gap(8))
        body.addView(settingCard("Moteur d’inférence","Actif : ${InferenceStore.title(this)} · Choisir ou configurer un moteur.") { startActivityForResult(Intent(this,InferenceActivity::class.java), 619) }); body.addView(gap(10))
        body.addView(settingCard("Redémarrer le moteur DOM","Si le moteur ne répond plus après une longue session. Cookies et discussions conservés, aucun message renvoyé.") { restartDomEngine() }); body.addView(gap(10))
        body.addView(settingCard("Connecteurs","Google Workspace pour Work; GitHub via gh/git dans le shell Linux. Aucun jeton GitHub stocké dans l’APK.") { showConnectors() }); body.addView(gap(10))
        body.addView(settingCard("GitHub dans l’environnement Linux", "Pour Code, utilisez gh/git dans Alpine, Debian ou le shell SSH. Authentifiez-vous depuis ce terminal; NEMESIS ne conserve aucun PAT GitHub.") { showExecutionEnvironments() }); body.addView(gap(10))
        body.addView(gap(24)); body.addView(label("ESPACE DE TRAVAIL",11f,muted,true)); body.addView(gap(8))
        body.addView(settingCard("Fichiers Linux","Consulter vos livrables ou exporter une copie dans Téléchargements.") { showFiles() }); body.addView(gap(18))
        body.addView(gap(14)); body.addView(label("PERSONNALISATION",11f,muted,true)); body.addView(gap(8))
        body.addView(settingCard("Instructions personnalisées","Adapter le style et les préférences de NEMESIS.") { editPersonalization() }); body.addView(gap(10))
        body.addView(settingCard("Mémoire", "Choisir les informations à retenir entre les discussions.") { showMemory() }); body.addView(gap(20))
        body.addView(label("FONCTIONS À ADAPTER",11f,muted,true)); body.addView(gap(8))
        body.addView(settingCard("Skills", "Consulter les skills et leurs instructions.") { showSkills() }); body.addView(gap(8))
        body.addView(settingCard("Serveurs MCP", "Ajouter et tester des serveurs HTTP ou SSH.") { showMcpServers() })
        body.addView(gap(20)); body.addView(label("NEMESIS Android · version ${packageManager.getPackageInfo(packageName,0).versionName}",12f,muted))
    }
    private fun executionState() = JSONObject(py.callAttr("environment_status").toString())
    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "—"
        val mb = bytes / 1_000_000.0
        return if (mb < 1000) String.format(java.util.Locale.getDefault(), "%.0f Mo", mb)
        else String.format(java.util.Locale.getDefault(), "%.1f Go", mb / 1000.0)
    }
    private fun showExecutionEnvironments() {
        val state = try { executionState() } catch (e: Exception) { toast("État indisponible : ${e.message}"); return }
        val items = state.optJSONArray("items") ?: JSONArray()
        val active = state.optString("active", "")
        sheet("Environnements", if(File(filesDir,".shell-vm-private").isFile && active=="alpine") "Démo : Agent et Code utilisent Bash dans leur VM Alpine (root de l’invité). Les fichiers du workspace sont synchronisés. La console manuelle utilise aussi la VM ; hors discussion elle a son propre volume Terminal." else "Les commandes utilisent le Linux ou le compte SSH sélectionné. Les distributions s’installent uniquement sur demande.") { body, dialog ->
            body.addView(gap(8))
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val id = item.optString("id")
                val supported = item.optBoolean("supported", true)
                val installed = item.optBoolean("installed")
                val selected = active == id
                val card = column().apply {
                    setPadding(dp(15),dp(13),dp(15),dp(13))
                    background = shape(if (selected) pale else white,18,if (selected) primary else line)
                }
                val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                head.addView(label(item.optString("label"),17f,strong,true), LinearLayout.LayoutParams(0,-2,1f))
                if (selected) head.addView(label("ACTIF",10f,primary,true).apply { setPadding(dp(9),dp(5),dp(9),dp(5)); background=shape(white,12,primary) })
                card.addView(head); card.addView(gap(4))
                val caption = when (id) {
                    "alpine" -> "Léger et rapide · Alpine Linux ${item.optString("version")}"
                    "debian" -> "Stable et robuste · Debian ${item.optString("version")}"
                    else -> if (installed) "${item.optString("user")}@${item.optString("host")} · shell Linux distant" else "Connectez un serveur Linux distant via SSH."
                }
                card.addView(label(caption,12.5f,muted))
                if (id != "ssh") {
                    val estimate = "Téléchargement ≈ ${formatBytes(item.optLong("download_bytes"))}  ·  installé ≈ ${formatBytes(item.optLong("installed_bytes"))}"
                    card.addView(gap(5)); card.addView(label(estimate,11.5f,muted))
                    val ready=item.optBoolean("toolchain_ready")
                    card.addView(label(if(ready) "Git · Python/pip · Node.js/npm · SSH · outils Unix prêts" else "Inclut Git, Python/pip, Node.js/npm, SSH et outils Unix",11.5f,if(ready) primary else muted))
                }
                if (!supported) {
                    card.addView(gap(8)); card.addView(label(item.optString("error","Non disponible sur cet appareil"),12f,danger))
                } else {
                    card.addView(gap(10))
                    val row = LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
                    if (id == "ssh" && !installed) {
                        row.addView(action("Configurer SSH",pale,primary) { dialog.dismiss(); sshSettings() }, LinearLayout.LayoutParams(-2,dp(44)))
                    } else {
                        val toggleText = if (selected) "Désactiver" else if (installed) "Activer" else "Activer après installation"
                        row.addView(action(toggleText,if(selected) Color.TRANSPARENT else primary,if(selected) danger else white) {
                            if (!installed) { toast("Installez ou configurez cet environnement d’abord."); return@action }
                            val result=JSONObject(py.callAttr("environment_set",if(selected) "" else id).toString())
                            if(result.optBoolean("success")) { dialog.dismiss(); if(screen=="files")showFiles(); showExecutionEnvironments() } else toast(result.optString("error","Sélection impossible"))
                        }, LinearLayout.LayoutParams(0,dp(44),1f))
                        if (installed) {
                            row.addView(View(this),LinearLayout.LayoutParams(dp(8),1))
                            row.addView(action("Terminal",pale,primary) { dialog.dismiss(); showExecutionTerminal(id) },LinearLayout.LayoutParams(0,dp(44),1f))
                        } else {
                            row.addView(View(this),LinearLayout.LayoutParams(dp(8),1))
                            lateinit var installButton:TextView
                            installButton = action("Installer",primary,white) { installExecutionEnvironment(id,dialog,installButton) }
                            row.addView(installButton,LinearLayout.LayoutParams(0,dp(44),1f))
                        }
                    }
                    card.addView(row)
                    if (id != "ssh") {
                        card.addView(gap(5))
                        card.addView(action("Journal d'installation",Color.TRANSPARENT,muted) { showProotInstallLog(id) },LinearLayout.LayoutParams(-1,dp(40)))
                    }
                    if (installed && id == "ssh") {
                        card.addView(gap(6))
                        card.addView(action("Configurer SSH / SFTP",pale,primary) { dialog.dismiss(); sshSettings() },LinearLayout.LayoutParams(-1,dp(44)))
                    }
                    if (installed && id != "ssh" && !item.optBoolean("toolchain_ready")) {
                        card.addView(gap(5))
                        lateinit var toolButton:TextView
                        toolButton=action("Installer Git, Python, Node.js…",pale,primary) { installExecutionEnvironment(id,dialog,toolButton) }
                        card.addView(toolButton,LinearLayout.LayoutParams(-1,dp(44)))
                    }
                    if (installed && id != "ssh") {
                        card.addView(gap(5))
                        card.addView(action("Supprimer la distribution",Color.TRANSPARENT,danger) {
                            sheet("Supprimer ${item.optString("label")} ?", "Seuls les fichiers privés de cette distribution seront supprimés. Les autres environnements et vos fichiers restent intacts.") { confirm, ask ->
                                confirm.addView(action("Supprimer",Color.TRANSPARENT,danger) {
                                    Thread {
                                        val result=try { JSONObject(py.callAttr("environment_remove",id).toString()) } catch(e:Exception) { JSONObject().put("success",false).put("error",e.message) }
                                        runOnUiThread { if(!isFinishing && !isDestroyed) { ask.dismiss(); dialog.dismiss(); if(result.optBoolean("success")) showExecutionEnvironments() else toast(result.optString("error","Suppression impossible")) } }
                                    }.start()
                                }); confirm.addView(gap(6)); confirm.addView(action("Annuler",Color.TRANSPARENT,muted) { ask.dismiss() })
                            }
                        })
                    }
                }
                body.addView(card); body.addView(gap(10))
            }
            body.addView(label("Les tailles sont indicatives; l’espace utilisé exact s’affiche après installation. Les rootfs ne sont pas intégrés à l’APK.",11f,muted))
        }
    }
    private fun installExecutionEnvironment(id:String,parent:Dialog,button:TextView) {
        button.isEnabled=false;button.text="Installation…"
        val progress=android.app.ProgressDialog(this).apply{
            setTitle(if(id=="debian")"Installation de Debian" else "Installation d’Alpine")
            setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);max=1000;progress=0;setIndeterminate(true);setCancelable(false)
            setMessage("Préparation de l’environnement…");show()
        }
        val handler=android.os.Handler(android.os.Looper.getMainLooper());var finished=false
        val poll=object:Runnable{override fun run(){
            if(finished||isFinishing||isDestroyed)return
            val state=try{JSONObject(py.callAttr("environment_install_progress",id).toString())}catch(_:Exception){JSONObject()}
            val phase=state.optString("phase","starting");val percent=state.optInt("percent",0).coerceIn(0,100)
            val phaseText=when(phase){"download"->"Téléchargement du rootfs";"verify"->"Vérification de l’archive";"extract"->"Extraction du système";"packages"->"Installation des outils et configuration de nemesis";"finalize"->"Vérifications finales";else->"Préparation de l’environnement"}
            val detail=state.optString("detail","")
            progress.setMessage(if(detail.isBlank())phaseText else "$phaseText\n$detail")
            progress.isIndeterminate=phase=="packages"||phase=="starting"
            progress.progress=percent*10
            handler.postDelayed(this,600)
        }}
        handler.post(poll)
        Thread{
            val result=try{JSONObject(py.callAttr("environment_install",id).toString())}catch(e:Exception){JSONObject().put("success",false).put("error",e.stackTraceToString())}
            runOnUiThread{
                finished=true;handler.removeCallbacks(poll);if(progress.isShowing)progress.dismiss()
                if(isFinishing||isDestroyed)return@runOnUiThread
                if(result.optBoolean("success")&&result.optBoolean("installed")){
                    parent.dismiss();toast("${result.optString("label",id)} installé · ${formatBytes(result.optLong("actual_installed_bytes"))}");showExecutionEnvironments()
                }else{
                    button.isEnabled=true;button.text="Réessayer"
                    val diagnostic=result.optString("error","Échec sans détail transmis par l’environnement Python.")
                    android.app.AlertDialog.Builder(this).setTitle("Installation échouée — $id")
                        .setMessage(diagnostic).setPositiveButton("Fermer",null)
                        .setNeutralButton("Copier le diagnostic"){_,_->
                            val clipboard=getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Diagnostic installation $id",diagnostic));toast("Diagnostic copié")
                        }.show()
                }
            }
        }.start()
    }
    /**
     * Journal d'installation PRoot : sortie complète de l'étape qui a échoué,
     * diagnostics du moteur (PRoot) et test des primitives. Lecture seule.
     */
    private fun showProotInstallLog(id:String) {
        Thread {
            val payload=try { JSONObject(py.callAttr("environment_install_log",id).toString()) } catch(e:Exception){ JSONObject().put("log",e.message) }
            runOnUiThread {
                if(isFinishing||isDestroyed) return@runOnUiThread
                val text=payload.optString("log","")
                sheet("Journal d'installation · $id",payload.optString("path","")) { body, dialog ->
                    body.addView(label(if(text.isBlank())"Aucun journal d'installation pour cette distribution." else text,10f,muted).apply{
                        setTextIsSelectable(true)
                        setPadding(dp(4),dp(4),dp(4),dp(4))
                    })
                }
            }
        }.start()
    }

    /** Separate origin per thread. No bridge, cookies forwarded, redirects to third parties, or network fallback. */
    fun showGuestPreview(sid:String){
        if((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)==0 || currentSession!=sid || !File(filesDir,".shell-vm-private").isFile)return
        val host="p-$sid.nemesis.invalid";val origin="https://$host/"
        sheet("Aperçu Web · Code","Serveur du projet dans la VM Alpine · aucun port public"){body,dialog->
            val web=WebView(this);web.contentDescription="Aperçu du serveur du projet";web.settings.apply{javaScriptEnabled=true;allowFileAccess=false;allowContentAccess=false;domStorageEnabled=false;blockNetworkLoads=true;setSupportMultipleWindows(false);javaScriptCanOpenWindowsAutomatically=false;cacheMode=android.webkit.WebSettings.LOAD_NO_CACHE}
            web.webViewClient=object:WebViewClient(){
                fun local(u:android.net.Uri)=u.scheme=="https" && u.host==host && u.port==-1 && u.userInfo==null
                fun denied()=android.webkit.WebResourceResponse("text/plain","UTF-8",403,"Forbidden",mapOf("Cache-Control" to "no-store"),java.io.ByteArrayInputStream(ByteArray(0)))
                override fun shouldOverrideUrlLoading(v:WebView?,req:android.webkit.WebResourceRequest)=!local(req.url)
                override fun shouldInterceptRequest(v:WebView?,req:android.webkit.WebResourceRequest):android.webkit.WebResourceResponse{
                    if(req.method!="GET" || !local(req.url))return denied()
                    return try{val path=req.url.encodedPath.orEmpty().ifBlank{"/"}+req.url.encodedQuery?.let{"?$it"}.orEmpty();val r=JSONObject(py.callAttr("guest_preview_fetch",sid,path).toString());val status=r.optInt("status")
                        if(!r.optBoolean("success") || (status !in 200..299 && status !in 400..599))denied() else {
                            val mime=r.optString("mime").takeIf{it.matches(Regex("[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+"))}?:"application/octet-stream";val bytes=android.util.Base64.decode(r.getString("data"),android.util.Base64.DEFAULT)
                            android.webkit.WebResourceResponse(mime,if(mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json"))"UTF-8" else null,status,"Guest",mapOf("Cache-Control" to "no-store","X-Content-Type-Options" to "nosniff","Content-Security-Policy" to "default-src 'self' data:; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; connect-src 'self'; frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'"),java.io.ByteArrayInputStream(bytes))}
                    }catch(_:Exception){denied()}
                }
            }
            body.addView(web,LinearLayout.LayoutParams(-1,dp(510)));web.loadUrl(origin);dialog.setOnDismissListener{web.stopLoading();web.destroy()}
        }
    }

    fun showWebPreview(url:String) {
        if (!url.matches(Regex("http://127\\.0\\.0\\.1:[0-9]{1,5}"))) { toast("URL d’aperçu locale refusée."); return }
        sheet("Aperçu Web · Code", "Serveur local dans l’environnement Linux actif · $url") { body, dialog ->
            val bar=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
            val state=label("Chargement de l’aperçu…",12f,muted)
            bar.addView(state,LinearLayout.LayoutParams(0,-2,1f))
            body.addView(bar); body.addView(gap(7))
            val web=WebView(this).apply {
                setBackgroundColor(Color.WHITE); settings.javaScriptEnabled=true; settings.domStorageEnabled=true
                settings.allowFileAccess=false; settings.allowContentAccess=false; settings.javaScriptCanOpenWindowsAutomatically=false
                settings.setSupportZoom(true)
                webViewClient=object:WebViewClient(){
                    override fun onPageFinished(view:WebView?,loaded:String?){state.text=loaded ?: "Aperçu prêt"}
                    override fun onReceivedError(view:WebView?,request:android.webkit.WebResourceRequest?,error:android.webkit.WebResourceError?){if(request?.isForMainFrame==true)state.text="Erreur : "+(error?.description ?: "chargement impossible")}
                }
                webChromeClient=WebChromeClient()
            }
            body.addView(web,LinearLayout.LayoutParams(-1,dp(530)))
            web.loadUrl(url)
            dialog.setOnDismissListener { web.stopLoading(); web.destroy() }
        }
    }

    private fun showGuestConsole(env:String,scope:String?){
        sheet("Console Bash · Alpine",if(scope==null) "Volume Terminal de la VM. Chaque exécution démarre dans /workspace. Scripts multilignes, sans PTY interactif." else "Même volume et même VM que cette discussion. Chaque exécution démarre dans /workspace. Scripts multilignes, sans PTY interactif."){body,dialog->
            val input=formField("Commande ou script Bash",multiline=true).apply{typeface=Typeface.MONOSPACE;contentDescription="Commande Bash de la VM"};body.addView(input);body.addView(gap(6))
            val result=label("",13f,strong).apply{typeface=Typeface.MONOSPACE;setTextIsSelectable(true)};lateinit var run:View
            run=action("Exécuter",primary,white){val cmd=input.text.toString();if(cmd.isNotBlank() && run.isEnabled){run.isEnabled=false;result.text="Exécution dans la VM…";Thread{
                val text=try{val r=JSONObject(py.callAttr("demo_console_run",env,scope.orEmpty(),cmd).toString());listOfNotNull(r.optString("output").take(16000).trimEnd().takeIf{it.isNotEmpty()},r.optString("error").takeIf{it.isNotBlank()},if(r.has("exit_code")) "Code de sortie : ${r.optInt("exit_code")}" else null).joinToString("\n")}catch(_:Exception){"Résultat non confirmé. Commande non rejouée."}
                runOnUiThread{if(dialog.isShowing && !isDestroyed){result.text=text;run.isEnabled=true}}
            }.start()}};body.addView(run);body.addView(gap(9));body.addView(result)
        }
    }

    private fun showExecutionTerminal(id:String,scope:String?=currentSession) {
        if((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0 && File(filesDir,".harbor-public-preview").isFile){if(id=="alpine" && File(filesDir,".shell-vm-private").isFile)showGuestConsole(id,scope) else toast("Aucune VM configurée pour ce choix sur la démo.");return}
        val terminalScope=scope.orEmpty()
        val title = when(id) { "debian" -> "Terminal · Debian"; "ssh" -> "Terminal · SSH"; else -> "Terminal · Alpine" }
        sheet(title,"Session shell persistante avec PTY : commandes interactives, ANSI, historique et signaux clavier.") { body, dialog ->
            val status=label("Chargement du terminal…",11f,muted)
            body.addView(status); body.addView(gap(6))
            val web=android.webkit.WebView(this).apply {
                setBackgroundColor(Color.rgb(11,17,24)); isFocusable=true; isFocusableInTouchMode=true
                settings.javaScriptEnabled=true
                settings.domStorageEnabled=false
                settings.allowFileAccess=true
                settings.allowContentAccess=false
                settings.javaScriptCanOpenWindowsAutomatically=false
                settings.setSupportZoom(false)
            }
            val sessionId=java.util.concurrent.atomic.AtomicReference<String?>(null)
            val startRequested=java.util.concurrent.atomic.AtomicBoolean(false)
            val closed=java.util.concurrent.atomic.AtomicBoolean(false)
            val reportedClosed=java.util.concurrent.atomic.AtomicBoolean(false)
            val executor=java.util.concurrent.ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy=true }
            fun showStatus(message:String) {
                runOnUiThread {
                    if(!isFinishing && !isDestroyed && dialog.isShowing) {
                        status.text=message
                        web.evaluateJavascript("window.nemesisStatus(${JSONObject.quote(message)})",null)
                    }
                }
            }
            web.webChromeClient=object : android.webkit.WebChromeClient() {
                override fun onConsoleMessage(message:android.webkit.ConsoleMessage):Boolean {
                    if(message.messageLevel()==android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                        android.util.Log.e("NemesisTerminal", "WebView JS ${message.message()} (${message.sourceId()}:${message.lineNumber()})")
                        if(!startRequested.get() && !closed.get()) showStatus("Erreur du terminal web : ${message.message().take(140)}")
                    }
                    return true
                }
            }
            web.webViewClient=object : android.webkit.WebViewClient() {
                override fun onPageFinished(view:android.webkit.WebView?, url:String?) {
                    android.util.Log.i("NemesisTerminal", "Page chargée ${url ?: ""}")
                }
                override fun onReceivedError(view:android.webkit.WebView?, request:android.webkit.WebResourceRequest?, error:android.webkit.WebResourceError?) {
                    if(request?.isForMainFrame==true && !closed.get()) {
                        android.util.Log.e("NemesisTerminal", "Chargement échoué ${error?.description ?: "erreur WebView"}")
                        showStatus("Chargement du terminal impossible : ${error?.description ?: "erreur WebView"}")
                    }
                }
            }
            web.postDelayed({
                if(!closed.get() && !startRequested.get() && status.text.toString()=="Chargement du terminal…")
                    showStatus("Le terminal web ne répond pas. Fermez puis rouvrez le terminal.")
            },10_000)
            web.addJavascriptInterface(object {
                @android.webkit.JavascriptInterface fun ready(columns:Int, rows:Int) {
                    if(closed.get() || !startRequested.compareAndSet(false,true)) return
                    android.util.Log.i("NemesisTerminal", "xterm prêt ${columns}x${rows}; ouverture du PTY")
                    showStatus("Préparation du shell…")
                    web.postDelayed({ if(!closed.get() && sessionId.get()==null) showStatus("Le shell met plus de temps à démarrer…") },8_000)
                    executor.execute {
                        try {
                            val result=JSONObject(py.callAttr("environment_terminal_start",id,columns,rows,terminalScope).toString())
                            if(!result.optBoolean("success")) throw IllegalStateException(result.optString("error","Terminal indisponible"))
                            val sid=result.optString("session_id")
                            if(sid.isBlank()) throw IllegalStateException("Identifiant de session terminal manquant")
                            sessionId.set(sid)
                            if(closed.get()) {
                                py.callAttr("environment_terminal_close",sid,id); sessionId.set(null); return@execute
                            }
                            val environment=if(id=="ssh") "SSH distant" else "${result.optString("distro",id).replaceFirstChar { it.uppercase() }} ${result.optString("version")}".trim()
                            android.util.Log.i("NemesisTerminal", "PTY démarré · $environment")
                            showStatus("Connecté · $environment · PTY actif")
                            executor.scheduleWithFixedDelay({
                                if(closed.get()) return@scheduleWithFixedDelay
                                val active=sessionId.get() ?: return@scheduleWithFixedDelay
                                try {
                                    val update=JSONObject(py.callAttr("environment_terminal_read",active,id).toString())
                                    val output=update.optString("output_b64","")
                                    if(output.isNotEmpty()) web.post { if(!closed.get()) web.evaluateJavascript("window.nemesisWriteB64(${JSONObject.quote(output)})",null) }
                                    if(update.optBoolean("closed") && reportedClosed.compareAndSet(false,true)) showStatus("Session shell fermée")
                                    else if(!update.optBoolean("success") && !reportedClosed.get()) showStatus(update.optString("error","Lecture du terminal interrompue"))
                                } catch(e:Exception) { if(reportedClosed.compareAndSet(false,true)) showStatus("Session shell interrompue") }
                            },0,40,java.util.concurrent.TimeUnit.MILLISECONDS)
                            web.postDelayed({
                                if(!closed.get()) {
                                    web.requestFocus()
                                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(web,InputMethodManager.SHOW_IMPLICIT)
                                }
                            },350)
                        } catch(e:Exception) {
                            startRequested.set(false)
                            showStatus("Échec : ${e.message ?: "terminal indisponible"}")
                        }
                    }
                }
                @android.webkit.JavascriptInterface fun sendInput(encoded:String) {
                    if(closed.get() || encoded.isEmpty()) return
                    try { executor.execute {
                        val sid=sessionId.get() ?: return@execute
                        val result=JSONObject(py.callAttr("environment_terminal_write",sid,encoded,id).toString())
                        if(!result.optBoolean("success")) showStatus(result.optString("error","Entrée terminal impossible"))
                    } } catch(_:Exception) {}
                }
                @android.webkit.JavascriptInterface fun resize(columns:Int,rows:Int) {
                    if(closed.get()) return
                    try { executor.execute {
                        val sid=sessionId.get() ?: return@execute
                        py.callAttr("environment_terminal_resize",sid,columns,rows,id)
                    } } catch(_:Exception) {}
                }
            },"Nemesis")
            body.addView(web,LinearLayout.LayoutParams(-1,dp(470)))
            dialog.setOnDismissListener {
                closed.set(true)
                try {
                    executor.execute {
                        val sid=sessionId.getAndSet(null)
                        if(sid!=null) try { py.callAttr("environment_terminal_close",sid,id) } catch(_:Exception) {}
                        executor.shutdown()
                    }
                } catch(_:Exception) { executor.shutdownNow() }
            }
            web.loadUrl("file:///android_asset/terminal/index.html")
        }
    }

    private fun restartDomEngine() {
        val detail = com.nemap.android.core.DomHealth.summary()
        sheet("Redémarrer le moteur DOM ?", "Le navigateur intégré sera reconstruit. Les données, cookies et discussions sont conservés ; aucun message ne sera renvoyé automatiquement. État : $detail") { body, dialog ->
            body.addView(action("Redémarrer", primary, white) {
                com.nemap.android.EmbeddedRuntime.restartDom()
                dialog.dismiss(); toast("Moteur DOM redémarré")
            }); body.addView(gap(8))
            body.addView(action("Annuler", Color.TRANSPARENT, muted) { dialog.dismiss() })
        }
    }
    private fun settingCard(title:String, description:String,click:()->Unit):View=column().apply {
        setPadding(dp(16),dp(16),dp(16),dp(16)); background=shape(white,16,line); isClickable=true; isFocusable=true
        addView(label(title,15f,strong,true)); addView(gap(5)); addView(label(description,13f,muted)); setOnClickListener { click() }
    }
    private fun editPersonalization() {
        val prefs=JSONObject(py.callAttr("get_preferences").toString())
        sheet("Instructions personnalisées", "Ces préférences seront transmises dans les nouvelles discussions. Ne renseignez pas de mots de passe.") { body, dialog ->
            val input=formField("Ex. Réponds en français et sois concis.",prefs.optString("custom_instructions"),multiline=true)
            body.addView(input); body.addView(gap(14))
            body.addView(action("Enregistrer",primary,white) {
                val result=JSONObject(py.callAttr("save_preferences",input.text.toString(),prefs.optBoolean("memory_enabled")).toString())
                if(result.optBoolean("ok")) { dialog.dismiss(); toast("Préférences enregistrées") } else toast(result.optString("error"))
            })
        }
    }
    private fun showMemory() {
        screen="memory"; currentSession=null; frame(); root.addView(topBar("Mémoire", "Préférences personnelles")); root.addView(separator())
        val (_,body)=scrollArea(20); body.addView(gap(12)); body.addView(label("Mémoire",25f,strong,true)); body.addView(gap(8))
        body.addView(label("NEMESIS peut retenir automatiquement vos préférences et informations utiles. Les souvenirs activés sont envoyés au moteur au début de chaque nouvelle discussion. Vous pouvez les modifier, les supprimer ou désactiver la mémoire ici.",14f,muted)); body.addView(gap(20))
        val prefs=JSONObject(py.callAttr("get_preferences").toString())
        val row=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(dp(14),dp(10),dp(14),dp(10)); background=shape(white,14,line) }
        row.addView(label("Utiliser la mémoire",15f,strong,true),LinearLayout.LayoutParams(0,-2,1f))
        row.addView(Switch(this).apply { isChecked=prefs.optBoolean("memory_enabled"); contentDescription="Utiliser la mémoire"; setOnCheckedChangeListener { _, checked -> py.callAttr("save_preferences",prefs.optString("custom_instructions"),checked) } })
        body.addView(row); body.addView(gap(14))
        body.addView(action("＋  Ajouter un souvenir",pale,primary) { addMemorySheet() }); body.addView(gap(20))
        val memories=JSONArray(py.callAttr("list_memory").toString())
        if(memories.length()==0) body.addView(label("Aucun souvenir enregistré.",14f,muted))
        for(i in 0 until memories.length()) {
            val item=memories.getJSONObject(i); val id=item.getString("id")
            body.addView(settingCard(item.optString("content"),"Toucher pour modifier ou supprimer") {
                sheet("Modifier le souvenir", "Les souvenirs restent sous votre contrôle.") { content, dialog ->
                    val input=formField("Souvenir",item.optString("content"),multiline=true); content.addView(input); content.addView(gap(12))
                    content.addView(action("Enregistrer",primary,white) {
                        val result=JSONObject(py.callAttr("update_memory",id,input.text.toString()).toString())
                        if(result.optBoolean("ok")) { dialog.dismiss(); showMemory() } else toast(result.optString("error"))
                    }); content.addView(gap(8))
                    content.addView(action("Supprimer",Color.TRANSPARENT,danger) {
                        dialog.dismiss(); sheet("Supprimer ce souvenir ?",item.optString("content")) { confirmation, confirm ->
                            confirmation.addView(action("Supprimer",danger,white) { py.callAttr("delete_memory",id); confirm.dismiss(); showMemory() })
                        }
                    })
                }
            }); body.addView(gap(8))
        }
    }
    private fun addMemorySheet() {
        sheet("Ajouter un souvenir", "Une préférence utile, sans mot de passe ni donnée sensible.") { body, dialog ->
            val input=formField("Ex. Je préfère les réponses concises.",multiline=true); body.addView(input); body.addView(gap(14))
            body.addView(action("Ajouter",primary,white) {
                val result=JSONObject(py.callAttr("add_memory",input.text.toString()).toString())
                if(result.optBoolean("ok")) { dialog.dismiss(); showMemory() } else toast(result.optString("error"))
            })
        }
    }
    private fun sshSettings() {
        val old=SshBridge.details()
        sheet("Environnement SSH", "Hôte DNS/IP, hôte:port, utilisateur@hôte ou URL ssh://utilisateur@hôte:port. Une machine hors réseau local fonctionne si son SSH est joignable (DNS public/VPN/port ouvert). L’empreinte est mémorisée à la première connexion. GitHub Codespaces nécessite son tunnel GitHub + clé/agent SSH : ce connecteur direct par mot de passe ne peut pas joindre un Codespace à lui seul.") { body, dialog ->
            val host=formField("Hôte ou URL SSH",old.optString("host","")); body.addView(host); body.addView(gap(8))
            val port=formField("Port",old.optInt("port",22).toString()); body.addView(port); body.addView(gap(8))
            val user=formField("Utilisateur",old.optString("user","")); body.addView(user); body.addView(gap(8))
            val password=formField("Mot de passe SSH",secret=true); body.addView(password); body.addView(gap(14))
            body.addView(action("Enregistrer",primary,white) {
                try { SshBridge.save(host.text.toString(),port.text.toString().toInt(),user.text.toString(),"",password.text.toString()); dialog.dismiss(); toast("SSH enregistré"); showSettings() } catch(e:Exception) { toast(e.message?:"Configuration invalide") }
            }); body.addView(gap(8))
            if(old.optBoolean("configured")) {
                body.addView(action("Tester la connexion",pale,primary) {
                    toast("Test SSH en cours…")
                    Thread {
                        val result=try { JSONObject(SshBridge.testConnection()) } catch(e:Exception) { JSONObject().put("success",false).put("error",e.message ?: "Erreur") }
                        runOnUiThread {
                            if(!isFinishing && !isDestroyed) {
                                if(result.optBoolean("success")) toast("SSH joignable : ${result.optString("user")}@${result.optString("host")}:${result.optInt("port")} · ${result.optString("fingerprint")}")
                                else toast(result.optString("error","Connexion impossible"))
                            }
                        }
                    }.start()
                }); body.addView(gap(8))
            }
            body.addView(action("Effacer la configuration",Color.TRANSPARENT,danger) { SshBridge.clear(); dialog.dismiss(); showSettings() })
        }
    }
    private fun toast(message:String) { Toast.makeText(this,message.take(300),Toast.LENGTH_LONG).show() }
}
