package cn.heartdiary.m1.lab.data

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.delay

/** Authority for one on-screen observation, never for delivery of an existing receipt.
 * The reader must be safe on the cache writer's thread; no Android View access there. */
internal class ReadVisibility(private val visibleNow:()->Boolean):AbstractCoroutineContextElement(Key) {
 companion object Key:CoroutineContext.Key<ReadVisibility>
 @Volatile private var active=true
 fun current()=active&&visibleNow()
 fun invalidate(){active=false}
}

/** Keep the existing five visibility samples, including a final check after the wait. */
internal suspend fun awaitReadVisibility(valid:()->Boolean,pause:suspend()->Unit={delay(100)}):Boolean {
 var stable=true
 repeat(5){if(!valid())stable=false;pause()}
 return stable&&valid()
}
