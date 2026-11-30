package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.media.MediaFiles
import cn.heartdiary.m1.lab.sync.LabApi
import kotlinx.coroutines.*
import org.json.JSONObject

/** Production repository; only encrypted IO is replaced with a controllable memory boundary. */
private class ProfileMemory:PageData {
 val values=mutableMapOf<String,String>()
 var entered:CompletableDeferred<Unit>?=null
 var release:CompletableDeferred<Unit>?=null
 var fail=false
 var sessionRequests=0
 var sessionEntered:CompletableDeferred<Unit>?=null
 var sessionRelease:CompletableDeferred<Unit>?=null
 val attemptedValues=mutableListOf<String>()
 override val api:LabApi get()=error("Local typing must not send HTTP")
 override suspend fun pageSession(stamp:RequestStamp):MediaSession{sessionRequests++;sessionEntered?.complete(Unit);sessionRelease?.await();error("Synthetic offline session boundary")}
 override suspend fun applyUnauthorized(response:CapturedResponse,notice:String?,current:()->Boolean):Boolean=error("No response expected")
 override suspend fun readPageCache(stamp:RequestStamp,key:String)=values[key]
 override suspend fun writePageCache(stamp:RequestStamp,key:String,value:String,immutable:Boolean,current:()->Boolean,accept:(()->Boolean)?):Boolean {
  attemptedValues.add(value)
  entered?.complete(Unit);release?.await()
  if(fail)throw java.io.IOException("synthetic disk unavailable")
  if(!current()||accept?.invoke()==false)return false
  values[key]=value;return true
 }
 override suspend fun pageDraftDeletion(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean):LocalDraftDeletion=error("No delete expected")
 override suspend fun deletePageDraft(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean):Boolean=error("No delete expected")
 override suspend fun preparePrivateFormSubmission(stamp:RequestStamp,key:String,slot:String):PrivateDraftSubmission?=error("Typing must not submit")
}

private class ProfileFixture {
 val memory=ProfileMemory()
 var page=DiaryPage(PageStamp(RequestStamp("peng","test-device",1,"test-scope","test-dataset")),Screen.PROFILE,phase="READY")
 val access=PageAccess({it==page.stamp},{page},{page=it},{_,_->error("No removal expected")})
 // No avatar action is tested, and the production repository never touches this boundary for text.
 private val media=sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").let{it.isAccessible=true;it.get(null) as sun.misc.Unsafe}.allocateInstance(MediaFiles::class.java) as MediaFiles
 val repo=CoupleRepository(memory,media,access)
 val stamp get()=checkNotNull(page.stamp)
 suspend fun enter(){repo.load(stamp,"peng",JSONObject().put("name","old name").put("revision",1))}
}

fun main()=runBlocking {
 var passed=0
 suspend fun test(name:String,body:suspend ()->Unit){body();passed++;println("PASS $name")}
 test("visible profile input survives slow storage without reverting the text field"){
 val f=ProfileFixture();f.enter()
 f.memory.entered=CompletableDeferred();f.memory.release=CompletableDeferred()
 val writing=async(start=CoroutineStart.UNDISPATCHED){f.repo.edit(f.stamp,name="last input")}
 f.memory.entered!!.await()
 try{check(f.repo.state.value.name=="last input"){"Visible profile input must update before a delayed cache commit"}}
 finally{f.memory.release!!.complete(Unit);writing.await()}
 }
 test("navigation waits for the final profile input and reopening restores it"){
  val f=ProfileFixture();f.enter();val p=f.stamp
  f.memory.entered=CompletableDeferred();f.memory.release=CompletableDeferred()
  val first=async(start=CoroutineStart.UNDISPATCHED){f.repo.edit(p,name="first")}
  f.memory.entered!!.await()
  val last=checkNotNull(f.repo.editVisible(p,name="final name"))
  val leaving=async(start=CoroutineStart.UNDISPATCHED){f.repo.flushPending(p);f.page=f.page.copy(stamp=PageStamp(p.scope),screen=Screen.OURS)}
  check(!leaving.isCompleted&&f.page.screen==Screen.PROFILE)
  check(f.repo.editVisible(p,name="too late")==null)
  f.memory.release!!.complete(Unit);first.await();leaving.await()
  check(f.memory.values.values.single().let{JSONObject(it).getString("name")}=="final name")
  check(runCatching{f.repo.persistEdit(p,last)}.isFailure)
  f.page=f.page.copy(stamp=PageStamp(p.scope),screen=Screen.PROFILE);f.enter()
  check(f.repo.state.value.name=="final name"&&!f.repo.state.value.pending&&!f.repo.state.value.leaving)
 }
 test("failed final write keeps visible profile input editable and retry persists it"){
  val f=ProfileFixture();f.enter();f.memory.fail=true
  check(runCatching{f.repo.edit(f.stamp,name="retained input")}.isFailure)
  check(runCatching{f.repo.flushPending(f.stamp)}.isFailure)
  check(f.repo.state.value.name=="retained input"&&f.repo.state.value.pending&&!f.repo.state.value.leaving)
  f.memory.fail=false;f.repo.flushPending(f.stamp)
  check(JSONObject(f.memory.values.values.single()).getString("name")=="retained input")
 }
 test("an old profile page cannot write into the next identity"){
  val f=ProfileFixture();f.enter();val old=f.stamp
  f.memory.entered=CompletableDeferred();f.memory.release=CompletableDeferred()
  val oldWrite=async(start=CoroutineStart.UNDISPATCHED){runCatching{f.repo.edit(old,name="old scope")}}
  f.memory.entered!!.await();f.page=f.page.copy(stamp=PageStamp(old.scope.copy(accountKey="ping",scopeNonce="other-scope")))
  f.memory.release!!.complete(Unit);check(oldWrite.await().isFailure)
  check(f.memory.values.isEmpty());check(f.repo.editVisible(old,name="late input")==null)
 }
 test("frozen profile operations remain immutable and pending input cannot be submitted"){
  val f=ProfileFixture();f.enter();val frozen="immutable request"
  f.repo.state.value=f.repo.state.value.copy(frozen=frozen,phase="PENDING")
  check(f.repo.editVisible(f.stamp,name="must not change")==null);f.repo.flushPending(f.stamp)
  check(f.repo.state.value.frozen==frozen)
  f.repo.state.value=f.repo.state.value.copy(frozen=null,phase="EDIT",leaving=false)
  f.repo.editVisible(f.stamp,name="pending")
  check(runCatching{f.repo.submit(f.stamp)}.exceptionOrNull()?.message=="VISIBLE_PROFILE_FIELDS_NOT_PERSISTED")
 }
 test("the first profile freeze blocks new input before its delayed cache write completes"){
  val f=ProfileFixture();f.enter();val p=f.stamp
  f.memory.entered=CompletableDeferred();f.memory.release=CompletableDeferred()
  val submitting=async(start=CoroutineStart.UNDISPATCHED){f.repo.submit(p)}
  f.memory.entered!!.await()
  try{
   check(f.repo.editVisible(p,name="must not be lost")==null){"Input must be guarded before the first frozen cache write completes"}
   check(f.repo.state.value.name=="old name"&&f.repo.state.value.frozen!=null)
   check(f.memory.sessionRequests==0)
  }finally{f.memory.release!!.complete(Unit);submitting.await()}
  check(f.repo.state.value.name=="old name")
 }
 test("a failed initial freeze retains its exact request and explicit retry persists it before any send"){
  val f=ProfileFixture();f.enter();f.memory.fail=true
  check(runCatching{f.repo.submit(f.stamp)}.isFailure)
  val frozen=checkNotNull(f.repo.state.value.frozen){"Failed local freeze must retain the confirmed original request"}
  check(f.repo.state.value.pending&&f.repo.state.value.phase=="PENDING"&&f.repo.state.value.name=="old name")
  check(f.memory.sessionRequests==0&&f.memory.values.isEmpty())
  check(f.repo.editVisible(f.stamp,name="rewrite confirmed request")==null)
  check(runCatching{f.repo.flushPending(f.stamp)}.isFailure)
  check(!f.repo.state.value.leaving&&f.repo.state.value.frozen==frozen)
  f.memory.fail=false;f.repo.submit(f.stamp)
  check(f.memory.sessionRequests==1&&!f.repo.state.value.pending)
  check(f.repo.state.value.frozen==frozen&&JSONObject(f.memory.values.values.single()).getString("frozen")==frozen)
  check(f.memory.attemptedValues.map{JSONObject(it).getString("frozen")}.toSet()==setOf(frozen))
 }
 test("avatar selection guards input before requesting its session and restores editing after failure"){
  val f=ProfileFixture();f.enter();val p=f.stamp
  f.memory.sessionEntered=CompletableDeferred();f.memory.sessionRelease=CompletableDeferred()
  val choosing=async(start=CoroutineStart.UNDISPATCHED){runCatching{f.repo.choose(p,android.net.Uri())}}
  f.memory.sessionEntered!!.await()
  try{
   check(f.repo.editVisible(p,name="must not be overwritten")==null){"Avatar selection must guard visible input before waiting for its session"}
   check(f.repo.state.value.name=="old name"&&f.repo.state.value.leaving)
  }finally{f.memory.sessionRelease!!.complete(Unit);check(choosing.await().isFailure)}
  check(!f.repo.state.value.leaving&&f.repo.state.value.name=="old name")
  f.repo.edit(p,name="after failure")
  check(f.repo.state.value.name=="after failure"&&!f.repo.state.value.pending)
 }
 println("$passed profile durability checks passed")
}
