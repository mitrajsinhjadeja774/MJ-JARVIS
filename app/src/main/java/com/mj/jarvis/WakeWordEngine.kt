package com.mj.jarvis
/** Future streaming detector; no acoustic model is bundled. */
interface WakeWordEngine : AutoCloseable {
 val sampleRate:Int
 val frameSamples:Int
 fun reset()
 fun detect(frame:ShortArray):Boolean
 override fun close()
}
object WakeWordEngineFactory {
 fun create():WakeWordEngine? = null
}

/** Validates model frame contract before passing audio; no microphone ownership here. */
class WakeWordSession(private val engine:WakeWordEngine):AutoCloseable {
 init { require(engine.sampleRate==16000 && engine.frameSamples in 80..16000) }
 private var closed=false
 @Synchronized fun accept(frame:ShortArray):Boolean {
  if(closed || frame.size!=engine.frameSamples)return false
  return try{engine.detect(frame)}catch(e:Exception){false}
 }
 @Synchronized override fun close(){if(!closed){closed=true;engine.close()}}
}
