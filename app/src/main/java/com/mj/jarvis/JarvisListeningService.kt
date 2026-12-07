package com.mj.jarvis

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import android.speech.*
import android.util.Log
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraCharacteristics
import android.media.AudioManager
import android.provider.Settings
import android.provider.AlarmClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * User-enabled wake mode and explicit one-shot background commands.
 * The notification stays visible; Privacy ON removes it and stops the service.
 */
class JarvisListeningService : Service() {
 private val onlineBrain = JarvisOnlineBrain()
 private var aiGeneration = 0
 private var aiBusy = false
 private var recognizer: SpeechRecognizer? = null
 private var active = false
 private var listening = false
 private var wakeMode = false
 private var retries = 0
 private var recognitionGeneration = 0
 private var preferOnDevice = true
 private var lastRecognitionError = 0
 private var tts: TextToSpeech? = null
 private var ttsReady = false
 private var lastWakeAt = -3001L
 private var followUp = false
 private var awaitingCommand = false
 private var greetingInProgress = false
 private var replyInProgress = false
 private val replyTimeout = Runnable { finishReply() }
 private fun languageTag() = getSharedPreferences("jarvis", MODE_PRIVATE).getString("voice_language", "gu-IN") ?: "gu-IN"
 private val greetingTimeout = Runnable { finishGreeting() }
 private val restart = Runnable { if (active && wakeMode && !listening && !greetingInProgress && !replyInProgress) listenOnce() }
 private val channelId = "jarvis_listening"
 private val notificationId = 42
 private val handler = Handler(Looper.getMainLooper())
 private var lastStatus = "Idle. Tap Speak to give a command."
 private val timeout = Runnable {
  if (listening) {
   Log.w("JarvisVoice", "Speech recognition timed out after 10 seconds")
   finishListening("Waiting for Hey Jarvis…")
   awaitingCommand = false
   scheduleRestart()
  }
 }

 override fun onCreate() {
  super.onCreate()
  tts = TextToSpeech(this) { code ->
   if (code == TextToSpeech.SUCCESS) {
    ttsReady = true
    tts?.language = Locale("en", "IN")
    tts?.setSpeechRate(0.95f)
    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
     override fun onStart(utteranceId: String?) {}
     override fun onDone(utteranceId: String?) { handler.post { if (utteranceId == "wake_greeting") finishGreeting() else if (utteranceId == "command_reply") finishReply() } }
     override fun onError(utteranceId: String?) { handler.post { if (utteranceId == "wake_greeting") finishGreeting() else if (utteranceId == "command_reply") finishReply() } }
    })
   }
  }
  (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
   NotificationChannel(channelId, "JARVIS voice control", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); enableVibration(false) })
 }

 override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
  if (intent?.action == ACTION_STOP) {
   stopSession()
   return START_NOT_STICKY
  }
  if (!active) {
   active = true
   if (Build.VERSION.SDK_INT >= 29)
    startForeground(notificationId, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
   else startForeground(notificationId, notification())
  }
  if (intent?.action == ACTION_WAKE) { if (aiBusy || replyInProgress || greetingInProgress) return START_NOT_STICKY; wakeMode = true; retries = 0; lastRecognitionError = 0; handler.removeCallbacks(restart); listenOnce() }
  if (intent?.action == ACTION_SPEAK) {
   followUp = false
   aiGeneration++
   aiBusy = false
   wakeMode = false
   awaitingCommand = false
   greetingInProgress = false
   replyInProgress = false
   handler.removeCallbacks(replyTimeout)
   handler.removeCallbacks(greetingTimeout)
   handler.removeCallbacks(restart)
   tts?.stop()
   if (listening) finishListening("Starting manual command…")
   listenOnce()
  }
  return START_NOT_STICKY
 }

 private fun notification(): Notification {
  val stop = Intent(this, JarvisListeningService::class.java).setAction(ACTION_STOP)
  val wake = Intent(this, JarvisListeningService::class.java).setAction(ACTION_WAKE)
  val speak = Intent(this, JarvisListeningService::class.java).setAction(ACTION_SPEAK)
  val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
  val stopPi = PendingIntent.getService(this, 1, stop, flags)
  val wakePi = PendingIntent.getService(this, 3, wake, flags)
  val speakPi = PendingIntent.getService(this, 2, speak, flags)
  return Notification.Builder(this, channelId)
   .setSmallIcon(android.R.drawable.ic_btn_speak_now)
   .setContentTitle("M.J. JARVIS — Ready")
   .setContentText(if (listening) "Listening to one command…" else lastStatus)
   .addAction(Notification.Action.Builder(null, "Speak", speakPi).build())
   .addAction(Notification.Action.Builder(null, "Hey Jarvis mode", wakePi).build())
   .addAction(Notification.Action.Builder(null, "Privacy ON · Stop", stopPi).build())
   .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).build()
 }

 private fun refreshNotification() {
  (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(notificationId, notification())
 }

 private fun listenOnce() {
  if (!active || listening || greetingInProgress || replyInProgress || aiBusy) return
  if (wakeMode && !awaitingCommand && getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("local_wake_only", true) && (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this) || !preferOnDevice)) {
   wakeMode = false; lastStatus = "Local wake recognition unavailable. Use Talk or enable network wake in settings."; refreshNotification(); return
  }
  if (!SpeechRecognizer.isRecognitionAvailable(this)) {
   lastStatus = "Speech recognition unavailable."
   refreshNotification()
   scheduleRestart()
   return
  }
  listening = true
  lastStatus = "Listening…"
  refreshNotification()
  handler.postDelayed(timeout, 10000)
  recognizer?.destroy()
  val generation = ++recognitionGeneration
  try {
  recognizer = if (preferOnDevice && Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this))
   SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this)
  recognizer?.setRecognitionListener(object : RecognitionListener {
   override fun onReadyForSpeech(params: Bundle?) {}
   override fun onBeginningOfSpeech() {}
   override fun onRmsChanged(rmsdB: Float) {}
   override fun onBufferReceived(buffer: ByteArray?) {}
   override fun onEndOfSpeech() {}
   override fun onError(error: Int) {
    if (generation != recognitionGeneration || !active || !listening) return
    lastRecognitionError = error
    Log.w("JarvisVoice", "SpeechRecognizer error code: $error")
    if (error == 12 || error == 13) preferOnDevice = false
    finishListening("Recognition error $error.")
    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS || error == SpeechRecognizer.ERROR_CLIENT) { wakeMode = false }
    else { awaitingCommand = false; scheduleRestart() }
   }
   override fun onResults(results: Bundle?) {
    if (generation != recognitionGeneration || !active || !listening) return
    lastRecognitionError = 0
    val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
    Log.i("JarvisVoice", "Recognition returned; characters: ${phrase.length}")
    finishListening(if (phrase.isBlank()) "No words recognized." else "Heard command. Processing…")
    if (phrase.isBlank()) { awaitingCommand = false; scheduleRestart(); return }
    if (awaitingCommand) {
     awaitingCommand = false
     if (phrase.isNotBlank()) handle(phrase)
     scheduleRestart()
    } else if (wakeMode) {
     val normalized = phrase.lowercase(Locale.ROOT).trim()
     val wake = listOf("hey jarvis", "હે જાર્વિસ", "હે જારવિસ", "हे जार्विस", "हे जारविस").firstOrNull { normalized == it || normalized.startsWith(it + " ") || normalized.startsWith(it + ",") }
     if (wake != null) {
      retries = 0
      val command = phrase.trim().substring(wake.length).trim().trimStart(',', ' ')
      if (command.isNotEmpty()) handle(command)
      else {
       lastStatus = getSharedPreferences("jarvis", MODE_PRIVATE).getString("greeting", "Yes Mitraj Sir, how can I help you?") ?: "Yes Mitraj Sir, how can I help you?"
       if (SystemClock.elapsedRealtime() - lastWakeAt > 3000L) {
        lastWakeAt = SystemClock.elapsedRealtime()
        tts?.language = Locale("en", "IN")
        greetingInProgress = true
        handler.postDelayed(greetingTimeout, 8000L)
        if (!ttsReady || tts?.speak(lastStatus, TextToSpeech.QUEUE_FLUSH, null, "wake_greeting") != TextToSpeech.SUCCESS) finishGreeting()
        return
       }
      }
     }
     
     scheduleRestart()
    } else handle(phrase)
   }
   override fun onPartialResults(partialResults: Bundle?) {}
   override fun onEvent(eventType: Int, params: Bundle?) {}
  })
   recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag())
   })
  } catch (e: Exception) {
   Log.e("JarvisVoice", "Unable to start recognition", e)
   preferOnDevice = false
   awaitingCommand = false
   finishListening("Could not start voice recognition.")
   scheduleRestart()
  }
 }

 private fun finishGreeting() {
  if (!greetingInProgress) return
  greetingInProgress = false
  handler.removeCallbacks(greetingTimeout)
  if (!active || !wakeMode) return
  awaitingCommand = true
  retries = 0
  handler.removeCallbacks(restart)
  handler.postDelayed(restart, 350L)
 }

 private fun scheduleRestart() {
  if (!wakeMode || !active || replyInProgress || aiBusy || greetingInProgress) return
  handler.removeCallbacks(restart)
  retries = (retries + 1).coerceAtMost(6)
  val delay = if (lastRecognitionError == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || lastRecognitionError == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS) (10000L * retries).coerceAtMost(60000L) else (5000L * retries).coerceAtMost(30000L)
  handler.postDelayed(restart, delay)
 }

 private fun finishListening(message: String) {
  handler.removeCallbacks(timeout)
  lastStatus = message
  listening = false
  recognitionGeneration++
  recognizer?.destroy()
  recognizer = null
  if (active) refreshNotification()
 }

 private fun finishReply() {
  if (!replyInProgress) return
  replyInProgress = false
  handler.removeCallbacks(replyTimeout)
  if (followUp && active) { followUp=false; awaitingCommand=true; handler.postDelayed({listenOnce()},350L) } else scheduleRestart()
 }

 private fun reply(message: String) {
  lastStatus = if (message.startsWith("Draft for ")) "WhatsApp draft awaiting confirmation" else "Command response ready"
  refreshNotification()
  if (!active || !ttsReady) { if(followUp){followUp=false;awaitingCommand=true;handler.postDelayed({listenOnce()},350L)}; return }
  handler.removeCallbacks(restart)
  replyInProgress = true
  val locale = Locale.forLanguageTag(languageTag())
  val localized = when {
   message.startsWith("Opening ") && locale.language == "gu" -> message.removePrefix("Opening ") + " ખોલું છું"
   message.startsWith("Opening ") && locale.language == "hi" -> message.removePrefix("Opening ") + " खोल रही हूँ"
   message == "Done" && locale.language == "gu" -> "થઈ ગયું"
   message == "Done" && locale.language == "hi" -> "हो गया"
   else -> message
  }
  val spokenLocale = when { localized.any { it in '\u0A80'..'\u0AFF' } -> Locale("gu", "IN"); localized.any { it in '\u0900'..'\u097F' } -> Locale("hi", "IN"); else -> Locale("en", "IN") }
  if ((tts?.setLanguage(spokenLocale) ?: -1) < 0) { finishReply(); return }
  handler.postDelayed(replyTimeout, (localized.length * 100L + 3000L).coerceIn(10000L, 120000L))
  if (tts?.speak(localized, TextToSpeech.QUEUE_FLUSH, null, "command_reply") != TextToSpeech.SUCCESS) finishReply()
 }

 private fun normalizeCommand(raw: String): String {
  val value = raw.trim().lowercase(Locale.ROOT).removePrefix("hey jarvis").trim().trimStart(',').trim()
  val aliases = mapOf("પાછળ જાઓ" to "go back", "હોમ પર જાઓ" to "go home", "નીચે સ્ક્રોલ કરો" to "scroll down", "ઉપર સ્ક્રોલ કરો" to "scroll up", "पीछे जाओ" to "go back", "होम पर जाओ" to "go home", "नीचे स्क्रॉल करो" to "scroll down", "ऊपर स्क्रॉल करो" to "scroll up", "सुनना बंद करो" to "stop listening")
  aliases[value]?.let { return it }
  val appAliases = mapOf("ક્રોમ" to "Chrome", "ક્રોમ બ્રાઉઝર" to "Chrome", "વોટ્સએપ" to "WhatsApp", "વ્હોટ્સએપ" to "WhatsApp", "યુટ્યુબ" to "YouTube", "क्रोम" to "Chrome", "व्हाट्सएप" to "WhatsApp", "व्हाट्सऐप" to "WhatsApp", "यूट्यूब" to "YouTube")
  for (suffix in listOf(" ખોલો", " ખોલ", " ખોલી આપો", " खोलो", " खोल दो")) {
   if (value.endsWith(suffix)) {
    val app = value.removeSuffix(suffix).trim()
    return "open " + (appAliases[app] ?: app)
   }
  }
  return value
 }

 private fun phoneCommand(c: String): String? {
  val cameraAction = when(c) {
   "open camera", "take photo", "take a photo", "ફોટો પાડો", "फोटो खींचो" -> android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
   "record video", "open video camera", "વિડિયો બનાવો", "वीडियो बनाओ" -> android.provider.MediaStore.INTENT_ACTION_VIDEO_CAMERA
   else -> null
  }
  if (cameraAction != null) {
   val result = JarvisAccessibilityService.openSystem(Intent(cameraAction))
   return if (result == "Done") "Camera opened. Use the shutter or record button." else result
  }
  if (c == "camera tips" || c == "photo tips") return "Keep the lens clean, face the light, and hold the phone steady."
  if (c == "open battery settings" || c == "battery optimization") return JarvisAccessibilityService.openSystem(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
  if (c == "open app settings") return JarvisAccessibilityService.openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + packageName)))

  val settings = when(c) {
   "open settings", "settings", "સેટિંગ્સ ખોલો", "सेटिंग्स खोलो" -> Settings.ACTION_SETTINGS
   "open wifi", "open wi-fi", "wifi settings", "wi-fi settings", "open wifi settings", "wifi on", "wifi off" -> Settings.ACTION_WIFI_SETTINGS
   "open bluetooth", "bluetooth settings", "open bluetooth settings", "bluetooth on", "bluetooth off" -> Settings.ACTION_BLUETOOTH_SETTINGS
   else -> null
  }
  if (settings != null) return JarvisAccessibilityService.openSystem(Intent(settings))
  if (c == "flashlight on" || c == "flashlight off" || c == "torch on" || c == "torch off" || c == "ટોર્ચ ચાલુ કરો" || c == "ટોર્ચ બંધ કરો" || c == "टॉर्च चालू करो" || c == "टॉर्च बंद करो") {
   if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) return "Allow camera permission in JARVIS first."
   return try {
    val camera = getSystemService(CameraManager::class.java)
    val id = camera.cameraIdList.firstOrNull { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: return "Flashlight unavailable."
    val on = c.endsWith(" on") || c.contains("ચાલુ") || c.contains("चालू")
    camera.setTorchMode(id, on)
    "Done"
   } catch (e: Exception) { "Flashlight unavailable." }
  }
  if (c in listOf("volume up", "volume down", "volume mute", "volume unmute")) {
   return try {
    val audio = getSystemService(AudioManager::class.java)
    val direction = when(c) { "volume up" -> AudioManager.ADJUST_RAISE; "volume down" -> AudioManager.ADJUST_LOWER; "volume mute" -> AudioManager.ADJUST_MUTE; else -> AudioManager.ADJUST_UNMUTE }
    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
    "Done"
   } catch (e: Exception) { "Volume control unavailable." }
  }
  if (c == "open alarms" || c == "open alarm") return JarvisAccessibilityService.openSystem(Intent(AlarmClock.ACTION_SHOW_ALARMS))
  val alarm = Regex("^set alarm (?:at )?(\\d{1,2}):(\\d{2})(?:\\s*(am|pm))?$").matchEntire(c)
  if (alarm != null) {
   var hour = alarm.groupValues[1].toInt()
   val minute = alarm.groupValues[2].toInt()
   val period = alarm.groupValues[3]
   if (minute !in 0..59 || (period.isEmpty() && hour !in 0..23) || (period.isNotEmpty() && hour !in 1..12)) return "Invalid alarm time."
   if (period.isNotEmpty()) hour = hour % 12 + if (period == "pm") 12 else 0
   return JarvisAccessibilityService.openSystem(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute).putExtra(AlarmClock.EXTRA_SKIP_UI, false))
  }
  val timer = Regex("^set timer (?:for )?(\\d{1,5}) (seconds?|minutes?|hours?)$").matchEntire(c)
  if (timer != null) {
   val amount = timer.groupValues[1].toInt()
   val unit = timer.groupValues[2]
   val seconds = amount * when { unit.startsWith("hour") -> 3600; unit.startsWith("minute") -> 60; else -> 1 }
   if (seconds !in 1..86400) return "Choose a timer between one second and 24 hours."
   return JarvisAccessibilityService.openSystem(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, false))
  }
  return null
 }

 private var pendingDraft: Pair<String, String>? = null
 private var draftExpires = 0L

 private fun contactNumber(name: String): String? {
  if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
  val numbers = mutableSetOf<String>()
  return try {
   contentResolver.query(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
    arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { cursor ->
    while (cursor.moveToNext()) if (cursor.getString(0)?.trim()?.equals(name.trim(), ignoreCase = true) == true) {
     cursor.getString(1)?.filter { it.isDigit() || it == '+' }?.takeIf { it.isNotBlank() }?.let { numbers.add(it) }
    }
   }
   numbers.singleOrNull()
  } catch (e: Exception) { null }
 }

 private fun communicationCommand(raw: String, c: String): String? {
  if (pendingDraft != null) {
   val draft = pendingDraft
   pendingDraft = null
   if (c == "cancel" || c == "cancel message") return "Draft cancelled."
   if (c == "confirm message" && SystemClock.elapsedRealtime() <= draftExpires && draft != null) {
    val uri = android.net.Uri.parse("https://wa.me/" + draft.first).buildUpon().appendQueryParameter("text", draft.second).build()
    return JarvisAccessibilityService.openSystem(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp"))
   }
   if (c == "confirm message") return "Draft expired."
  }
  if (c == "confirm message") return "No pending draft."
  if (c.startsWith("call ")) {
   val name = c.removePrefix("call ").trim()
   val number = name.takeIf { it.matches(Regex("[+0-9][0-9 +()-]{2,20}")) }?.filter { it.isDigit() || it=='+' } ?: contactNumber(name) ?: return "Contact not found, ambiguous, or contacts permission missing."
   return JarvisAccessibilityService.openSystem(Intent(Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", number, null)))
  }
  if (c.startsWith("whatsapp ") && c.contains(" message ")) {
   val name = c.removePrefix("whatsapp ").substringBefore(" message ").trim()
   val body = raw.substring(raw.lowercase(Locale.ROOT).indexOf(" message ") + 9).trim()
   val number = contactNumber(name) ?: return "Contact not found, ambiguous, or contacts permission missing."
   if (!number.startsWith("+") || body.isBlank()) return "Use a contact saved with international country code and a nonempty message."
   if (!getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("confirm_draft", true)) {
    val uri = android.net.Uri.parse("https://wa.me/" + number.filter { it.isDigit() }).buildUpon().appendQueryParameter("text", body).build()
    return JarvisAccessibilityService.openSystem(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp"))
   }
   pendingDraft = Pair(number.filter { it.isDigit() }, body)
   followUp = true
   draftExpires = SystemClock.elapsedRealtime() + 30000L
   return "Draft for $name: $body. Say Hey Jarvis confirm message, or cancel."
  }
  if (c == "read notifications") return JarvisNotificationService.readSummary()
  val key = when(c) {
   "play music" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
   "pause music" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
   "next song" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
   "previous song" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
   else -> null
  }
  if (key != null) {
   return try {
    val audio = getSystemService(android.media.AudioManager::class.java)
    audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key))
    audio.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key))
    "Music command requested."
   } catch (e: Exception) { "Music control unavailable." }
  }
  return null
 }

 private fun schedulerCommand(raw: String, c: String): String? {
  val prefs = getSharedPreferences("jarvis", MODE_PRIVATE)
  if (c == "sleep mode on" || c == "sleep mode off") {
   prefs.edit().putBoolean("sleep_mode", c.endsWith(" on")).apply()
   return "Done"
  }
  val reminder = Regex("^remind me in (\\d{1,5}) minutes? (.+)$", RegexOption.IGNORE_CASE).matchEntire(raw.trim())
  if (reminder != null) return JarvisTaskReceiver.schedule(this, reminder.groupValues[1].toInt(), reminder.groupValues[2])
  val scheduled = Regex("^schedule whatsapp (.+?) in (\\d{1,5}) minutes? message (.+)$", RegexOption.IGNORE_CASE).matchEntire(raw.trim())
  if (scheduled != null) {
   val number = contactNumber(scheduled.groupValues[1]) ?: return "Contact not found or ambiguous."
   if (!number.startsWith("+")) return "Save contact with international country code."
   return JarvisTaskReceiver.schedule(this, scheduled.groupValues[2].toInt(), scheduled.groupValues[3], number.filter { it.isDigit() })
  }
  return null
 }

 private fun handle(raw: String) {
  val c = JarvisBrain.normalize(normalizeCommand(raw))
  if (c in listOf("privacy mode on","stop listening","પ્રાઇવસી મોડ ચાલુ")) { stopSession(); return }
  if (getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("require_verified_speaker", false)) { reply("Speaker verification is not available yet. Voice commands are blocked."); return }
  if (getSystemService(KeyguardManager::class.java).isDeviceLocked) { reply("Unlock your phone to execute commands."); return }
  val lang = when(c) { "english mode", "અંગ્રેજી મોડ", "अंग्रेजी मोड" -> "en-IN"; "gujarati mode", "ગુજરાતી મોડ", "गुजराती मोड" -> "gu-IN"; "hindi mode", "હિન્દી મોડ", "हिंदी मोड" -> "hi-IN"; else -> null }
  if (lang != null) {
   getSharedPreferences("jarvis", MODE_PRIVATE).edit().putString("voice_language", lang).apply()
   preferOnDevice = true
   reply("Done")
   return
  }
  if (c == "clear conversation") { onlineBrain.clear(); reply("Conversation cleared."); return }
  if (c.startsWith("ask ai ") || c.startsWith("એઆઈને પૂછો ") || c.startsWith("एआई से पूछो ")) {
   val question = when { c.startsWith("એઆઈને પૂછો ") -> raw.trim().substringAfter("પૂછો "); c.startsWith("एआई से पूछो ") -> raw.trim().substringAfter("पूछो "); else -> raw.trim().substringAfter(' ').substringAfter(' ').trim() }
   if (question.isBlank()) { reply("Please ask a question."); return }
   JarvisBrain.answer(this, question)?.let { reply(it); return }
   if (!getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("online_ai", false)) { reply("Online AI is off. Local commands are available."); return }
   if (getSystemService(KeyguardManager::class.java).isDeviceLocked) { reply("Unlock your phone before using online AI."); return }
   aiBusy = true
   val request = ++aiGeneration
   handler.removeCallbacks(restart)
   Thread {
    val answer = onlineBrain.ask(this, question)
    handler.post {
     if (active && request == aiGeneration) {
      aiBusy = false
      reply(answer ?: "Online AI unavailable. Local commands still work.")
      scheduleRestart()
     }
    }
   }.start()
   return
  }
  JarvisBrain.answer(this, raw)?.let { reply(it); return }
  schedulerCommand(raw, c)?.let { reply(it); return }
  communicationCommand(raw, c)?.let { reply(it); return }
  phoneCommand(c)?.let { reply(it); return }
  if (c.startsWith("search for ") || c.startsWith("search web ")) {
   val query = raw.trim().substringAfter(' ').substringAfter(' ').trim()
   reply(JarvisAccessibilityService.openSystem(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search").buildUpon().appendQueryParameter("q",query).build())))
   return
  }
  if (c.startsWith("open ") || c.startsWith("launch ")) {
   reply(JarvisAccessibilityService.openApp(c.substringAfter(' ').trim()))
   return
  }
  if (c == "go home" || c == "home" || c == "go back" || c == "back" ||
      c == "scroll down" || c == "scroll up" || c == "recents" || c == "recent apps" ||
      c.startsWith("tap ")) {
   val success = JarvisAccessibilityService.execute(c)
   reply(if (success) "Done" else "Command failed. Check Screen Control permission.")
  } else {
   reply("I do not know that yet. Try asking the time, or say help.")
  }
 }

 private fun stopSession() {
  onlineBrain.clear()
  aiGeneration++
  aiBusy = false
  pendingDraft = null
  followUp = false
  active = false
  wakeMode = false
  awaitingCommand = false
  greetingInProgress = false
  replyInProgress = false
  handler.removeCallbacks(replyTimeout)
  handler.removeCallbacks(greetingTimeout)
  tts?.stop()
  handler.removeCallbacks(restart)
  handler.removeCallbacks(timeout)
  listening = false
  recognitionGeneration++
  recognizer?.cancel()
  recognizer?.destroy()
  recognizer = null
  stopForeground(STOP_FOREGROUND_REMOVE)
  stopSelf()
 }
 override fun onBind(intent: Intent?) = null
 override fun onDestroy() { onlineBrain.clear(); aiGeneration++; active = false; handler.removeCallbacks(replyTimeout); handler.removeCallbacks(greetingTimeout); handler.removeCallbacks(timeout); handler.removeCallbacks(restart); recognizer?.destroy(); tts?.stop(); tts?.shutdown(); super.onDestroy() }
 companion object {
  const val ACTION_WAKE = "com.mj.jarvis.WAKE_MODE"
  const val ACTION_STOP = "com.mj.jarvis.STOP_LISTENING"
  const val ACTION_SPEAK = "com.mj.jarvis.SPEAK_ONCE"
 }
}
