package com.mj.jarvis
import android.app.Activity
import android.os.Bundle
import android.media.AudioRecord
import android.media.AudioFormat
import android.media.MediaRecorder
import android.widget.*
import android.content.Intent
import java.io.File
import java.io.DataOutputStream

class VoiceEnrollmentActivity:Activity(){
 private var recording=false
 @Volatile private var cancelled=false
 private lateinit var status:TextView
 private lateinit var record:Button
 private lateinit var erase:Button
 private lateinit var consent:CheckBox
 private fun folder()=File(noBackupFilesDir,"voice_samples").apply{mkdirs()}
 private fun count()=(1..3).count{File(folder(),"sample_$it.pcm").length()==96000L}
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  stopService(Intent(this,JarvisListeningService::class.java))
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(32,32,32,32)}
  status=TextView(this).apply{text="Local voice samples: "+count()+"/3. No verification model installed."}
  root.addView(status)
  consent=CheckBox(this).apply{text="I consent to recording and storing my voice locally. Samples are not uploaded. I can delete them."}
  root.addView(consent)
  record=Button(this).apply{text="RECORD 3 SECOND SAMPLE";setOnClickListener{capture()}}
  root.addView(record)
  erase=Button(this).apply{text="DELETE ALL VOICE SAMPLES";setOnClickListener{folder().listFiles()?.forEach{it.delete()};status.text="Samples deleted."}}
  root.addView(erase)
  setContentView(root)
 }
 private fun capture(){
  if(recording || !consent.isChecked){status.text="Consent required.";return}
  if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),1);return}
  val slot=(1..3).firstOrNull{File(folder(),"sample_$it.pcm").length()!=96000L} ?: run{status.text="Three samples saved. Verification not available yet.";return}
  recording=true;cancelled=false;record.isEnabled=false;erase.isEnabled=false
  status.text="Recording now: say Hey Jarvis naturally."
  Thread{
   var audio:AudioRecord?=null
   val pcm=ShortArray(48000)
   var saved=false
   val temp=File(folder(),"pending.pcm")
   try{
    val min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
    require(min>0)
    val a=AudioRecord(MediaRecorder.AudioSource.MIC,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,maxOf(min,4096))
    audio=a
    require(a.state==AudioRecord.STATE_INITIALIZED)
    a.startRecording()
    var offset=0
    while(offset<pcm.size && !cancelled){
     val n=a.read(pcm,offset,minOf(1024,pcm.size-offset))
     if(n<=0)break
     offset+=n
    }
    if(offset==pcm.size && !cancelled){
     DataOutputStream(temp.outputStream().buffered()).use{out->pcm.forEach{out.writeByte(it.toInt() and 255);out.writeByte((it.toInt() shr 8) and 255)}}
     synchronized(this){if(!cancelled)saved=temp.renameTo(File(folder(),"sample_$slot.pcm"))}
    }
   }catch(e:Exception){}finally{
    try{audio?.stop()}catch(e:Exception){}
    audio?.release();pcm.fill(0);temp.delete()
    runOnUiThread{recording=false;if(!isDestroyed){record.isEnabled=true;erase.isEnabled=true;status.text=if(saved)"Saved locally: "+count()+"/3. Verification pending." else "Recording cancelled or unavailable."}}
   }
  }.start()
 }
 override fun onStop(){synchronized(this){cancelled=true};super.onStop()}
}
