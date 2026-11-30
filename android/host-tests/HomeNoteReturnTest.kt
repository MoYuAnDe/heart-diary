package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.auth.MediaSession
import cn.heartdiary.m1.lab.sync.LabApi
import kotlinx.coroutines.runBlocking

/** Only storage/network boundaries are replaced; the complete NotesRepository is production code. */
private class NoteMemory:PageData,DisposableReadCache {
 val values=mutableMapOf<String,String>()
 override val api:LabApi get()=error("Home draft navigation must not send HTTP")
 override suspend fun pageSession(stamp:RequestStamp):MediaSession=error("No server session needed")
 override suspend fun applyUnauthorized(response:CapturedResponse,notice:String?,current:()->Boolean):Boolean=error("No remote response expected")
 override suspend fun readPageCache(stamp:RequestStamp,key:String)=values[key]
 override suspend fun writePageCache(stamp:RequestStamp,key:String,value:String,immutable:Boolean,current:()->Boolean,accept:(()->Boolean)?):Boolean {
  if(!current()||accept?.invoke()==false)return false
  values[key]=value;return true
 }
 override suspend fun pageDraftDeletion(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean):LocalDraftDeletion=error("No deletion expected")
 override suspend fun deletePageDraft(stamp:RequestStamp,key:String,id:String,shape:String,current:()->Boolean):Boolean=error("No deletion expected")
 override suspend fun preparePrivateFormSubmission(stamp:RequestStamp,key:String,slot:String):PrivateDraftSubmission?=error("Navigation must not submit")
 override suspend fun readDisposableCache(stamp:RequestStamp,key:String):String?=null
 override suspend fun writeDisposableCache(stamp:RequestStamp,key:String,value:String,keep:Int,current:()->Boolean):List<String> = error("No shared read expected")
 override suspend fun removeDisposableCache(stamp:RequestStamp,key:String,current:()->Boolean):String?=error("No shared read expected")
 override suspend fun dropAlbumCacheFamily(stamp:RequestStamp,prefix:String,current:()->Boolean){error("No shared read expected")}
}

private class NoteFixture(role:String="peng") {
 val memory=NoteMemory()
 var page=DiaryPage(PageStamp(RequestStamp(role,"test-device",1,"test-scope","test-dataset")),Screen.HOME,phase="READY")
 val access=PageAccess({it==page.stamp},{page},{page=it},{_,_->error("No removal expected")})
 val notes=NotesRepository(memory,access,PrivateReads(memory,memory,access.current),{_,_->error("No catalogs needed")},{error("No catalog rejection expected")})
 val stamp get()=checkNotNull(page.stamp)
 suspend fun enter(){notes.loadHome(stamp);check(notes.ownsHome(stamp))}
 suspend fun edit(text:String,sticker:String=""){val ticket=checkNotNull(notes.editVisible(stamp,text,sticker)){"Returned home must accept input"};notes.persistEdit(stamp,ticket)}
 suspend fun leave(){notes.flushPending(stamp);check(notes.state.value.leaving);page=page.copy(stamp=PageStamp(stamp.scope),screen=Screen.STORIES)}
 suspend fun returnHome(){page=page.copy(stamp=PageStamp(stamp.scope),screen=Screen.HOME);enter()}
}

fun main()=runBlocking {
 var passed=0
 suspend fun test(name:String,body:suspend ()->Unit){body();passed++;println("PASS $name")}
 test("returning with an empty original still accepts first input"){
  val f=NoteFixture();f.enter();val id=f.notes.state.value.id
  f.leave();f.returnHome();f.edit("first line")
  check(f.notes.state.value.id==id);check(f.notes.state.value.text=="first line")
 }
 test("both accounts keep text and sticker and can continue after navigation"){
  for(role in listOf("peng","ping")){
   val f=NoteFixture(role);f.enter();f.edit("  existing draft\nlast line  ","fixture-sticker")
   val before=f.notes.state.value;f.leave();f.returnHome()
   check(f.notes.state.value.text==before.text&&f.notes.state.value.stickerId==before.stickerId)
   check(f.notes.state.value.id==before.id);f.edit("continued",before.stickerId)
   check(f.notes.state.value.text=="continued")
  }
 }
 test("same-page refresh does not reopen a form being flushed for navigation"){
  val f=NoteFixture();f.enter();f.edit("keep this");f.notes.flushPending(f.stamp);f.enter()
  check(f.notes.state.value.leaving);check(f.notes.editVisible(f.stamp,text="late edit")==null)
  check(f.notes.state.value.text=="keep this")
 }
 test("returning keeps the exact frozen request and only unlocks explicit retry"){
  val f=NoteFixture();f.enter();f.edit("pending text")
  val frozen="synthetic immutable request";f.notes.state.value=f.notes.state.value.copy(phase="PENDING",frozen=frozen)
  f.leave();f.returnHome()
  check(!f.notes.state.value.leaving);check(f.notes.state.value.frozen==frozen&&f.notes.state.value.phase=="PENDING")
  check(f.notes.editVisible(f.stamp,text="must not rewrite pending send")==null)
 }
 test("returning across a day keeps the original and permits explicitly writing today"){
  val f=NoteFixture();f.enter();f.edit("old day")
  val old=f.notes.state.value.copy(businessDate="2026-01-01");f.notes.state.value=old
  f.notes.homeLoad.value=f.notes.homeLoad.value.copy(date="2026-01-01")
  f.leave();f.returnHome()
  check(f.notes.state.value.phase=="DAY_CHANGED"&&f.notes.state.value.text=="old day")
  check(f.notes.editVisible(f.stamp,text="must not redate")==null)
  f.notes.writeHomeToday(f.stamp);check(f.notes.state.value.id!=old.id);f.edit("today")
 }
 println("$passed home-note lifecycle checks passed")
}
