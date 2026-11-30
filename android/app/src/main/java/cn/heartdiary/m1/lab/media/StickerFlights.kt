package cn.heartdiary.m1.lab.media

import kotlinx.coroutines.*

/** The work belongs to the scope, each caller owns only its own subscription. */
internal class StickerFlights<K>(private val scope:CoroutineScope){
 private class Flight(val work:Deferred<Unit>,var users:Int=1,val idle:CompletableDeferred<Unit> = CompletableDeferred())
 private val active=mutableMapOf<K,Flight>()

 @Volatile private var closed=false
 fun keys():Set<K> = synchronized(active){active.keys.toSet()}
 fun idle(key:K):Deferred<Unit>?=synchronized(active){active[key]?.idle}
 fun idle():List<Deferred<Unit>> = synchronized(active){active.values.map{it.idle}}
 fun cancel(){synchronized(active){closed=true;active.values.forEach{it.work.cancel()}}}
 private fun remove(key:K,flight:Flight){if(active.remove(key,flight))flight.idle.complete(Unit)}

 suspend fun <R> use(key:K,load:suspend ()->Unit,onJoined:()->Unit={},consume:suspend ()->R):R {
  while(true){
   currentCoroutineContext().ensureActive()
   val flight=synchronized(active){
    check(!closed){"STICKER_SCOPE_CLOSED"}
    active[key]?.also{if(it.users>0)it.users++} ?: Flight(scope.async(start=CoroutineStart.LAZY){load()}).also{f->
     active[key]=f
     f.work.invokeOnCompletion{synchronized(active){if(f.users==0)remove(key,f)}}
    }
   }
   // A cancelled last reader may still be unwinding blocked IO. Wait for its cleanup
   // before assigning a new writer to this path.
   if(synchronized(active){flight.users==0}){flight.work.join();continue}
   try{onJoined();flight.work.await();return consume()}
   finally{synchronized(active){
    if(--flight.users==0){
     if(flight.work.isCompleted)remove(key,flight) else flight.work.cancel()
    }
   }}
  }
 }
}
