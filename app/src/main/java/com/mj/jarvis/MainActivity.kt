package com.mj.jarvis
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.*
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
 private lateinit var prefs: SharedPreferences
 private lateinit var status: TextView
 private lateinit var greeting: EditText
 private var tts: TextToSpeech? = null
 private var recognizer: SpeechRecognizer? = null
 private val defaultGreeting = "Yes Mitraj Sir, how can I help you?"

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  prefs = getSharedPreferences("jarvis", MODE_PRIVATE)
  tts = TextToSpeech(this, this)
  val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER_HORIZONTAL; setPadding(28,36,28,24) }
  root.addView(TextView(this).apply { text="M.J. JARVIS V2.0 (Beta)"; textSize=30f; gravity=Gravity.CENTER })
  status = TextView(this).apply { text="Your personal voice assistant"; textSize=16f; gravity=Gravity.CENTER; setPadding(0,18,0,18) }
  root.addView(status)
  root.addView(Button(this).apply { text="START HEY JARVIS"; setOnClickListener { startWakeMode() } })
  root.addView(Button(this).apply { text="TALK NOW"; setOnClickListener { startManualMode() } })
  root.addView(Button(this).apply { text="STOP MICROPHONE"; setOnClickListener { recognizer?.destroy(); recognizer=null; tts?.stop(); stopService(Intent(this@MainActivity,JarvisListeningService::class.java)); status.text="Privacy ON" } })
  root.addView(Switch(this).apply { text="Local-only wake recognition (recommended)"; isChecked=prefs.getBoolean("local_wake_only",true); setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("local_wake_only",checked).apply(); stopService(Intent(this@MainActivity,JarvisListeningService::class.java)) } })
  JarvisSecrets.read(this)
  VoiceSampleStore(this)
  root.addView(Button(this).apply { text="VOICE ENROLLMENT"; setOnClickListener { recognizer?.destroy(); recognizer=null; tts?.stop(); startActivity(Intent(this@MainActivity,VoiceEnrollmentActivity::class.java)) } })
  root.addView(Switch(this).apply { text="Require verified speaker (blocks voice commands until verification is implemented)"; isChecked=prefs.getBoolean("require_verified_speaker",false); setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("require_verified_speaker",checked).apply(); stopService(Intent(this@MainActivity,JarvisListeningService::class.java)) } })
  root.addView(Button(this).apply { text="CLEAR AI SESSION AND DISABLE ONLINE AI"; setOnClickListener { JarvisSecrets.clear(this@MainActivity); prefs.edit().putBoolean("online_ai",false).putBoolean("ai_memory",false).apply(); stopService(Intent(this@MainActivity,JarvisListeningService::class.java)); recreate() } })
  val endpoint = EditText(this).apply { hint="Your trusted HTTPS AI backend URL"; setText(prefs.getString("ai_endpoint","")); inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
  root.addView(endpoint)
  val token = EditText(this).apply { hint="Private gateway access token"; inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
  root.addView(token)
  root.addView(Button(this).apply { text="SAVE AI BACKEND"; setOnClickListener {
   val value=endpoint.text.toString().trim()
   val url=try { java.net.URL(value) } catch(e:Exception) { null }
   if(url!=null && url.protocol=="https" && url.host.isNotBlank() && url.userInfo==null && url.query==null && url.ref==null) {
    if(!JarvisSecrets.save(this@MainActivity,token.text.toString().trim())) { status.text="Credential not saved. Enter a token of at least 32 characters."; return@setOnClickListener }
    prefs.edit().putString("ai_endpoint",value).putBoolean("online_ai",false).apply()
    stopService(Intent(this@MainActivity,JarvisListeningService::class.java))
    status.text="Backend saved. Reopen settings and enable Online AI."
    recreate()
   } else status.text="Enter a trusted HTTPS endpoint without credentials."
  } })
  root.addView(Switch(this).apply { text="Online AI (explicit Ask AI questions sent to configured server)"; isChecked=prefs.getBoolean("online_ai",false); setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("online_ai",checked).apply() } })
  root.addView(Switch(this).apply { text="Share last four AI exchanges (session memory)"; isChecked=prefs.getBoolean("ai_memory",false); setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("ai_memory",checked).apply(); stopService(Intent(this@MainActivity,JarvisListeningService::class.java)) } })
  val owner = EditText(this).apply { hint="Preferred name or title"; setText(prefs.getString("owner_title","Mitraj Sir")) }
  root.addView(owner)
  root.addView(Button(this).apply { text="SAVE PERSONAL TITLE"; setOnClickListener { val name=owner.text.toString().trim(); if(name.isNotEmpty()) { prefs.edit().putString("owner_title",name).apply(); status.text="Title saved" } } })
  root.addView(Button(this).apply { text="BATTERY OPTIMIZATION SETTINGS"; setOnClickListener { try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch(e: Exception) { status.text="Battery settings unavailable" } } })
  root.addView(Button(this).apply { text="JARVIS APP SETTINGS"; setOnClickListener { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName))) } })
  root.addView(Switch(this).apply { text="Confirm before opening WhatsApp draft"; isChecked=prefs.getBoolean("confirm_draft",true); setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("confirm_draft",checked).apply() } })
  root.addView(Switch(this).apply { text="Sleep mode (missed call alerts)"; isChecked=prefs.getBoolean("sleep_mode",false); setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("sleep_mode",checked).apply() } })
  root.addView(Button(this).apply { text="ALLOW REMINDER NOTIFICATIONS"; setOnClickListener { if(android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),23) else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName)) } })
  val tags = arrayOf("gu-IN", "hi-IN", "en-IN")
  root.addView(Spinner(this).apply {
   adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, arrayOf("Gujarati", "Hindi", "English"))
   setSelection(tags.indexOf(prefs.getString("voice_language", "gu-IN")).coerceAtLeast(0))
   onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
    override fun onNothingSelected(parent: AdapterView<*>?) {}
    override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) { prefs.edit().putString("voice_language", tags[position]).apply() }
   }
  })
  root.addView(Button(this).apply { text="ALLOW CONTACTS"; setOnClickListener { requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), 22) } })
  root.addView(Button(this).apply { text="ENABLE NOTIFICATION ACCESS"; setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } })
  root.addView(Button(this).apply { text="ALLOW FLASHLIGHT"; setOnClickListener { requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 21) } })
  root.addView(Button(this).apply { text="TALK TO JARVIS"; setOnClickListener { startManualMode() } })
  root.addView(Button(this).apply { text="START HEY JARVIS MODE"; setOnClickListener { startWakeMode() } })
  root.addView(Button(this).apply { text="ENABLE NOTIFICATION VOICE CONTROL"; setOnClickListener { startBackgroundListening() } })
  root.addView(Button(this).apply { text="PRIVACY ON · STOP LISTENING"; setOnClickListener { stopService(Intent(this@MainActivity, JarvisListeningService::class.java)); status.text="Listening stopped — Privacy ON" } })
  root.addView(Button(this).apply {
   text="ENABLE SCREEN CONTROL"
   setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
  })
  root.addView(TextView(this).apply { text="Screen commands: back, home, recents, scroll down, scroll up, tap [visible text]"; setPadding(0,12,0,0) })
  root.addView(TextView(this).apply { text="Custom greeting"; textSize=18f; setPadding(0,26,0,8) })
  greeting = EditText(this).apply { setText(prefs.getString("greeting",defaultGreeting)); hint="Enter greeting" }
  root.addView(greeting)
  root.addView(Button(this).apply { text="Save greeting"; setOnClickListener { val v=greeting.text.toString().trim(); if(v.isNotEmpty()){prefs.edit().putString("greeting",v).apply(); speak("Greeting saved")} } })
  root.addView(Button(this).apply { text="Reset greeting"; setOnClickListener { prefs.edit().remove("greeting").apply(); greeting.setText(defaultGreeting); speak("Greeting reset") } })
  root.addView(TextView(this).apply { text="Also try: open Chrome, WhatsApp, YouTube, alarm, Wi-Fi, Bluetooth, or call [number]"; setPadding(0,18,0,0) })
  setContentView(ScrollView(this).apply { addView(root) })
  if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),20)
  status.text="Enable Screen Control for app launching. Start Hey Jarvis or Talk Now."
 }

 private fun startManualMode() {
  if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),20);return}
  recognizer?.destroy(); recognizer=null; tts?.stop()
  try { startForegroundService(Intent(this,JarvisListeningService::class.java).setAction(JarvisListeningService.ACTION_SPEAK)); status.text="Speak your command." } catch(e:Exception){status.text="Voice control unavailable."}
 }
 private fun startWakeMode() {
  if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),20);return}
  recognizer?.destroy(); recognizer=null; tts?.stop()
  try { startForegroundService(Intent(this, JarvisListeningService::class.java).setAction(JarvisListeningService.ACTION_WAKE)); status.text="Hey Jarvis mode started (beta). Say Hey Jarvis; Privacy ON stops it." }
  catch(e: Exception){status.text="Wake mode unavailable: ${e.message}"}
 }

 private fun startBackgroundListening() {
  if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),20);return}
  try { startForegroundService(Intent(this, JarvisListeningService::class.java)); status.text="Voice control ready. Tap Speak in notification; no continuous listening." }
  catch(e: Exception){status.text="Could not start background listening: ${e.message}"}
 }

 private fun listen() {
  if(!SpeechRecognizer.isRecognitionAvailable(this)){status.text="Speech recognition unavailable";return}
  if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),20);return}
  recognizer?.destroy()
  recognizer=SpeechRecognizer.createSpeechRecognizer(this)
  recognizer?.setRecognitionListener(object: android.speech.RecognitionListener {
   override fun onReadyForSpeech(p:Bundle?){status.text="Listening…"}
   override fun onBeginningOfSpeech(){}
   override fun onRmsChanged(v:Float){}
   override fun onBufferReceived(b:ByteArray?){}
   override fun onEndOfSpeech(){status.text="Processing…"}
   override fun onError(e:Int){status.text="Didn't catch that. Tap Talk and retry."}
   override fun onResults(b:Bundle?){val s=b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty();status.text="You said: $s";command(s)}
   override fun onPartialResults(b:Bundle?){}
   override fun onEvent(t:Int,b:Bundle?){}
  })
  recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply { putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);putExtra(RecognizerIntent.EXTRA_LANGUAGE,prefs.getString("voice_language", "gu-IN") ?: "gu-IN");putExtra(RecognizerIntent.EXTRA_PROMPT,"Speak to JARVIS") })
 }

 private fun command(raw:String) {
  if(prefs.getBoolean("require_verified_speaker",false)){speak("Speaker verification is not available yet. Voice commands are blocked.");return}
  JarvisBrain.answer(this, raw)?.let { speak(it); return }
  val c=JarvisBrain.normalize(raw)
  when {
   c=="back" || c=="go back" || c=="home" || c=="go home" || c=="recents" || c=="recent apps" ||
   c=="scroll down" || c=="scroll up" || c.startsWith("tap ")-> {
    if(JarvisAccessibilityService.execute(c)) speak("Done")
    else speak("Screen control is not enabled or the target was not found. Enable it in Accessibility settings.")
   }
   c.contains("whatsapp")->launch("com.whatsapp","WhatsApp")
   c.contains("youtube")->launch("com.google.android.youtube","YouTube")
   c.contains("wifi")||c.contains("wi-fi")-> {startActivity(Intent(Settings.ACTION_WIFI_SETTINGS));speak("Opening Wi-Fi settings")}
   c.contains("bluetooth")-> {startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS));speak("Opening Bluetooth settings")}
   c.contains("alarm")-> {startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS));speak("Opening alarms")}
   c.startsWith("call ")-> {val n=raw.substringAfter("call ").filter{it.isDigit()||it=='+'};if(n.isNotBlank()){startActivity(Intent(Intent.ACTION_DIAL,Uri.parse("tel:$n")));speak("Opening dialer")}else speak("Say call followed by a phone number")}
   c.startsWith("open ")||c.startsWith("launch ")-> {val name=c.substringAfter(' ').trim();if(name.isNotBlank())launchAnyApp(name) else speak("Tell me which app to open")}
   else->speak("Try open an app, or use back, home, recents, scroll down, scroll up, or tap followed by visible text.")
  }
 }

 private fun launchAnyApp(requestedName:String) {
  val launcher=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
  val apps=packageManager.queryIntentActivities(launcher,0)
  val match=apps.firstOrNull{it.loadLabel(packageManager).toString().trim().equals(requestedName,ignoreCase=true)}
   ?: apps.firstOrNull{it.loadLabel(packageManager).toString().contains(requestedName,ignoreCase=true)}
  if(match==null){speak("I couldn't find " + requestedName + " on this phone");return}
  val label=match.loadLabel(packageManager).toString()
  val launchIntent=packageManager.getLaunchIntentForPackage(match.activityInfo.packageName)
  if(launchIntent!=null){startActivity(launchIntent);speak("Opening " + label)}
  else speak("I couldn't open " + label)
 }

 private fun launch(pkg:String,label:String){val i=packageManager.getLaunchIntentForPackage(pkg);if(i!=null){startActivity(i);speak("Opening " + label)}else{speak(label + " is not installed");Toast.makeText(this,label + " is not installed",Toast.LENGTH_SHORT).show()}}
 private fun speak(s:String){status.text=s;tts?.speak(s,TextToSpeech.QUEUE_FLUSH,null,"jarvis_reply")}
 override fun onInit(code:Int){if(code==TextToSpeech.SUCCESS){tts?.language=Locale("en","IN");tts?.setSpeechRate(.95f)}}
 override fun onDestroy(){recognizer?.destroy();tts?.stop();tts?.shutdown();super.onDestroy()}
}