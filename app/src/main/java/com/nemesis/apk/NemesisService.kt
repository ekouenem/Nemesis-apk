package com.nemesis.apk

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder

/** Only protects an actual interactive turn. Never started at boot, opening, or idle. */
class NemesisService : Service() {
    companion object {
        private var instance:NemesisService?=null // main looper only
        internal fun beginTask(c:Context):Boolean = try {
            c.startService(Intent(c,NemesisService::class.java)) != null
        } catch(e:IllegalStateException) { false }
        internal fun refresh() { instance?.update() }
    }
    private var promoted=false
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?, flags:Int, startId:Int):Int {
        instance=this; update(); return START_NOT_STICKY
    }
    private fun update() {
        val id=JobRunner.busySession
        if(id==null || AppTaskNotifications.foreground) {
            if(promoted) { stopForeground(STOP_FOREGROUND_REMOVE); promoted=false }
            if(id==null) stopSelf()
        } else if(!promoted) {
            val manager=getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel("nemesis_work","Tâche en arrière-plan",NotificationManager.IMPORTANCE_LOW))
            val open=Intent(this,MainActivity::class.java).putExtra(AutomationExecutionService.EXTRA_SESSION,id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pi=PendingIntent.getActivity(this,4103,open,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n=Notification.Builder(this,"nemesis_work").setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Tâche NEMESIS en cours").setContentText("Touchez pour retrouver la discussion.")
                .setOnlyAlertOnce(true).setOngoing(true).setContentIntent(pi).build()
            startForeground(4103,n); promoted=true
        }
    }
    override fun onDestroy() { if(instance===this) instance=null; super.onDestroy() }
}
