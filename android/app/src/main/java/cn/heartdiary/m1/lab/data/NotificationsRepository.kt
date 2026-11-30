package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.message.MessageRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.io.IOException

/** A read acknowledgement is monotonic for exactly the same notification revision.
 * A GET already in flight before that acknowledgement must not make it unread again. */
internal fun mergeConfirmedNotificationReads(incoming:List<JSONObject>,visible:List<JSONObject>):List<JSONObject> = incoming.map{row->
 val confirmed=visible.firstOrNull{it.optString("id")==row.optString("id")&&it.optLong("revision",-1)==row.optLong("revision",-2)&&!it.isNull("readAt")}
 if(row.isNull("readAt")&&confirmed!=null)JSONObject(row.toString()).put("readAt",confirmed.get("readAt"))else row
}

internal object NotificationsRuntimeProbe {
 @Volatile var afterListResponse:(suspend(PageStamp)->Unit)?=null
 @Volatile var afterTargetResponse:(suspend(PageStamp)->Unit)?=null
 suspend fun targetReply(p:PageStamp){if(cn.heartdiary.m1.lab.BuildConfig.DEBUG)afterTargetResponse?.invoke(p)}
 suspend fun listReply(p:PageStamp){if(cn.heartdiary.m1.lab.BuildConfig.DEBUG)afterListResponse?.invoke(p)}
}

/** Exact revision commands live in the existing account encrypted Room PageCache. */
class NotificationsRepository internal constructor(private val data:PageData,private val pageAccess:PageAccess,private val privateReads:PrivateReads,
 private val onConfirmedReads:(RequestStamp,List<MessageRef>)->Unit={_,_->}) {
 private val commands=Mutex()
 private val reads=Mutex()
 private var listGeneration=0L
 private var receiptGeneration=0L
 private var returnAnchor:String?=null
 val message=MutableStateFlow("")
 val pendingCount=MutableStateFlow(0)
 internal val automaticPending=MutableStateFlow(0)
 internal val isolatedCount=MutableStateFlow(0)
 val receipts=MutableStateFlow<List<JSONObject>>(emptyList())
 val receiptPhase=MutableStateFlow("LOADING")
 val receiptPage=MutableStateFlow("")
 val unread=MutableStateFlow(UnreadNotificationState())
 val removedMonthly=MutableStateFlow(false)
 fun unreadOwner(p:PageStamp)="${p.scope.accountKey}|${p.scope.deviceId}|${p.scope.datasetEpoch}|${p.scope.sessionGeneration}|${p.scope.scopeNonce}"
 private fun publishUnread(p:PageStamp,body:JSONObject){
  if(!pageAccess.current(p)||p.scope.accountKey !in listOf("peng","ping")||!body.has("unreadCount")||body.isNull("unreadCount"))return
  val count=body.getInt("unreadCount");check(count>=0)
  unread.value=UnreadNotificationState(unreadOwner(p),count,"READY")
 }
 private var history:DiaryPage?=null
 private data class OpenedNotification(
  val page:PageStamp,val type:String,val targetId:String,val reference:JSONObject,
  val commentIds:Set<String>,var targetShown:Boolean=false,
 )
 private var origin:OpenedNotification?=null
 private var openSequence=0L
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)){"STALE_NOTIFICATION_PAGE"}}
 private fun key(p:PageStamp)="notifications-ledger|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun rows(a:JSONArray)=(0 until a.length()).map{a.getJSONObject(it)}
 private suspend fun ledger(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 private suspend fun store(p:PageStamp,j:JSONObject,visibility:ReadVisibility?=null):Boolean {
  checkPage(p)
  val stored=data.writePageCache(p.scope,key(p),j.toString(),current={pageAccess.current(p)},accept=visibility?.let{v->{pageAccess.current(p)&&v.current()}})
  if(!stored){checkPage(p);check(visibility!=null){"STALE_NOTIFICATION_PAGE"};return false}
  if(pageAccess.current(p))publishPending(j)
  return true
 }
 private suspend fun request(p:PageStamp,method:String,path:String,body:String?=null):cn.heartdiary.m1.lab.sync.ApiReply {checkPage(p);val a=data.pageSession(p.scope);checkPage(p);val r=data.api.call(method,path,a.token,body);if(method=="GET"&&path.startsWith("/api/v2/notifications?"))NotificationsRuntimeProbe.listReply(p);checkPage(p);if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body),current={pageAccess.current(p)});return r}
 suspend fun load(p:PageStamp,refresh:Boolean=false,more:Boolean=false,preservePosition:Boolean=false)=reads.withLock {
  checkPage(p);check(pageAccess.value.screen==Screen.NOTIFICATIONS);listGeneration++
  val saved=history?.takeIf{it.filter==pageAccess.value.filter}
  val restoring=!refresh&&!more&&saved!=null
  if(restoring)pageAccess.value=checkNotNull(saved).copy(stamp=p,rows=saved.rows.map{JSONObject(it.toString()).put("preview","")},notice="",busy=true)
  val before=pageAccess.value;val scope=if(before.filter=="all")"all"else"unread"
  var cursor=if(more)before.panel?.optString("nextCursor")?.takeUnless{it.isBlank()||it=="null"}?:return@withLock else null
  val wanted=if(restoring)checkNotNull(saved).rows.size else if(preservePosition)before.rows.size else 0
  val anchor=if(restoring)returnAnchor else null
  pageAccess.value=before.copy(phase="READY",busy=true)
  try{
   var collected=if(more)before.rows else emptyList()
   val seen=mutableSetOf<String>();var panel:JSONObject
   do{
    val r=request(p,"GET","/api/v2/notifications?scope=$scope"+(cursor?.let{"&cursor="+java.net.URLEncoder.encode(it,"UTF-8") }?:""));checkPage(p)
    if(r.status!=200){pageAccess.value=pageAccess.value.copy(busy=false,notice="通知读取失败，请重试；已查看的位置保留");return@withLock}
    val incoming=rows(r.body.getJSONArray("notifications"));check(incoming.size<=20)
    collected=(collected+incoming).distinctBy{it.getString("id")};panel=r.body
    cursor=panel.optString("nextCursor").takeUnless{it.isBlank()||it=="null"}
    if(cursor!=null)check(seen.add(cursor)){"REPEATED_NOTIFICATION_CURSOR"}
   }while((restoring||preservePosition)&&cursor!=null&&(collected.size<wanted||anchor!=null&&collected.none{it.optString("id")==anchor}))
   val shown=pageAccess.value.copy(phase="READY",busy=false,rows=mergeConfirmedNotificationReads(collected,pageAccess.value.rows),panel=panel,notice="",scroll=if(more||!refresh||preservePosition)pageAccess.value.scroll else 0)
   pageAccess.value=shown;history=shown;publishUnread(p,panel);pending(p)
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(phase="READY",busy=false,notice="暂时无法读取通知，请重试")}
 }
 private fun JSONObject.awaitingDelivery()=!optBoolean("done")&&!optBoolean("isolated")
 private fun JSONObject.automaticDelivery()=awaitingDelivery()&&optString("path")!="/api/v2/notifications/read"
 private fun publishPending(j:JSONObject){
  val rows=j.keys().asSequence().map{j.getJSONObject(it)}.toList()
  pendingCount.value=rows.count{it.awaitingDelivery()}
  automaticPending.value=rows.count{it.automaticDelivery()}
  isolatedCount.value=rows.count{it.optBoolean("isolated")}
 }
 suspend fun pending(p:PageStamp)=commands.withLock{checkPage(p);val j=ledger(p);checkPage(p);publishPending(j)}
 suspend fun position(p:PageStamp,value:Int,scroll:suspend (Int)->Unit){checkPage(p);scroll(value);history=pageAccess.value}
 private fun ref(j:JSONObject)=JSONObject().put("id",j.getString("id")).put("revision",j.getLong("revision"))
 private fun openedReference(p:PageStamp,type:String,id:String)=JSONArray().apply {
  val opened=origin?.takeIf{it.page==p&&it.type==type}?:return@apply
  if(opened.targetId==id)opened.targetShown=true
  if(opened.targetShown&&(opened.targetId==id||id in opened.commentIds))put(opened.reference)
 }
 suspend fun markAll(p:PageStamp,snapshot:String){command(p,"/api/v2/notifications/read-all",JSONObject().put("snapshot",snapshot))}
 suspend fun activityVisible(p:PageStamp,type:String,id:String,entryReferences:JSONArray?=null){
  if(!pageAccess.current(p))return
  try {
   if(currentCoroutineContext()[ReadVisibility]?.current()!=true)return
   val refs=if(type=="entry"&&entryReferences!=null&&entryReferences.length()>0)entryReferences else openedReference(p,type,id)
   if(refs.length()>0)observedCommand(p,"/api/v2/read-receipts",
    JSONObject().put("items",JSONArray()).put("notifications",refs))
  }
  catch(e:CancellationException){throw e}catch(e:IllegalStateException){if(pageAccess.current(p)||e.message !in listOf("STALE_NOTIFICATION_PAGE","STALE_PAGE_SCOPE"))throw e}
 }
 suspend fun contentVisible(p:PageStamp,type:String,j:JSONObject){
  if(!pageAccess.current(p))return
  try{
   checkPage(p);if(p.scope.accountKey !in listOf("peng","ping")||j.optString("role") !in listOf("peng","ping")||j.optString("role")==p.scope.accountKey||!j.isNull("deletedAt"))return
   if(currentCoroutineContext()[ReadVisibility]?.current()!=true)return
   val item=JSONObject().put("contentType",type).put("contentId",j.getString("id")).put("contentRevision",j.getLong("revision"))
   observedCommand(p,"/api/v2/read-receipts",JSONObject().put("items",JSONArray().put(item))
    .put("notifications",openedReference(p,type,j.getString("id"))))
  }catch(e:CancellationException){throw e}catch(e:IllegalStateException){if(pageAccess.current(p)||e.message !in listOf("STALE_NOTIFICATION_PAGE","STALE_PAGE_SCOPE"))throw e}
 }
 private suspend fun observedCommand(p:PageStamp,path:String,payload:JSONObject){
  val visibility=currentCoroutineContext()[ReadVisibility]?:return
  command(p,path,payload,visibility)
 }
 /** Visibility guards only new facts. Persisted requests retain their delivery rules. */
 private suspend fun command(p:PageStamp,path:String,payload:JSONObject,visibility:ReadVisibility?=null){
  val acknowledged=commands.withLock {
   checkPage(p);if(p.scope.accountKey !in listOf("peng","ping"))return@withLock false
   if(visibility?.current()==false)return@withLock false
   val j=ledger(p);checkPage(p);if(visibility?.current()==false)return@withLock false
   // A group may gain its remaining content receipts after this attempt.
   val group=origin?.takeIf{it.page==p&&it.commentIds.size>1}
   val signature=UUID.nameUUIDFromBytes(("1053|${group?.page?.nonce.orEmpty()}|$path|$payload").toByteArray()).toString()
   if(j.has(signature)){publishPending(j);return@withLock false}
   val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",JSONObject.NULL).put("payload",payload).toString()
   j.put(signature,JSONObject().put("path",path).put("envelope",envelope).put("done",false));if(!store(p,j,visibility))return@withLock false
   deliver(p,j,signature,false)
  }
  // load holds reads while reconciling the ledger. Never acquire reads while
  // holding commands; the frozen request and acknowledgement stay serialized.
  if(acknowledged)refreshUnreadCount(p)
 }
 private suspend fun deliver(p:PageStamp,j:JSONObject,id:String,retry:Boolean):Boolean {
  val frozen=j.getJSONObject(id);val envelope=frozen.getString("envelope")
  val started=android.os.SystemClock.elapsedRealtime()
  var status=0;var outcome="cancelled"
  suspend fun isolate(reason:String){frozen.put("isolated",true).put("deliveryReason",reason);store(p,j)}
  return try{
   val lookup=if(retry)request(p,"GET","/api/v1/operations/"+JSONObject(envelope).getString("operationId"))else null
   var r=lookup
   if(r==null||r.status==404&&r.body.optString("code")=="NOT_FOUND"){
    if(retry&&frozen.optString("path")=="/api/v2/notifications/read"){
     // In 1052, single note/comment references on this path came from the
     // list card. Actual note/comment visibility used /read-receipts.
     val refs=JSONObject(envelope).getJSONObject("payload").getJSONArray("notifications")
     if(refs.length()==1){
      val target=request(p,"GET",targetPath(refs.getJSONObject(0).getString("id")))
      if(target.status!=200){status=target.status;outcome="target";if(status in setOf(403,404,410))isolate("target");return false}
      if(target.body.optString("kind")=="small_note"||target.body.has("commentId")){
       outcome="legacy";isolate("legacy");return false
      }
     }
    }
    r=request(p,"POST",frozen.getString("path"),envelope)
   }
   checkPage(p);val reply=checkNotNull(r)
   status=reply.status
   if(reply.status!=200||reply.body.optInt("status")!=200){
    outcome=when(reply.status){401->"auth";403->"forbidden";404,410->"target";400,409,412,422,426->"rejected";else->"unconfirmed"}
    // Only an explicit command rejection is terminal; an unavailable or
    // unrecognized receipt lookup does not prove the original write failed.
    if(reply.status in setOf(400,403,404,409,410,412,422,426)&&reply!==lookup)isolate(outcome)
    message.value="阅读状态尚未确认；原请求已保留"
    return false
   }
   val result=reply.body.getJSONObject("result");check(result.optString("kind") in listOf("notification_reads","visible_reads"))
   frozen.put("done",true);store(p,j);message.value="";outcome="ack"
   val a=rows(result.optJSONArray("notificationReads")?:JSONArray())
   onConfirmedReads(p.scope,a.mapNotNull{row->runCatching{MessageRef(row.getString("id"),row.getLong("revision"))}.getOrNull()})
   fun apply(s:DiaryPage):DiaryPage {val updated=s.rows.map{row->val ack=a.find{it.optString("id")==row.optString("id")&&it.optLong("revision")==row.optLong("revision")};if(ack==null)row else JSONObject(row.toString()).put("readAt",ack.opt("readAt"))};return s.copy(rows=updated)}
   history=history?.let(::apply)
   if(pageAccess.value.screen==Screen.NOTIFICATIONS){pageAccess.value=apply(pageAccess.value);history=pageAccess.value}
   true
  }catch(e:CancellationException){throw e}catch(e:Exception){outcome=readFailureKind(e);if(pageAccess.current(p))message.value="阅读状态尚未确认；原请求已保留";false}
  finally{android.util.Log.d("ReadReceipt","page=${p.nonce.take(8)} scope=${p.scope.scopeNonce.take(8)} retry=$retry http=$status result=$outcome ms=${android.os.SystemClock.elapsedRealtime()-started}")}
 }
 suspend fun retry(p:PageStamp,automatic:Boolean=false){
  val acknowledged=commands.withLock{
   checkPage(p);val j=ledger(p)
   var acknowledged=false
   for(id in j.keys().asSequence().toList()){
    checkPage(p)
    val row=j.getJSONObject(id)
    // The old per-card wire format has no provenance. Only an explicit retry
    // may reconcile it, and a provably erroneous request is never resent.
    if(row.awaitingDelivery()&&(!automatic||row.automaticDelivery())){
     deliver(p,j,id,true)
     acknowledged=acknowledged||row.optBoolean("done")
    }
   }
   acknowledged
  }
  if(acknowledged)refreshUnreadCount(p)
 }
 suspend fun refreshUnreadCount(p:PageStamp)=reads.withLock{
  // Immutable operation results carry historical totals. Only a current authenticated
  // GET can replace the aggregate, serialized with every other list read.
  if(!pageAccess.current(p))return@withLock
  if(p.scope.accountKey !in listOf("peng","ping")){unread.value=UnreadNotificationState();return@withLock}
  val owner=unreadOwner(p);unread.value=unread.value.loading(owner)
  try{
   val r=privateReads.get(p,"/api/v2/notifications?scope=unread"){if(unread.value.visibleCount(owner)==null)publishUnread(p,it)}
   if(r.status in missingPrivateRead){if(pageAccess.current(p))unread.value=UnreadNotificationState();return@withLock}
   if(r.status==200){
    publishUnread(p,r.body)
    fun count(s:DiaryPage):DiaryPage {
     return s.copy(panel=s.panel?.let{JSONObject(it.toString()).put("unreadCount",r.body.getInt("unreadCount"))})
    }
    history=history?.let(::count)
    if(pageAccess.value.screen==Screen.NOTIFICATIONS)pageAccess.value=count(pageAccess.value)
   }else if(pageAccess.current(p)&&unread.value.owner==owner)unread.value=unread.value.copy(phase="FAILED")
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p)&&unread.value.owner==owner)unread.value=unread.value.copy(phase="FAILED")}
 }
 suspend fun authorReceipts(p:PageStamp,refresh:Boolean=false){
  if(!pageAccess.current(p))return
  if(!refresh&&receiptPage.value==p.nonce&&receiptPhase.value in listOf("LOADING","READY"))return
  val generation=++receiptGeneration
  receiptPage.value=p.nonce;receiptPhase.value="LOADING";receipts.value=emptyList()
  try{val r=request(p,"GET","/api/v2/read-receipts");checkPage(p);if(generation!=receiptGeneration)return;if(r.status==200){receipts.value=rows(r.body.getJSONArray("readReceipts"));receiptPhase.value="READY"}else receiptPhase.value="FAILED"}
  catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p)&&generation==receiptGeneration)receiptPhase.value="FAILED"}
 }
 private fun itemPath(id:String)="/api/v2/notifications/"+java.net.URLEncoder.encode(id,"UTF-8").replace("+","%20")
 private fun targetPath(id:String)=itemPath(id)+"/target"
 private fun targetId(j:JSONObject,t:JSONObject):String? {
  val id=j.getString("entityId")
  return when(j.getString("entityType")){
   "small_note"->id.takeIf{t.optString("kind")=="small_note"&&t.optString("noteId")==id}
   "entry"->id.takeIf{t.optString("kind")=="entry"&&t.optString("entryId")==id&&!t.has("commentId")}
   "entry_comment"->t.optString("commentId").takeIf{comment->
    val grouped=j.optJSONObject("metadata")?.optJSONArray("commentIds")
    t.optString("kind")=="entry"&&t.optString("entryId")==j.optString("parentEntityId")&&
     (comment==id||grouped!=null&&(0 until grouped.length()).any{grouped.optString(it)==comment})
   }
   "suggestion"->id.takeIf{t.optString("kind")=="suggestion"&&t.optString("suggestionId")==id}
   "question"->id.takeIf{t.optString("kind")=="question"&&t.optString("date")==id}
   else->null
  }
 }
 suspend fun systemRow(p:PageStamp,id:String,revision:Long,visibleNow:()->Boolean):JSONObject? {
  if(id.length !in 1..200||id.any{it=='/'||it<' '}||revision<1||!visibleNow()||!pageAccess.current(p))return null
  val reply=try{request(p,"GET",itemPath(id))}catch(e:CancellationException){throw e}catch(_:Exception){
   if(pageAccess.current(p)&&visibleNow())pageAccess.value=pageAccess.value.copy(notice="暂时无法核对通知，请重试")
   return null
  }
  if(!visibleNow()||!pageAccess.current(p))return null
  val row=reply.body
  if(reply.status==200&&row.optString("id")==id&&row.optLong("revision")==revision&&row.optString("recipientRole")==p.scope.accountKey)return row
  pageAccess.value=pageAccess.value.copy(notice=when(reply.status){
   200->"通知已更新，请在通知中心查看"
   403,404->"原内容已删除或当前不可查看"
   else->"暂时无法核对通知，请重试"
  })
  return null
 }
 suspend fun open(p:PageStamp,j:JSONObject,visibleNow:()->Boolean={true},openTarget:suspend (JSONObject,(PageStamp)->Unit)->Boolean){
  checkPage(p)
  if(!visibleNow()||j.optString("recipientRole")!=p.scope.accountKey)return
  val sequence=++openSequence
  returnAnchor=j.getString("id")
  if(removedMonthlyNotification(j)){removedMonthly.value=true;return}
  try{
   val path=targetPath(j.getString("id"))
   var cached:JSONObject?=null
   val r=try{privateReads.get(p,path){cached=it}}catch(e:IOException){
    cn.heartdiary.m1.lab.sync.ApiReply(200,cached?:throw e)
   }
   checkPage(p)
   if(sequence!=openSequence||!visibleNow())return
   if(r.status!=200||r.body.optString("kind")=="missing"){
    if(r.status in listOf(403,404)||r.status==200&&r.body.optString("kind")=="missing"){
     fun scrub(s:DiaryPage)=s.copy(rows=s.rows.map{if(it.optString("id")==j.optString("id"))JSONObject(it.toString()).put("preview","")else it})
     pageAccess.value=scrub(pageAccess.value);history=history?.let(::scrub)
    }
    pageAccess.value=pageAccess.value.copy(notice=if(r.status in listOf(200,403,404))"原内容已删除或当前不可查看"else"暂时无法核对原内容，请重试");return
   }
   checkPage(p);NotificationsRuntimeProbe.targetReply(p);checkPage(p)
   if(sequence!=openSequence||!visibleNow())return
   val t=r.body
   if(removedMonthlyNotification(t)){removedMonthly.value=true;return}
   val target=targetId(j,t)
   if(target==null){pageAccess.value=pageAccess.value.copy(notice="通知目标已变化，请刷新后重试");return}
   val group=j.optJSONObject("metadata")?.optJSONArray("commentIds")
   val comments=if(j.optString("entityType")=="entry_comment"&&group!=null)
    (0 until group.length()).map{group.getString(it)}.toSet() else emptySet()
   if(!openTarget(t){next->
    origin=if(sequence==openSequence&&pageAccess.current(next)&&j.isNull("readAt"))
     OpenedNotification(next,j.getString("entityType"),target,ref(j),comments) else null
   }&&pageAccess.current(p))pageAccess.value=pageAccess.value.copy(notice="原内容当前不可查看")
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(notice="暂时无法核对原内容，请重试")}
 }
}
