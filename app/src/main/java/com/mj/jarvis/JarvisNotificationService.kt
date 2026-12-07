package com.mj.jarvis
import android.service.notification.NotificationListenerService
import android.app.Notification
import android.app.KeyguardManager

class JarvisNotificationService : NotificationListenerService() {
 override fun onListenerConnected() { super.onListenerConnected(); instance = this }
 override fun onListenerDisconnected() { if (instance === this) instance = null; super.onListenerDisconnected() }
 override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
 private fun summary(): String {
  if (getSystemService(KeyguardManager::class.java).isDeviceLocked) return "Unlock your phone to read notifications."
  return try {
   val items = activeNotifications.orEmpty().filter { it.packageName != packageName && !it.isOngoing }.sortedByDescending { it.postTime }.take(3)
   if (items.isEmpty()) "No recent notifications." else items.joinToString(". ") { item ->
    val label = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(item.packageName, 0)).toString() } catch (e: Exception) { "App" }
    "$label notification"
   }
  } catch (e: Exception) { "Notifications unavailable." }
 }
 companion object {
  @Volatile private var instance: JarvisNotificationService? = null
  fun readSummary(): String = instance?.summary() ?: "Enable notification access in JARVIS settings."
 }
}
