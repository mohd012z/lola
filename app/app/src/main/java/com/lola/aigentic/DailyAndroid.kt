package com.lola.aigentic

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import java.io.File

/** One-shot inexact alarms; local notifications only, no provider or network. */
internal object DailyAndroid {
    fun store(c: Context) = LocalDaily(File(c.filesDir,"daily/tasks.properties"))
    private fun intent(c: Context,id: String) = PendingIntent.getBroadcast(c,0,
        Intent(c,DailyReminderReceiver::class.java).setData(Uri.parse("lola-reminder://task/"+id)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun schedule(c: Context,t: DailyTask) {
        (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,t.due,intent(c,t.id))
    }
    fun cancel(c: Context,id: String) { (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(intent(c,id)) }
    fun isCommand(text: String): Boolean = text.trim().let { it.equals("/daily",true) || it.equals("/learn",true) || it.startsWith("/remind ",true) || it.startsWith("/done ",true) }
    fun command(c: Context,text: String): String? {
        val s=text.trim();val db=store(c)
        if(s.equals("/daily",true))return db.brief()
        if(s.startsWith("/remind ",true)) return runCatching {
            val parts=s.substringAfter(' ').split('|',limit=2);require(parts.size==2){"Use /remind yyyy-MM-dd HH:mm | task"}
            val due=LocalDaily.dueTime(parts[0].trim())?:error("Invalid date/time")
            val t=db.add(parts[1],due);schedule(c,t)
            "Reminder saved: "+t.title+" at "+LocalDaily.label(t.due)+" (Android may deliver late). ID "+t.id+". Enable notifications to receive alerts."
        }.getOrElse { "Reminder error: "+it.message }
        if(s.startsWith("/done ",true)) {val id=s.substringAfter(' ').trim();return if(db.finish(id)){cancel(c,id);"Task completed: "+id}else "Unknown task ID"}
        if(s.equals("/learn",true))return "Learning practice: pick one unresolved task, document evidence, root cause, corrective action, and verification. Use Work to retrieve relevant reference files."
        return null
    }
}
class DailyReminderReceiver: BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        val id=intent.data?.lastPathSegment?:return
        val t=runCatching{DailyAndroid.store(context).all().firstOrNull{it.id==id&&!it.done}}.getOrNull()?:return
        val nm=context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if(Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(NotificationChannel("lola_daily","LOLA daily reminders",NotificationManager.IMPORTANCE_DEFAULT))
        val open=PendingIntent.getActivity(context,0,Intent(context,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val b=if(Build.VERSION.SDK_INT>=26)Notification.Builder(context,"lola_daily")else Notification.Builder(context)
        runCatching{nm.notify(id.hashCode(),b.setSmallIcon(R.drawable.ic_lola).setContentTitle("LOLA reminder").setContentText(t.title).setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())}
    }
}
