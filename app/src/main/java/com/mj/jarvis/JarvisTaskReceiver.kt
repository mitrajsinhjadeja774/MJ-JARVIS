package com.mj.jarvis

import android.app.*
import android.content.*
import android.os.SystemClock
import android.net.Uri

class JarvisTaskReceiver : BroadcastReceiver() {
 override fun onReceive(context: Context, intent: Intent) {
  val id = intent.getIntExtra("id", 0)
  val body = intent.getStringExtra("body") ?: return
  val number = intent.getStringExtra("number")
  val manager = context.getSystemService(NotificationManager::class.java)
  manager.createNotificationChannel(NotificationChannel("jarvis_tasks", "JARVIS reminders", NotificationManager.IMPORTANCE_DEFAULT))
  val builder = Notification.Builder(context, "jarvis_tasks")
   .setSmallIcon(android.R.drawable.ic_dialog_info)
   .setContentTitle(if (number == null) "JARVIS reminder" else "WhatsApp draft ready")
   .setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
   .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
  if (number != null) {
   val uri = Uri.parse("https://wa.me/" + number).buildUpon().appendQueryParameter("text", body).build()
   val open = Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp")
   builder.setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
  }
  manager.notify(id, builder.build())
 }
 companion object {
  fun schedule(context: Context, minutes: Int, body: String, number: String? = null): String {
   if (minutes !in 1..10080 || body.isBlank()) return "Choose one minute to seven days and a message."
   if (!context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) return "Enable JARVIS notifications first."
   return try {
    val id = java.util.UUID.randomUUID().hashCode() and 0x3fffffff
    val intent = Intent(context, JarvisTaskReceiver::class.java).putExtra("id", id).putExtra("body", body).putExtra("number", number)
    val pending = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + minutes * 60000L, pending)
    "Scheduled in approximately $minutes minutes."
   } catch (e: Exception) { "Could not schedule task." }
  }
 }
}
