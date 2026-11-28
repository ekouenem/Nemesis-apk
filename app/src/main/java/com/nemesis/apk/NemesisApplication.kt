package com.nemesis.apk

import android.app.*
import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import android.os.*
import com.nemap.android.EmbeddedRuntime
import com.nemap.android.web.WebViewHost

class NemesisApplication : Application(), Application.ActivityLifecycleCallbacks {
    private var visible=0
    override fun onCreate() {
        super.onCreate()
        // Remove the 15-minute persisted wake-up installed by older APKs. No replacement.
        getSystemService(JobScheduler::class.java).cancel(4102)
        AgentRuntimeBootstrap.trackNetwork(this)
        registerActivityLifecycleCallbacks(this)
        installChallengeHook()
    }
    override fun onActivityStarted(a:Activity) { visible++; AppTaskNotifications.foreground=true; RuntimeUse.changed() }
    override fun onActivityStopped(a:Activity) { visible--; AppTaskNotifications.foreground=visible>0; RuntimeUse.changed() }
    override fun onActivityCreated(a:Activity,s:Bundle?) {}
    override fun onActivityResumed(a:Activity) {}
    override fun onActivityPaused(a:Activity) {}
    override fun onActivityDestroyed(a:Activity) {}
    override fun onActivitySaveInstanceState(a:Activity,s:Bundle) {}
    private fun installChallengeHook() {
        com.nemap.android.core.AppState.onSecurityChallenge = {
            try {
                val nm = getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(NotificationChannel("nemesis_alerts", "Alertes DeepSeek", NotificationManager.IMPORTANCE_HIGH))
                val pi = PendingIntent.getActivity(
                    this, 2,
                    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val alert = Notification.Builder(this, "nemesis_alerts")
                    .setContentTitle("DeepSeek : vérification de sécurité")
                    .setContentText("Ouvre NEMESIS pour vérifier la session. Aucun renvoi ne partira pendant le refroidissement.")
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build()
                nm.notify(4102, alert)
            } catch (_: Throwable) {
            }
        }
    }
}

/** All decisions run on the main looper. Keep a turn alive across Home, rotation and activity switches. */
internal object RuntimeUse {
    private val main=Handler(Looper.getMainLooper())
    private val idle=Runnable {
        if (!AppTaskNotifications.foreground && JobRunner.busySession==null) release()
    }
    private fun release() {
        if (EmbeddedRuntime.enabled) EmbeddedRuntime.stop()
        WebViewHost.releaseIdle()
    }
    fun changed() {
        main.removeCallbacks(idle)
        NemesisService.refresh()
        if (!AppTaskNotifications.foreground && JobRunner.busySession==null) main.postDelayed(idle, 4000L)
    }
    fun selectionChanged(c:Context) { main.post {
        if (JobRunner.busySession==null && InferenceStore.engine(c)!=InferenceStore.NEM) release()
    } }
}
