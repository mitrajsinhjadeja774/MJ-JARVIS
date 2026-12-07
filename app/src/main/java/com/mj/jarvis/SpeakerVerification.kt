package com.mj.jarvis

/** Local model contract. No model is bundled; never treat speech text as identity. */
interface SpeakerModel {
 val modelId:String
 fun embedding(pcm:ShortArray, sampleRate:Int):FloatArray?
 fun matches(enrolled:List<FloatArray>, candidate:FloatArray):Boolean
}
class SpeakerEnrollment(private val model:SpeakerModel?) {
 private val samples=mutableListOf<FloatArray>()
 val available:Boolean get()=model!=null
 val count:Int get()=samples.size
 fun add(pcm:ShortArray, sampleRate:Int):Boolean {
  if(model==null || sampleRate!=16000 || pcm.size !in 16000..160000 || samples.size>=3) return false
  val vector=model.embedding(pcm,sampleRate) ?: return false
  if(vector.isEmpty() || vector.any { !it.isFinite() } || samples.any { it.size!=vector.size }) return false
  samples.add(vector.copyOf())
  return true
 }
 fun verify(pcm:ShortArray,sampleRate:Int):Boolean {
  if(model==null || samples.size!=3 || sampleRate!=16000 || pcm.size !in 16000..160000) return false
  val vector=model.embedding(pcm,sampleRate) ?: return false
  if(vector.size!=samples.first().size || vector.any { !it.isFinite() }) return false
  return model.matches(samples.map { it.copyOf() },vector)
 }
 fun clear(){samples.forEach { it.fill(0f) };samples.clear()}
}

/** Loads enrolled samples into a supplied local model; absence or errors fail closed. */
object SpeakerModelIntegration {
 fun enroll(store:VoiceSampleStore,model:SpeakerModel?):SpeakerEnrollment? {
  if(model==null)return null
  val enrollment=SpeakerEnrollment(model)
  return try {
   for(slot in 1..3){
    val pcm=store.read(slot) ?: run{enrollment.clear();return null}
    try{if(!enrollment.add(pcm,16000)){enrollment.clear();return null}}finally{pcm.fill(0)}
   }
   enrollment
  }catch(e:Exception){enrollment.clear();null}
 }
}
