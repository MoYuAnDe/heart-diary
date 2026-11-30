package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.HostEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select
import org.json.JSONObject

/** Real notification acceptance, ledger, dedup and delivery code; synthetic IO boundaries.
 * Does not validate Compose, Android Views, Room or the real root page. */
fun main()=runBlocking {
 var passed=0;var failed=0
 suspend fun case(name:String,body:suspend CoroutineScope.()->Unit){
  try{withTimeout(5_000){body()};println("PASS $name");passed++}
  catch(t:Throwable){println("FAIL $name: ${t.message}");failed++}
 }
 fun fixture():Triple<HostEngine,DiaryRepository,NotificationsRepository>{val e=HostEngine();val r=DiaryRepository(e);return Triple(e,r,fixtureNotifications(r))}
 fun content(id:String="current")=JSONObject().put("id",id).put("revision",7).put("role","ping").put("deletedAt",JSONObject.NULL)
 fun count(e:HostEngine)=e.cache?.let{JSONObject(it).keys().asSequence().count()}?:0
 fun done(e:HostEngine):Boolean {val j=JSONObject(checkNotNull(e.cache));return j.getJSONObject(j.keys().next()).optBoolean("done")}
 suspend fun read(n:NotificationsRepository,p:PageStamp,v:ReadVisibility,j:JSONObject=content())=withContext(v){n.contentVisible(p,"small_note",j)}

 case("T1 opaque root forbids new content fact and frozen request"){
  val(e,r,n)=fixture();read(n,r.active,ReadVisibility{false})
  check(count(e)==0){"expected 0 frozen facts, got ${count(e)}"};check(e.api.posts.isEmpty())
 }
 case("T1 passive cards and activities use observation; mark-all remains explicit"){
  val(e,r,n)=fixture();val j=content().put("activityNotifications",org.json.JSONArray().put(content("notice")))
  withContext(ReadVisibility{false}){n.activityVisible(r.active,"entry",j.optString("id"))}
  check(count(e)==0){"hidden passive notifications created ${count(e)} requests"}
  n.markAll(r.active,"synthetic-snapshot");check(count(e)==1);check(e.api.posts.single().first=="/api/v2/notifications/read-all")
 }
 case("T2 current visible content keeps dedup send and acknowledgement"){
  val(e,r,n)=fixture();val v=ReadVisibility{true}
  read(n,r.active,v);read(n,r.active,v)
  check(count(e)==1);check(e.api.posts.size==1);check(done(e));check(n.pendingCount.value==0)
  val envelope=JSONObject(e.api.posts.single().second)
  check(envelope.getString("deviceId")=="synthetic-device");check(envelope.getString("datasetEpoch")=="synthetic-epoch")
 }
 case("T1 a passive read without an observation cannot create a fact"){
  val(e,r,n)=fixture();n.contentVisible(r.active,"small_note",content())
  check(count(e)==0);check(e.api.posts.isEmpty())
 }
 case("T3 privacy changes while ledger read is suspended"){
  for(reason in listOf("app-lock","identity-check")){
   val(e,r,n)=fixture();var visible=true;val reached=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
   e.beforeRead={reached.complete(Unit);release.await()}
   val task=launch{read(n,r.active,ReadVisibility{visible})};reached.await();visible=false;release.complete(Unit);task.join()
   check(count(e)==0){"$reason: accepted captured true after ledger wait"};check(e.api.posts.isEmpty())
  }
 }
 case("T3 privacy changes while cache writer is suspended"){
  val(e,r,n)=fixture();var visible=true;val reached=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
  e.beforeWrite={reached.complete(Unit);release.await()}
  val task=launch{read(n,r.active,ReadVisibility{visible})};reached.await();visible=false;release.complete(Unit);task.join()
  check(count(e)==0){"accepted fact after writer wait"};check(e.api.posts.isEmpty())
 }
 case("T3 queued observation rechecks after command mutex"){
  val(e,r,n)=fixture();e.api.response=CompletableDeferred();var secondVisible=true
  val first=launch(start=CoroutineStart.UNDISPATCHED){read(n,r.active,ReadVisibility{true},content("first"))}
  check(e.api.posts.size==1)
  val second=launch(start=CoroutineStart.UNDISPATCHED){read(n,r.active,ReadVisibility{secondVisible},content("second"))}
  secondVisible=false;e.api.response!!.complete(Unit);joinAll(first,second)
  check(count(e)==1){"queued hidden content became a second fact"};check(e.api.posts.size==1)
 }
 case("T3 final identity-fence wait cannot bypass latest privacy state"){
  val(e,r,n)=fixture();var visible=true;val reached=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
  e.beforeFence={call->if(call==2){reached.complete(Unit);release.await()}}
  val task=launch{read(n,r.active,ReadVisibility{visible})}
  select<Unit>{
   reached.onAwait{visible=false;release.complete(Unit)}
   task.onJoin{error("writer accepted without a final identity-fence recheck")}
  }
  task.join()
  check(count(e)==0);check(e.api.posts.isEmpty())
 }
 case("T4 response after lock acknowledges the original persisted request"){
  val(e,r,n)=fixture();e.api.response=CompletableDeferred();var visible=true
  val task=launch(start=CoroutineStart.UNDISPATCHED){read(n,r.active,ReadVisibility{visible})}
  check(count(e)==1);val frozen=e.api.posts.single().second
  visible=false;e.api.response!!.complete(Unit);task.join()
  check(done(e));check(count(e)==1);check(e.api.posts.single().second==frozen);check(n.pendingCount.value==0)
 }
 case("T4 old request can retry while locked without replacing operationId"){
  val(e,r,n)=fixture();e.api.failPost=true;read(n,r.active,ReadVisibility{true})
  val frozen=e.api.posts.single().second;check(!done(e));e.api.failPost=false
  withContext(ReadVisibility{false}){n.retry(r.active)}
  check(done(e));check(count(e)==1);check(e.api.posts.size==2);check(e.api.posts.all{it.second==frozen})
 }
 case("T5 unlock evaluates current content and cannot revive an old observation"){
  val(e,r,n)=fixture();var visible=false;val old=ReadVisibility{visible}
  read(n,r.active,old,content("hidden"));old.invalidate();visible=true
  read(n,r.active,old,content("hidden"));val fresh=ReadVisibility{visible}
  repeat(3){read(n,r.active,fresh)}
  check(count(e)==1){"unlock replayed hidden content"};check(e.api.posts.size==1)
  check(JSONObject(e.api.posts.single().second).getJSONObject("payload").getJSONArray("items").getJSONObject(0).getString("contentId")=="current")
 }
 case("T6 page and account changes during wait reject old facts"){
  for(accountChange in listOf(false,true)){
   val(e,r,n)=fixture();val p=r.active;val reached=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
   e.beforeRead={reached.complete(Unit);release.await()}
   val task=launch{read(n,p,ReadVisibility{true})};reached.await()
   r.active=if(accountChange)p.copy(scope=p.scope.copy(accountKey="ping",sessionGeneration=2,scopeNonce="other"))else p.copy(nonce="page-b")
   release.complete(Unit);task.join();check(count(e)==0);check(e.api.posts.isEmpty())
  }
 }
 case("T6 late response leaves frozen request and does not publish into new page"){
  val(e,r,n)=fixture();val p=r.active;e.api.response=CompletableDeferred()
  val task=launch(start=CoroutineStart.UNDISPATCHED){read(n,p,ReadVisibility{true})}
  val persisted=e.cache;r.active=p.copy(nonce="page-b");val newPage=DiaryPage(r.active,Screen.HOME,notice="new-page");r.state.value=newPage
  e.api.response!!.complete(Unit);task.join()
  check(e.cache==persisted);check(!done(e));check(r.state.value==newPage);check(n.message.value.isEmpty())
  n.retry(r.active);check(done(e));check(count(e)==1);check(e.api.posts.size==2);check(e.api.posts[0]==e.api.posts[1])
 }
 case("T6 page change in cache writer rejects the old observation"){
  val(e,r,n)=fixture();val p=r.active;val reached=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
  e.beforeWrite={reached.complete(Unit);release.await()}
  val task=launch{read(n,p,ReadVisibility{true})};reached.await();r.active=p.copy(nonce="page-b")
  release.complete(Unit);task.join();check(count(e)==0);check(e.api.posts.isEmpty())
 }
 case("T7 ordinary cache persistence does not inherit a read observation gate"){
  val(e,r,_)=fixture()
  val stored=withContext(ReadVisibility{false}){r.data.writePageCache(r.active.scope,"synthetic-draft","synthetic-input",current={r.current(r.active)})}
  check(stored);check(e.cache=="synthetic-input")
 }
 case("T3 controlled sampling catches lock in the last wait"){
  var visible=true;var samples=0
  val accepted=awaitReadVisibility({visible},{samples++;if(samples==5)visible=false})
  check(!accepted);check(samples==5)
 }
 println("RESULT $passed passed, $failed failed; JVM repository with synthetic IO; no device/root/Room claim")
 check(failed==0){"$failed regression assertions failed"}
}
