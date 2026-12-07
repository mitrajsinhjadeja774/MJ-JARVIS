package com.mj.jarvis

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs
import kotlin.math.sqrt

object VoiceQuality {
 fun issue(pcm:ShortArray):String? {
  if(pcm.size!=48000)return "Incomplete recording."
  val rms=sqrt(pcm.sumOf { it.toDouble()*it.toDouble() }/pcm.size)
  val clipped=pcm.count{abs(it.toInt())>=32000}.toDouble()/pcm.size
  val active=(0 until 150).count { frame ->
   val start=frame*320
   sqrt((start until start+320).sumOf { pcm[it].toDouble()*pcm[it].toDouble() }/320)>300
  }
  return when { rms<150 || active<15 -> "Too quiet. Speak clearly."; clipped>0.02 -> "Audio clipped. Move slightly away from microphone."; else -> null }
 }
}
class VoiceSampleStore(context:Context){
 private val dir=File(context.noBackupFilesDir,"voice_samples").apply{mkdirs()}
 private val alias="jarvis_voice_samples_v1"
 init { dir.listFiles()?.filter{it.extension=="pcm"}?.forEach{it.delete()} }
 private fun key():SecretKey{
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  (ks.getKey(alias,null) as? SecretKey)?.let{return it}
  return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
   init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
  }.generateKey()
 }
 private fun file(slot:Int)=File(dir,"sample_$slot.enc")
 fun has(slot:Int)=slot in 1..3 && file(slot).length()==96028L
 fun count()=(1..3).count{has(it)}
 @Synchronized fun save(slot:Int,pcm:ShortArray):Boolean{
  if(slot !in 1..3 || VoiceQuality.issue(pcm)!=null)return false
  val bytes=ByteBuffer.allocate(96000).order(ByteOrder.LITTLE_ENDIAN).apply{asShortBuffer().put(pcm)}.array()
  val temp=File(dir,"pending.enc")
  return try{
   val c=Cipher.getInstance("AES/GCM/NoPadding")
   c.init(Cipher.ENCRYPT_MODE,key())
   require(c.iv.size==12)
   c.updateAAD(byteArrayOf(slot.toByte()))
   temp.writeBytes(c.iv+c.doFinal(bytes))
   temp.renameTo(file(slot))
  }catch(e:Exception){false}finally{bytes.fill(0);temp.delete()}
 }
 @Synchronized fun read(slot:Int):ShortArray?{
  if(!has(slot))return null
  return try{
   val data=file(slot).readBytes()
   val c=Cipher.getInstance("AES/GCM/NoPadding")
   c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data.copyOfRange(0,12)))
   c.updateAAD(byteArrayOf(slot.toByte()))
   val bytes=c.doFinal(data,12,data.size-12)
   try{ShortArray(48000).also{ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)}}finally{bytes.fill(0)}
  }catch(e:Exception){null}
 }
 @Synchronized fun clear(){
  dir.listFiles()?.forEach{it.delete()}
  try{KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias)}}catch(e:Exception){}
 }
}
