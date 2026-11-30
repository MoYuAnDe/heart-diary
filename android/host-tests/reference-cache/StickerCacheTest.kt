package cn.heartdiary.m1.lab.media

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*

fun main() = runBlocking {
 val temp=Files.createTempDirectory("sticker-cache-test").toFile()
 val a="a".repeat(64); val b="b".repeat(64)
 fun fill(dir:File,bytes:Int,complete:Boolean=true){
  check(dir.mkdirs());File(dir,"original.enc").writeBytes(ByteArray(bytes))
  if(complete)File(dir,"meta.enc").writeText("encrypted-fixture")
 }
 try {
  val root=File(temp,"sticker-cache")
  val disk=StickerCacheLayout(root,scopeBytes=150,rootBytes=260,scopeCount=2)
  val live=disk.objectDir("peng",a,"1".repeat(64))
  val old=disk.objectDir("peng",a,"2".repeat(64))
  val dead=disk.objectDir("peng",b,"3".repeat(64))
  val orphan=disk.objectDir("ping",b,"4".repeat(64))
  val other=disk.objectDir("ping",b,"5".repeat(64))
  val new=disk.objectDir("peng",a,"6".repeat(64))
  val draft=File(temp,"drafts/peng/keep");check(draft.parentFile!!.mkdirs());draft.writeText("unsent")
  fill(live,52);fill(old,52);fill(dead,25);fill(orphan,25,false);fill(other,52)
  check(live.setLastModified(11_000));check(old.setLastModified(10_000));check(other.setLastModified(12_000))
  disk.reconcile("peng",a,setOf(live))
  check(!dead.exists()&&!orphan.exists()&&other.isDirectory&&live.isDirectory&&old.isDirectory)
  val pending=disk.objectDir("ping",b,"7".repeat(64))
  // Actual committed bytes are 69 each. The reservation and held lease both count.
  disk.makeRoom(new,68,mapOf(pending to 50L),setOf(live))
  check(!old.exists()&&live.exists()&&other.exists()&&draft.readText()=="unsent")
  fill(new,51)
  val another=disk.objectDir("peng",a,"8".repeat(64))
  check(runCatching{disk.makeRoom(another,68,emptyMap(),setOf(live,new))}.isFailure)
  check(live.exists()&&new.exists())
  // Reopening with no in-memory index preserves published data.
  StickerCacheLayout(root).reconcile("peng",a,emptySet())
  check(live.exists()&&new.exists())
  check(runCatching{disk.objectDir("../drafts",a,"9".repeat(64))}.isFailure)
  println("PASS file layout, bounds, leases, new scope/orphan reconciliation and restart")

  val flights=StickerFlights<String>(CoroutineScope(SupervisorJob()+Dispatchers.Default))
  val entered=CompletableDeferred<Unit>();val both=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
  val calls=java.util.concurrent.atomic.AtomicInteger()
  val first=launch{flights.use("same",{calls.incrementAndGet();entered.complete(Unit);release.await()}){}}
  entered.await()
  val second=async(start=CoroutineStart.UNDISPATCHED){flights.use("same",{error("download replayed")},onJoined={both.complete(Unit)}){"published"}}
  both.await();first.cancelAndJoin();release.complete(Unit)
  check(second.await()=="published"&&calls.get()==1)
  val started=CompletableDeferred<Unit>();val stopped=CompletableDeferred<Unit>()
  val only=launch{flights.use("excluded",{try{started.complete(Unit);awaitCancellation()}finally{stopped.complete(Unit)}}){}}
  started.await();only.cancelAndJoin();withTimeout(2000){stopped.await()}
  println("PASS shared download survives one subscriber; last subscriber cancels")
 } finally {check(temp.deleteRecursively())}
}
