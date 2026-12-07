package com.mj.jarvis

import android.content.Context
import java.util.Locale
import java.text.DateFormat
import java.util.Date

object JarvisBrain {
 fun normalize(input: String): String {
  val c = input.trim().lowercase(Locale.ROOT).trimEnd('.', '?', '!')
  val aliases = mapOf(
   "turn on flashlight" to "flashlight on", "turn off flashlight" to "flashlight off",
   "increase volume" to "volume up", "decrease volume" to "volume down",
   "turn up the volume" to "volume up", "turn down the volume" to "volume down",
   "go to home screen" to "go home", "play the next song" to "next song",
   "stop music" to "pause music", "ટોર્ચ ચાલુ કર" to "flashlight on",
   "ટોર્ચ બંધ કર" to "flashlight off", "અવાજ વધારો" to "volume up",
   "અવાજ ઘટાડો" to "volume down", "आवाज बढ़ाओ" to "volume up", "आवाज कम करो" to "volume down"
  )
  return aliases[c] ?: c.removePrefix("please ").removeSuffix(" please").trim()
 }
 fun answer(context: Context, raw: String): String? {
  val c = raw.trim().lowercase(Locale.ROOT).trimEnd('?', '.', '!')
  val prefs = context.getSharedPreferences("jarvis", Context.MODE_PRIVATE)
  val lang = prefs.getString("voice_language", "gu-IN") ?: "gu-IN"
  val locale = Locale.forLanguageTag(lang)
  fun say(en: String, gu: String, hi: String) = when(locale.language) { "gu" -> gu; "hi" -> hi; else -> en }
  val name = prefs.getString("owner_title", "Mitraj Sir") ?: "Mitraj Sir"
  return when(c) {
   "hello", "hi", "નમસ્તે", "नमस्ते" -> say("Hello $name. How can I help?", "નમસ્તે $name. હું શું મદદ કરું?", "नमस्ते $name. मैं कैसे मदद करूँ?")
   "who are you", "તમે કોણ છો", "तुम कौन हो" -> say("I am M.J. JARVIS, your voice assistant.", "હું M.J. JARVIS, તમારો વોઇસ આસિસ્ટન્ટ છું.", "मैं M.J. JARVIS, आपका वॉइस असिस्टेंट हूँ।")
   "how are you", "કેમ છો", "कैसे हो" -> say("Ready to help.", "મદદ કરવા તૈયાર છું.", "मदद के लिए तैयार हूँ।")
   "what is my name", "મારું નામ શું છે", "मेरा नाम क्या है" -> name
   "what time is it", "what is the time", "કેટલા વાગ્યા", "कितने बजे हैं" -> DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(Date())
   "what is today's date", "today's date", "આજે કઈ તારીખ છે", "आज की तारीख क्या है" -> DateFormat.getDateInstance(DateFormat.LONG, locale).format(Date())
   "what is the capital of india", "ભારતની રાજધાની કઈ છે", "भारत की राजधानी क्या है" -> say("New Delhi.", "નવી દિલ્હી.", "नई दिल्ली।")
   "what can you do", "help", "તમે શું કરી શકો", "तुम क्या कर सकते हो" -> say("Try opening apps, setting reminders, controlling music or asking the time.", "એપ ખોલો, રિમાઇન્ડર સેટ કરો, સંગીત ચલાવો અથવા સમય પૂછો.", "ऐप खोलें, रिमाइंडर लगाएँ, संगीत चलाएँ या समय पूछें।")
   else -> null
  }
 }
}
