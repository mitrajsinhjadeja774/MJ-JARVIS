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
