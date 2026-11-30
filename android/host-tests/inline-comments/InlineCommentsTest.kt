package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.sync.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private class Fixture(screen:Screen=Screen.STORIES) {
 val p=PageStamp()
 var current=p
 var page=HostPage(screen=screen)
 val data=HostData()
 val access=PageAccess({it==current},{page},{page=it})
 val repository=CommentsRepository(data,access,PrivateReads(data,data,access.current),{_,_->},{})
 init { data.api.handler={r->if(r.method=="GET"&&r.path.endsWith("/comments"))ApiReply(200,JSONObject().put("entryId",r.path.split('/')[4]).put("comments",JSONArray()))else ApiReply(404,JSONObject().put("code","NOT_FOUND"))} }
 suspend fun session(id:String)=repository.inline(p,id){true}.also{it.loadDetail(p)}
 fun saved()=data.drafts.values.singleOrNull()?.let(::JSONObject)?:JSONObject()
}
private suspend fun edited(f:Fixture,session:CommentsRepository,text:String){val sequence=checkNotNull(session.editVisible(f.p,text=text));session.persistEdit(f.p,sequence)}
private fun ack(body:String,entry:String?=null):ApiReply {val request=JSONObject(body);val payload=request.getJSONObject("payload");return ApiReply(200,JSONObject().put("status",200).put("result",JSONObject().put("kind","entry_comment").put("id",payload.optString("commentId","existing")).put("entryId",entry?:payload.getString("entryId")).put("revision",request.optLong("expectedRevision")+1)))}

private suspend fun restored(f:Fixture,phase:String="IDENTITY_CHANGED",problem:String?=null,device:String=f.p.scope.deviceId):String {
 val wire=JSONObject().put("operationId","original-comment-operation").put("deviceId",device)
  .put("datasetEpoch",f.p.scope.datasetEpoch).put("expectedRevision",1)
  .put("payload",JSONObject().put("entryId","entry-a").put("content","kept local"))
 val form=JSONObject().put("id","existing").put("entryId","entry-a").put("text","kept local")
  .put("stickerId","sticker-test").put("moodOptionId","mood-test").put("revision",1)
  .put("frozen",wire.toString()).put("method","PUT").put("phase",phase).put("problem",problem?:JSONObject.NULL)
 f.page=f.page.copy(id="existing")
 val key="comments-forms|${f.p.scope.datasetEpoch}|${f.p.scope.deviceId}"
 f.data.writePageCache(f.p.scope,key,JSONObject().put("existing",form).toString())
 f.repository.load(f.p,"existing")
 return wire.toString()
}

fun main()=runBlocking {
 var passed=0
 suspend fun test(name:String,body:suspend()->Unit){body();passed++;println("PASS $name")}
 test("each visible story has its own scoped form") {
  val f=Fixture();val a=f.session("entry-a");val b=f.session("entry-b")
  check(a!==b&&a.state.value.entryId=="entry-a"&&b.state.value.entryId=="entry-b"){"Inline entry scopes must not share the DETAIL form"}
  edited(f,a,"synthetic a");edited(f,b,"synthetic b");check(f.saved().getJSONObject(a.state.value.id).getString("text")=="synthetic a");check(f.saved().getJSONObject(b.state.value.id).getString("text")=="synthetic b")
 }
 test("home uses the same real parent-specific contract") {
  val f=Fixture(Screen.HOME);val a=f.session("entry-a");edited(f,a,"home draft");check(f.saved().getJSONObject(a.state.value.id).getString("entryId")=="entry-a")
 }
 test("two simultaneous forms serialize whole-map draft writes") {
  val f=Fixture();val a=f.session("entry-a");val b=f.session("entry-b");val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();var blocked=true
  f.data.writeGate={if(blocked){blocked=false;entered.complete(Unit);release.await()}}
  coroutineScope {val one=launch {edited(f,a,"one")};entered.await();val two=launch {edited(f,b,"two")};yield();release.complete(Unit);joinAll(one,two)}
  check(f.saved().getJSONObject(a.state.value.id).getString("text")=="one"&&f.saved().getJSONObject(b.state.value.id).getString("text")=="two")
 }
 test("page flush persists every latest visible draft before leaving") {
  val f=Fixture();val a=f.session("entry-a");val b=f.session("entry-b");a.editVisible(f.p,text="last a");b.editVisible(f.p,text="last b");f.repository.flushPending(f.p)
  check(!a.state.value.pending&&!b.state.value.pending&&a.state.value.leaving&&b.state.value.leaving);check(f.saved().keys().asSequence().count()==2)
  f.repository.cancelLeaving(f.p);check(!a.state.value.leaving&&!b.state.value.leaving)
 }
 test("failed flush keeps every form editable and blocks navigation") {
  val f=Fixture();val a=f.session("entry-a");val b=f.session("entry-b");a.editVisible(f.p,text="unsaved a");b.editVisible(f.p,text="unsaved b");f.data.writeFails=true
  check(runCatching{f.repository.flushPending(f.p)}.isFailure);check(a.state.value.text=="unsaved a"&&b.state.value.text=="unsaved b"&&!a.state.value.leaving&&!b.state.value.leaving)
 }
 test("stale page and account callbacks cannot edit or deliver") {
  val f=Fixture();val a=f.session("entry-a");edited(f,a,"kept");f.current=f.p.copy(scope=f.p.scope.copy(accountKey="ping"),nonce="new-page")
  check(a.editVisible(f.p,text="bad")==null);val before=f.data.api.calls.size;check(runCatching{a.submitDetail(f.p,a.state.value.id)}.isSuccess);check(f.data.api.calls.size==before&&a.state.value.text=="kept")
 }
 test("unavailable parent does not become an empty successful list") {
  val f=Fixture();val a=f.session("entry-a");f.data.api.handler={ApiReply(403,JSONObject())};a.loadDetail(f.p,true);check(a.detail.value.phase=="UNAVAILABLE"&&a.detail.value.rows.isEmpty())
 }
 test("uncertain send retries identical frozen operation and clears only on receipt") {
  val f=Fixture();val a=f.session("entry-a");edited(f,a,"retry me");val id=a.state.value.id;var attempts=0;val bodies=mutableListOf<String>()
  f.data.api.handler={r->if(r.method=="POST"){bodies+=checkNotNull(r.body);attempts++;if(attempts==1)throw java.io.IOException("synthetic disconnect");ack(r.body)}else ApiReply(200,JSONObject().put("entryId","entry-a").put("comments",JSONArray()))}
  a.submitDetail(f.p,id);check(a.state.value.phase=="PENDING"&&a.state.value.id==id&&a.state.value.text=="retry me");a.submitDetail(f.p,id)
  check(bodies.size==2&&bodies[0]==bodies[1]&&a.state.value.id!=id&&a.state.value.text.isEmpty()&&!f.saved().has(id))
 }
 test("wrong-parent receipt cannot retire the originating draft") {
  val f=Fixture();val a=f.session("entry-a");edited(f,a,"keep this");val id=a.state.value.id;f.data.api.handler={ack(checkNotNull(it.body),"entry-b")};a.submitDetail(f.p,id)
  check(a.state.value.id==id&&a.state.value.phase=="PENDING"&&f.saved().has(id))
 }
 test("only the authenticated author with server permission can edit a row") {
  val f=Fixture();val a=f.session("entry-a");val row=JSONObject().put("id","existing").put("entryId","entry-a").put("role","ping").put("revision",1).put("content","partner").put("canEdit",true).put("canDelete",true)
  f.data.api.handler={ApiReply(200,JSONObject().put("entryId","entry-a").put("comments",JSONArray().put(row)))};a.loadDetail(f.p,true)
  check(runCatching{a.openDetailAction(f.p,"existing")}.isFailure&&a.detail.value.action==null)
  row.put("role","peng").put("canEdit",false);check(runCatching{a.openDetailAction(f.p,"existing")}.isFailure&&a.detail.value.action==null)
 }
 test("offscreen form remains flushable and rebuilding sessions preserves its draft") {
  val f=Fixture();var visible=true;val a=f.repository.inline(f.p,"entry-a"){visible};a.loadDetail(f.p);a.editVisible(f.p,text="offscreen draft");visible=false
  check(a.state.value.pending);f.repository.flushPending(f.p);check(f.saved().getJSONObject(a.state.value.id).getString("text")=="offscreen draft")
  f.repository.clearInline();visible=true;val restored=f.session("entry-a")
  check(restored!==a&&restored.state.value.id==a.state.value.id&&restored.state.value.text=="offscreen draft")
 }
 test("a mood-only draft survives rebuilding the reading page") {
  val f=Fixture();val a=f.session("entry-a");val n=checkNotNull(a.editVisible(f.p,moodOptionId="mood-test"));a.persistEdit(f.p,n);f.repository.clearInline()
  val b=f.session("entry-a");check(b.state.value.moodOptionId=="mood-test"&&!b.valid(b.state.value))
 }
 test("confirmed deletion cannot resurrect stale cached comments when refresh fails") {
  val f=Fixture();val a=f.session("entry-a");val row=JSONObject().put("id","existing").put("entryId","entry-a").put("role","peng").put("revision",1).put("content","synthetic comment").put("canEdit",true).put("canDelete",true)
  f.data.api.handler={ApiReply(200,JSONObject().put("entryId","entry-a").put("comments",JSONArray().put(row)))};a.loadDetail(f.p,true);a.openDetailAction(f.p,"existing",true)
  f.data.api.handler={r->if(r.method=="DELETE")ack(checkNotNull(r.body))else throw java.io.IOException("synthetic offline refresh")}
  a.submitDetailAction(f.p,"existing",true);check(a.detail.value.rows.isEmpty()&&a.detail.value.phase=="FAILED"&&a.detail.value.action==null)
 }
 test("inline edit confirms its own row and restores the independent unsent composer") {
  val f=Fixture();val a=f.session("entry-a");edited(f,a,"separate unsent composer");val composerId=a.state.value.id
  val row=JSONObject().put("id","existing").put("entryId","entry-a").put("role","peng").put("revision",1).put("content","before").put("canEdit",true).put("canDelete",true)
  f.data.api.handler={ApiReply(200,JSONObject().put("entryId","entry-a").put("comments",JSONArray().put(row)))};a.loadDetail(f.p,true);a.openDetailAction(f.p,"existing");edited(f,a,"after")
  f.data.api.handler={r->if(r.method=="PUT"){row.put("content","after").put("revision",2);ack(checkNotNull(r.body))}else ApiReply(200,JSONObject().put("entryId","entry-a").put("comments",JSONArray().put(row)))}
  a.submitDetailAction(f.p,"existing");check(a.detail.value.action==null&&a.detail.value.rows.single().getString("content")=="after")
  check(a.state.value.id==composerId&&a.state.value.text=="separate unsent composer"&&f.saved().has(composerId)&&!f.saved().has("existing"))
 }
 test("late receipt after account switch cannot retire the original frozen draft") {
  val f=Fixture();val a=f.session("entry-a");edited(f,a,"in flight");val id=a.state.value.id;val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
  f.data.api.handler={r->entered.complete(Unit);release.await();ack(checkNotNull(r.body))}
  coroutineScope{val send=launch{a.submitDetail(f.p,id)};entered.await();f.current=f.p.copy(scope=f.p.scope.copy(accountKey="ping"),nonce="new-account");release.complete(Unit);send.join()}
  check(a.state.value.id==id&&a.state.value.frozen!=null&&f.saved().has(id)&&!f.saved().getJSONObject(id).isNull("frozen"))
 }
 test("detail route keeps its original scoped inline composer") {
  val f=Fixture(Screen.DETAIL);f.page=f.page.copy(id="entry-a");f.repository.loadDetail(f.p);edited(f,f.repository,"detail still works");check(f.repository.state.value.entryId=="entry-a")
 }
 test("legacy changed-phase draft looks up its original receipt before retrying") {
  val f=Fixture(Screen.COMMENT_EDITOR);val wire=restored(f)
  f.data.api.handler={r->check(r.method=="GET"&&r.path=="/api/v1/operations/original-comment-operation");ack(wire)}
  f.repository.verifyOriginal(f.p)
  check(f.repository.state.value.phase=="SAVED"&&!f.saved().has("existing"))
 }
 test("absent receipt allows the same request and never changes its operation id") {
  val f=Fixture(Screen.COMMENT_EDITOR);val wire=restored(f)
  f.data.api.handler={r->when(r.path){
   "/api/v1/operations/original-comment-operation"->ApiReply(404,JSONObject().put("code","NOT_FOUND"))
   "/api/v2/entries/entry-a"->ApiReply(200,JSONObject().put("id","entry-a"))
   else->if(r.method=="PUT"){check(r.body==wire);ack(wire)}else ApiReply(200,JSONObject().put("id","existing").put("entryId","entry-a").put("role","peng").put("revision",1).put("canEdit",true))
  }}
  f.repository.verifyOriginal(f.p)
  check(f.repository.state.value.phase=="PENDING"&&f.repository.state.value.frozen==wire&&f.saved().has("existing"))
  f.repository.submit(f.p,expectedId="existing")
  check(f.repository.state.value.phase=="SAVED")
 }
 test("an old device and authoritative dataset rejection keep the original protected") {
  for(mismatched in listOf(true,false)){
   val f=Fixture(Screen.COMMENT_EDITOR)
   val wire=restored(f,problem=if(mismatched)null else "DATASET_CHANGED",device=if(mismatched)"old-device" else f.p.scope.deviceId)
   f.data.api.handler={r->check(r.method=="GET"&&r.path.startsWith("/api/v1/operations/"));ApiReply(404,JSONObject().put("code","NOT_FOUND"))}
   f.repository.verifyOriginal(f.p)
   check(f.repository.state.value.phase=="IDENTITY_CHANGED"&&f.repository.state.value.frozen==wire&&f.saved().has("existing"))
   check(!mismatched||f.data.api.calls.isEmpty())
  }
 }
 test("confirmed conflict keeps local text and references and only an explicit edit creates a rebased operation") {
  val f=Fixture(Screen.COMMENT_EDITOR);val original=restored(f,phase="CONFLICT",problem="REVISION_CONFLICT")
  val remote=JSONObject().put("id","existing").put("entryId","entry-a").put("role","peng").put("revision",2)
   .put("content","remote version").put("canEdit",true)
  f.data.api.handler={r->when {
   r.path.startsWith("/api/v1/operations/")->ApiReply(404,JSONObject().put("code","NOT_FOUND"))
   r.path=="/api/v2/entries/entry-a"->ApiReply(200,JSONObject().put("id","entry-a"))
   r.method=="GET"->ApiReply(200,remote)
   else->{val command=JSONObject(checkNotNull(r.body));check(command.getLong("expectedRevision")==2L)
    check(command.getString("operationId")!=JSONObject(original).getString("operationId"))
    val payload=command.getJSONObject("payload");check(payload.getString("content")=="kept local")
    check(payload.getString("stickerId")=="sticker-test"&&payload.getString("moodOptionId")=="mood-test");ack(r.body)}
  }}
  f.repository.verifyOriginal(f.p)
  check(f.repository.state.value.checked&&f.repository.state.value.frozen==original&&f.repository.state.value.remote===remote)
  check(f.repository.review(f.p,remote)&&f.repository.state.value.phase=="EDIT"&&f.repository.state.value.frozen==null)
  f.repository.submit(f.p,expectedId="existing")
  check(f.repository.state.value.phase=="SAVED")
 }
 test("using the reviewed server copy removes only the local draft without submitting a write") {
  val f=Fixture(Screen.COMMENT_EDITOR);restored(f)
  val remote=JSONObject().put("id","existing").put("entryId","entry-a").put("role","peng").put("revision",2)
   .put("content","server copy").put("canEdit",true)
  f.data.api.handler={r->check(r.method=="GET");when {
   r.path.startsWith("/api/v1/operations/")->ApiReply(404,JSONObject().put("code","NOT_FOUND"))
   r.path=="/api/v2/entries/entry-a"->ApiReply(200,JSONObject().put("id","entry-a"))
   else->ApiReply(200,remote)
  }}
  f.repository.verifyOriginal(f.p)
  check(f.repository.review(f.p,remote,useServer=true)&&!f.saved().has("existing")&&f.repository.state.value.text=="server copy")
 }
 test("operation id mismatch never acknowledges or overwrites the frozen request") {
  val f=Fixture(Screen.COMMENT_EDITOR);val wire=restored(f,problem="IDEMPOTENCY_MISMATCH")
  f.data.api.handler={r->check(r.method=="GET");ack(wire)}
  f.repository.verifyOriginal(f.p)
  check(f.repository.state.value.phase=="REVIEW_REQUIRED"&&!f.repository.state.value.checked&&f.repository.state.value.frozen==wire)
 }
 println("Inline comments: $passed cases passed using production CommentsRepository and PrivateReads")
 readingCardTests()
}
