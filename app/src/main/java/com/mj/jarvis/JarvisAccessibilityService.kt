package com.mj.jarvis

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.app.KeyguardManager
import java.util.Locale
import android.view.accessibility.AccessibilityNodeInfo

/**
 * User-enabled accessibility bridge for explicit JARVIS UI commands.
 * It does not listen to the microphone or run commands on its own.
 */
class JarvisAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun runUiCommand(raw: String): Boolean {
        val command = raw.trim().lowercase()
        return when {
            command == "back" || command == "go back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            command == "home" || command == "go home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            command == "recents" || command == "recent apps" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            command == "scroll down" -> rootInActiveWindow?.let { scroll(it, forward = true) } ?: false
            command == "scroll up" -> rootInActiveWindow?.let { scroll(it, forward = false) } ?: false
            command.startsWith("tap ") -> clickText(command.removePrefix("tap ").trim())
            else -> false
        }
    }

    private fun launchSystem(intent: Intent): String {
        if (getSystemService(KeyguardManager::class.java).isDeviceLocked) return "Unlock your phone first."
        return try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Done"
        } catch (e: Exception) { "System action unavailable." }
    }

    private fun launchApp(requested: String): String {
        if (getSystemService(KeyguardManager::class.java).isDeviceLocked) return "Unlock your phone to open an app."
        val name = requested.trim().lowercase(Locale.ROOT)
        if (name.isBlank()) return "Say which app to open."
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
        val exact = apps.filter { it.loadLabel(packageManager).toString().trim().lowercase(Locale.ROOT) == name }
        val matches = (if (exact.isNotEmpty()) exact else apps.filter { it.loadLabel(packageManager).toString().lowercase(Locale.ROOT).contains(name) }).distinctBy { it.activityInfo.packageName }
        if (matches.isEmpty()) return "App not found: $requested"
        if (matches.size != 1) return "Multiple apps match. Say the exact app name."
        val match = matches.first()
        val intent = packageManager.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return "App cannot be opened."
        return try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening ${match.loadLabel(packageManager)}"
        } catch (e: Exception) { "Android blocked app launch." }
    }

    private fun scroll(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        if (node.isScrollable) {
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                         else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (node.performAction(action)) return true
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            if (scroll(child, forward)) return true
        }
        return false
    }

    private fun clickText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(text)
        for (match in matches) {
            var node: AccessibilityNodeInfo? = match
            while (node != null) {
                if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                node = node.parent
            }
        }
        return false
    }

    companion object {
        @Volatile private var instance: JarvisAccessibilityService? = null

        fun execute(command: String): Boolean = instance?.runUiCommand(command) ?: false
        fun openSystem(intent: Intent): String = instance?.launchSystem(intent) ?: "Enable JARVIS Screen Control first."
        fun openApp(name: String): String = instance?.launchApp(name) ?: "Enable JARVIS Screen Control in Accessibility settings."
        fun isEnabled(): Boolean = instance != null
    }
}
