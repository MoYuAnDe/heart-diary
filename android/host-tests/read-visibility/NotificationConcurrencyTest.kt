package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.HostEngine
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

/** Real repository/ledger with gated in-memory HTTP responses; no sockets or databases. */
fun main()=runBlocking {
 var passed=0;var failed=0
 suspend fun case(name:String,body:suspend CoroutineScope.()->Unit){
  try{withTimeout(2_000){body()};println("PASS $name");passed++}
  catch(t:Throwable){println("FAIL $name: ${t.message}");failed++}
 }
 fun fixture():Triple<HostEngine,DiaryRepository,NotificationsRepository>{val e=HostEngine();val r=DiaryRepository(e);return Triple(e,r,fixtureNotifications(r))}
 fun row(revision:Long=7,readAt:String?=null)=JSONObject().put("id","synthetic-notice").put("revision",revision).put("readAt",readAt?:JSONObject.NULL)
 fun listReply(count:Int=1,revision:Long=7,readAt:String?=null)=ApiReply(200,JSONObject().put("unreadCount",count).put("snapshot","synthetic-snapshot").put("nextCursor",JSONObject.NULL).put("notifications",JSONArray().put(row(revision,readAt))))
 fun acknowledgement()=ApiReply(200,JSONObject().put("status",200).put("result",JSONObject().put("kind","notification_reads").put("unreadCount",99).put("notificationReads",JSONArray().put(row(readAt="2026-11-14T00:00:00Z")))))
 fun frozen(e:HostEngine):JSONObject {val ledger=JSONObject(checkNotNull(e.cache));check(ledger.keys().asSequence().count()==1);return ledger.getJSONObject(ledger.keys().next())}
 fun checkCompleted(e:HostEngine,r:DiaryRepository,n:NotificationsRepository){
  check(frozen(e).optBoolean("done")){"successful delivery must acknowledge the original ledger entry"}
  check(n.pendingCount.value==0&&n.automaticPending.value==0)
  check(n.unread.value.visibleCount(n.unreadOwner(r.active))==0){"latest GET, not immutable receipt total, must determine unread count"}
  check(r.state.value.panel!!.getInt("unreadCount")==0)
  check(!r.state.value.rows.single().isNull("readAt")){"same-revision acknowledgement must survive the older list response"}
  check(!r.state.value.busy)
 }

 for(mode in listOf("mark-all","retry","automatic retry"))case("$mode and list refresh complete; snapshot, frozen operation and follow-on refresh survive"){
  val retrying=mode!="mark-all"
  val(e,r,n)=fixture();var unreadCount=1
  e.api.getReply={path->if(path.startsWith("/api/v2/notifications?"))listReply(unreadCount)else null}
  e.api.postReply=acknowledgement()
  n.load(r.active)
  if(retrying){e.api.failPost=true;n.markAll(r.active,"synthetic-snapshot");check(!frozen(e).optBoolean("done"));check(n.pendingCount.value==1);e.api.failPost=false}
  e.api.response=CompletableDeferred()
  val command=launch(start=CoroutineStart.UNDISPATCHED){if(retrying)n.retry(r.active,automatic=mode=="automatic retry")else n.markAll(r.active,"synthetic-snapshot")}
  val envelope=e.api.posts.last().second
  check(JSONObject(envelope).getJSONObject("payload").getString("snapshot")=="synthetic-snapshot")
  check(!command.isCompleted)
  // The list publishes while the POST is pending, then both operations must finish.
  val loading=launch(start=CoroutineStart.UNDISPATCHED){n.load(r.active,refresh=true)}
  check(r.state.value.panel!!.getInt("unreadCount")==1)
  unreadCount=0;e.api.response!!.complete(Unit)
  joinAll(command,loading)
  checkCompleted(e,r,n)
  if(retrying)check(e.api.posts.size==2&&e.api.posts.all{it.second==envelope}){"retry must reuse the exact frozen request"}
  n.load(r.active,refresh=true);checkCompleted(e,r,n)
  n.markAll(r.active,"synthetic-snapshot")
  check(e.api.posts.size==if(retrying)2 else 1){"same snapshot must remain deduplicated"}
 }

 case("acknowledgement while an older GET is suspended remains read after GET release"){
  val(e,r,n)=fixture();val gotList=CompletableDeferred<Unit>();val releaseList=CompletableDeferred<Unit>();var first=true
  e.api.getReply={path->if(path.startsWith("/api/v2/notifications?")){
   if(first){first=false;gotList.complete(Unit);releaseList.await();listReply()}else listReply(0)
  }else null};e.api.postReply=acknowledgement()
  r.state.value=r.state.value.copy(rows=listOf(row()))
  val loading=launch{n.load(r.active,refresh=true)};gotList.await()
  val marking=launch(start=CoroutineStart.UNDISPATCHED){n.markAll(r.active,"synthetic-snapshot")}
  check(!r.state.value.rows.single().isNull("readAt"))
  releaseList.complete(Unit);joinAll(loading,marking);checkCompleted(e,r,n)
  e.api.getReply={listReply(1,revision=8)};n.load(r.active,refresh=true)
  check(r.state.value.rows.single().isNull("readAt")){"acknowledgement cannot mark a new revision as read"}
 }

 case("failed delivery overlapped by refresh keeps the request and can later retry"){
  val(e,r,n)=fixture();e.api.failPost=true;e.api.response=CompletableDeferred()
  e.api.getReply={path->if(path.startsWith("/api/v2/notifications?"))listReply()else null}
  val marking=launch(start=CoroutineStart.UNDISPATCHED){n.markAll(r.active,"synthetic-snapshot")}
  val loading=launch(start=CoroutineStart.UNDISPATCHED){n.load(r.active,refresh=true)}
  e.api.response!!.complete(Unit);joinAll(marking,loading)
  check(!frozen(e).optBoolean("done"));check(n.pendingCount.value==1);check(n.message.value.isNotBlank())
  e.api.failPost=false;e.api.postReply=acknowledgement();e.api.getReply={path->if(path.startsWith("/api/v2/notifications?"))listReply(0)else null}
  n.retry(r.active);checkCompleted(e,r,n)
  check(e.api.posts.size==2&&e.api.posts[0]==e.api.posts[1]);n.load(r.active,refresh=true);checkCompleted(e,r,n)
 }

 case("identity change after acknowledgement prevents queued reads from publishing into the new page"){
  val(e,r,n)=fixture();val p=r.active;val gotList=CompletableDeferred<Unit>();val releaseList=CompletableDeferred<Unit>()
  e.api.getReply={path->if(path.startsWith("/api/v2/notifications?")){gotList.complete(Unit);releaseList.await();listReply()}else null}
  e.api.postReply=acknowledgement()
  val loading=launch{n.load(p,refresh=true)};gotList.await()
  val marking=launch(start=CoroutineStart.UNDISPATCHED){n.markAll(p,"synthetic-snapshot")}
  check(frozen(e).optBoolean("done"))
  r.active=p.copy(scope=p.scope.copy(accountKey="ping",sessionGeneration=2,scopeNonce="other"),nonce="new-page")
  val replacement=DiaryPage(r.active,Screen.HOME,notice="new-account");r.state.value=replacement
  releaseList.complete(Unit);joinAll(loading,marking)
  check(r.state.value==replacement){"late list/aggregate response must not overwrite the new identity"}
  check(n.unread.value.visibleCount(n.unreadOwner(r.active))==null)
  check(e.api.posts.size==1&&frozen(e).optBoolean("done"))
 }

 println("RESULT $passed passed, $failed failed; actual notification repository, synthetic memory IO")
 check(failed==0){"$failed notification concurrency assertions failed"}
}
