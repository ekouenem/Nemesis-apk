package com.nemesis.apk

import android.content.Context
import android.os.PowerManager
import com.chaquo.python.Python
import org.json.JSONObject
import java.util.concurrent.Executors

/** Not owned by an Activity: navigation, backgrounding and recreation don't cancel the job. */
object JobRunner {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val idleCallbacks = mutableListOf<() -> Unit>()
    @Synchronized fun whenIdle(callback: () -> Unit) {
        if (busySession == null) main.post { callback() } else idleCallbacks.add(callback)
    }
    @Volatile var busySession: String? = null
        private set
    @Volatile var preview: String? = null
        private set
    @Volatile var lastError: String? = null
        private set
    @Synchronized fun start(context: Context, id: String, text: String, attachments: String, previewText: String, notifyCompletion:Boolean=true, onUnsent:((String)->Unit)?=null, onComplete: ((Boolean,String?)->Unit)? = null): Boolean {
        if (busySession != null) return false
        val route=InferenceStore.route(context) // one engine for the entire turn
        busySession = id; preview = previewText; lastError = null
        // A scheduled turn already owns AutomationExecutionService. An interactive turn
        // starts a normal service while the Activity is visible; only background work promotes it.
        if (notifyCompletion && !NemesisService.beginTask(context.applicationContext)) {
            busySession=null; preview=null
            onUnsent?.invoke("Android n’a pas pu prendre en charge la tâche. Aucun message envoyé.")
            return false
        }
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NEMESIS:task")
        try { lock.acquire() } catch (_: Exception) { }
        worker.execute {
            var unsent=false
            try {
                unsent=true // no provider dispatch until initialization completes
                AgentRuntimeBootstrap.initialize(context.applicationContext, forNemApi = route.engine==InferenceStore.NEM)
                unsent=false
                val result = when(route.engine){
                    InferenceStore.NEM -> JSONObject(Python.getInstance().getModule("mobile_agent").callAttr("send",id,text,attachments).toString())
                    InferenceStore.TH -> {
                        val key=try { InferenceStore.readKey(context,route.rev) } catch(e:Exception){unsent=true;throw e}
                        JSONObject(Python.getInstance().getModule("tokenharbor_turn").callAttr("send",id,text,attachments,route.settings,key).toString())
                    }
                    else -> JSONObject().put("ok",false).put("not_submitted",true).put("error","Activez un moteur d’inférence dans les paramètres.")
                }
                unsent=result.optBoolean("not_submitted");if (!result.optBoolean("ok")) lastError = result.optString("error","Erreur")
            } catch (e: Exception) { lastError = if(route.engine==InferenceStore.TH) "Requête TokenHarbor impossible. Vérifiez la clé et les réglages." else e.message ?: "Erreur pendant la tâche" }
            finally {
                if(notifyCompletion) AppTaskNotifications.completed(context.applicationContext,id,lastError==null)
                if (lock.isHeld) lock.release()
                val error=lastError
                val callbacks = synchronized(this) {
                    preview = null; busySession = null
                    idleCallbacks.toList().also { idleCallbacks.clear() }
                }
                main.post { RuntimeUse.changed() }
                callbacks.forEach { callback -> main.post { callback() } }
                if(unsent && error!=null) onUnsent?.let { cb -> main.post { cb(error) } }
                onComplete?.let { callback -> main.post { callback(error==null,error) } }
            }
        }
        return true
    }
    fun takeError(): String? = lastError.also { lastError = null }
}
