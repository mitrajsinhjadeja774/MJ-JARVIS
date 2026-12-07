package com.mj.jarvis

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import android.speech.*
import android.util.Log
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * User-enabled wake mode and explicit one-shot background commands.
 * The notification stays visible; Privacy ON removes it and stops the service.
 */
class JarvisListeningService : Service() {
 private var recognizer: SpeechRecognizer? = null
 private var active = false
 private var listening = false
 private var wakeMode = false
 private var retries = 0
 private var recognitionGeneration = 0
 private var preferOnDevice = true
 private var tts: TextToSpeech? = null
 private var ttsReady = false
 private var lastWakeAt = 0L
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
     override fun onError(utteranceId: String?) { handler.post { finishGreeting() } }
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
  if (intent?.action == ACTION_WAKE) { wakeMode = true; retries = 0; listenOnce() }
  if (intent?.action == ACTION_SPEAK) {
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
   .setOngoing(true).build()
 }

 private fun refreshNotification() {
  (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(notificationId, notification())
 }

 private fun listenOnce() {
  if (!active || listening || greetingInProgress || replyInProgress) return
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
    Log.w("JarvisVoice", "SpeechRecognizer error code: $error")
    if (error == 12 || error == 13) preferOnDevice = false
    finishListening("Recognition error $error.")
    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS || error == SpeechRecognizer.ERROR_CLIENT) { wakeMode = false }
    else { awaitingCommand = false; scheduleRestart() }
   }
   override fun onResults(results: Bundle?) {
    if (generation != recognitionGeneration || !active || !listening) return
    retries = 0
    val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
    Log.i("JarvisVoice", "Recognition returned; characters: ${phrase.length}")
    finishListening(if (phrase.isBlank()) "No words recognized." else "Heard command. Processing…")
    if (wakeMode && awaitingCommand) {
     awaitingCommand = false
     if (phrase.isNotBlank()) handle(phrase)
     scheduleRestart()
    } else if (wakeMode) {
     val normalized = phrase.lowercase(Locale.ROOT)
     val wake = listOf("hey jarvis", "હે જાર્વિસ", "હે જારવિસ", "हे जार्विस", "हे जारविस").firstOrNull { normalized.startsWith(it) }
     if (wake != null) {
      val command = phrase.substring(wake.length).trim().trimStart(',', ' ')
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
  if (!wakeMode || !active || replyInProgress) return
  handler.removeCallbacks(restart)
  retries = (retries + 1).coerceAtMost(6)
  handler.postDelayed(restart, (5000L * retries).coerceAtMost(30000L))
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
  scheduleRestart()
 }

 private fun reply(message: String) {
  lastStatus = message
  refreshNotification()
  if (!active || !ttsReady) return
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
  val spokenLocale = if (localized == message) Locale("en", "IN") else locale
  if ((tts?.setLanguage(spokenLocale) ?: -1) < 0) { finishReply(); return }
  handler.postDelayed(replyTimeout, 10000L)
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

 private fun handle(raw: String) {
  val c = normalizeCommand(raw)
  val lang = when(c) { "english mode", "અંગ્રેજી મોડ", "अंग्रेजी मोड" -> "en-IN"; "gujarati mode", "ગુજરાતી મોડ", "गुजराती मोड" -> "gu-IN"; "hindi mode", "હિન્દી મોડ", "हिंदी मोड" -> "hi-IN"; else -> null }
  if (lang != null) {
   getSharedPreferences("jarvis", MODE_PRIVATE).edit().putString("voice_language", lang).apply()
   preferOnDevice = true
   reply("Done")
   return
  }
  if (c.contains("privacy mode on") || c.contains("stop listening") || c.contains("પ્રાઇવસી મોડ ચાલુ")) {
   stopSession()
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
   reply("Unsupported command. Try Go Home or Go Back.")
  }
 }

 private fun stopSession() {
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
 override fun onDestroy() { active = false; handler.removeCallbacks(replyTimeout); handler.removeCallbacks(greetingTimeout); handler.removeCallbacks(timeout); handler.removeCallbacks(restart); recognizer?.destroy(); tts?.stop(); tts?.shutdown(); super.onDestroy() }
 companion object {
  const val ACTION_WAKE = "com.mj.jarvis.WAKE_MODE"
  const val ACTION_STOP = "com.mj.jarvis.STOP_LISTENING"
  const val ACTION_SPEAK = "com.mj.jarvis.SPEAK_ONCE"
 }
}
