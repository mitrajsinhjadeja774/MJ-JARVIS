package com.mj.jarvis

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object JarvisSecrets {
 private const val alias="jarvis_gateway_v1"
 private fun key():SecretKey {
  val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
  (store.getKey(alias,null) as? SecretKey)?.let { return it }
  return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
   init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
  }.generateKey()
 }
 @Synchronized fun save(context:Context, token:String):Boolean = try {
  require(token.length in 32..512)
  val cipher=Cipher.getInstance("AES/GCM/NoPadding")
  cipher.init(Cipher.ENCRYPT_MODE,key())
  val encrypted=cipher.doFinal(token.toByteArray(Charsets.UTF_8))
  context.getSharedPreferences("jarvis",Context.MODE_PRIVATE).edit()
   .putString("ai_token_cipher",Base64.encodeToString(encrypted,Base64.NO_WRAP))
   .putString("ai_token_iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP))
   .remove("ai_client_token").commit()
 } catch(e:Exception){false}
 @Synchronized fun read(context:Context):String? = try {
  val p=context.getSharedPreferences("jarvis",Context.MODE_PRIVATE)
  val legacy=p.getString("ai_client_token",null)
  if(legacy!=null) {
   if(!save(context,legacy)) { p.edit().remove("ai_client_token").putBoolean("online_ai",false).commit(); null } else legacy
  } else {
   val cipher=Cipher.getInstance("AES/GCM/NoPadding")
   cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(p.getString("ai_token_iv",""),Base64.NO_WRAP)))
   String(cipher.doFinal(Base64.decode(p.getString("ai_token_cipher",""),Base64.NO_WRAP)),Charsets.UTF_8)
  }
 } catch(e:Exception){null}
 @Synchronized fun clear(context:Context) {
  context.getSharedPreferences("jarvis",Context.MODE_PRIVATE).edit().remove("ai_client_token").remove("ai_token_cipher").remove("ai_token_iv").commit()
  try { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) } } catch(e:Exception){}
 }
}
