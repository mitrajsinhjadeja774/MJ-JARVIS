package com.mj.jarvis

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import java.net.URL
import javax.net.ssl.HttpsURLConnection

class JarvisOnlineBrain {
 private val history = mutableListOf<Pair<String,String>>()
 private var generation = 0
 @Synchronized fun clear() { history.clear(); generation++ }
 @Synchronized private fun snapshot(): Pair<Int,List<Pair<String,String>>> = Pair(generation,history.toList())
 @Synchronized private fun remember(version:Int, question:String, answer:String) {
  if(version != generation) return
  history.add(Pair(question,answer))
  while(history.size > 4) history.removeAt(0)
 }
 fun ask(context:Context, question:String):String? {
  val prefs=context.getSharedPreferences("jarvis",Context.MODE_PRIVATE)
  if(!prefs.getBoolean("online_ai",false)) return null
  val token=prefs.getString("ai_client_token","").orEmpty()
  if(token.length < 32) return null
  val endpoint=prefs.getString("ai_endpoint","").orEmpty()
  val url=try { URL(endpoint) } catch(e:Exception) { return null }
  if(url.protocol!="https" || url.host.isBlank() || url.userInfo!=null || url.query!=null || url.ref!=null) return null
  val (version, previous)=snapshot()
  val messages=JSONArray()
  if(prefs.getBoolean("ai_memory",false)) previous.forEach { (q,a) ->
   messages.put(JSONObject().put("role","user").put("content",q))
   messages.put(JSONObject().put("role","assistant").put("content",a))
  }
  messages.put(JSONObject().put("role","user").put("content",question.take(1500)))
  var conn:HttpsURLConnection?=null
  return try {
   val connection=url.openConnection() as HttpsURLConnection
   conn=connection
   connection.instanceFollowRedirects=false
   connection.connectTimeout=8000
   connection.readTimeout=12000
   connection.requestMethod="POST"
   connection.doOutput=true
   connection.setRequestProperty("Content-Type","application/json; charset=utf-8")
   connection.setRequestProperty("Authorization","Bearer "+token)
   val payload=JSONObject().put("messages",messages).put("language",prefs.getString("voice_language","gu-IN"))
   connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
   if(connection.responseCode !in 200..299) return null
   val data=connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
    val buffer=CharArray(1024)
    val out=StringBuilder()
    while(true) { val n=reader.read(buffer); if(n<0) break; out.append(buffer,0,n); if(out.length>8192) throw java.io.IOException("Response too large") }
    out.toString()
   }
   val answer=JSONObject(data).optString("answer").trim().take(1200)
   if(answer.isBlank()) null else {
    if(prefs.getBoolean("ai_memory",false)) remember(version,question.take(1500),answer)
    answer
   }
  } catch(e:Exception) { null } finally { conn?.disconnect() }
 }
}
