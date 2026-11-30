package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.CapturedResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import java.util.UUID

/** The existing shared favorite-only contract. A frozen command never contains diary text/photos. */
class EntryFavoritesRepository internal constructor(
 private val data:FavoriteData,private val pageAccess:PageAccess,private val diaryReads:DiaryReadRepository,
 private val pendingChanges:suspend (PageStamp)->List<PageCommand>,private val closeViewer:()->Unit,private val refreshPage:suspend (PageStamp)->Unit,
) {
 private val writes=Mutex()
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)){"STALE_FAVORITE_PAGE"}}
 suspend fun toggle(p:PageStamp,shown:JSONObject)=toggleBound(p,shown,null)
 internal suspend fun toggleReading(p:PageStamp,full:JSONObject,currentCard:()->Boolean)=toggleBound(p,full,currentCard)
 private suspend fun toggleBound(p:PageStamp,shown:JSONObject,currentCard:(()->Boolean)?){
  if(!writes.tryLock())return
  var ownsBusy=false
  try{
  checkPage(p);val page=pageAccess.value
  if(page.busy)return
  if(currentCard==null){if(page.screen!=Screen.DETAIL||page.entry==null||entryBinding(page.entry)!=entryBinding(shown))return}
  else check(page.screen in listOf(Screen.HOME,Screen.STORIES)&&currentCard()&&shown.optInt("apiVersion")==2&&shown.has("text")&&shown.has("why")&&shown.optJSONArray("photos")!=null){"FULL_READING_ENTRY_REQUIRED"}
  pageAccess.value=page.copy(busy=true);ownsBusy=true
  val id=shown.getString("id")
  val pending=pendingChanges(p).firstOrNull{it.method=="PATCH"&&it.id==id}
  val command=pending?:run{
   check(shown.optInt("apiVersion")==2&&p.scope.accountKey in listOf("peng","ping","admin")){"FAVORITE_UNAVAILABLE"}
   val operation=UUID.randomUUID().toString()
   val payload=JSONObject().put("entryId",id).put("favorite",!shown.getBoolean("favorite")).put("expectedOrderRevision",shown.getLong("orderRevision"))
   val envelope=JSONObject().put("apiVersion",2).put("operationId",operation).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",shown.getLong("revision")).put("payload",payload).toString()
   val c=PageCommand(p,id,"PATCH","/api/v2/entries/$id/favorite",envelope)
   check(data.writePageCache(p.scope,"ui-command|${p.scope.datasetEpoch}|${p.scope.deviceId}|$operation",JSONObject().put("method",c.method).put("path",c.path).put("envelope",envelope).put("favoriteBodyHash",data.favoriteBodyHash(shown,shown.optJSONArray("photos")?:org.json.JSONArray())).toString(),immutable=true,current={pageAccess.current(p)}))
   c
  }
  deliver(p,command,shown.takeIf{currentCard!=null},currentCard)
  }finally{if(ownsBusy&&pageAccess.current(p))pageAccess.value=pageAccess.value.copy(busy=false);writes.unlock()}
 }
 suspend fun execute(p:PageStamp,command:PageCommand){if(!writes.tryLock())return;try{checkPage(p);check(command.method=="PATCH");deliver(p,command)}finally{writes.unlock()}}
 private suspend fun deliver(p:PageStamp,c:PageCommand,readingEntry:JSONObject?=null,currentCard:(()->Boolean)?=null){
  checkPage(p);check(p==c.stamp);val j=JSONObject(c.envelope);val operation=j.getString("operationId")
  check(j.getString("deviceId")==p.scope.deviceId&&j.getString("datasetEpoch")==p.scope.datasetEpoch&&c.path=="/api/v2/entries/${c.id}/favorite")
  pageAccess.value=pageAccess.value.copy(busy=true,notice="")
  try{
   val session=data.pageSession(p.scope)
   val prior=data.api.call("GET","/api/v1/operations/$operation",session.token)
   checkPage(p)
   if(prior.status==404&&currentCard!=null)check(currentCard()){"STALE_READING_ENTRY"}
   val reply=if(prior.status==404)data.api.call(c.method,c.path,session.token,c.envelope)else prior
   if(reply.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,reply.body))
   if(!pageAccess.current(p))return
   if(reply.status==200&&reply.body.optInt("status")==200){
    val result=reply.body.getJSONObject("result");val wanted=j.getJSONObject("payload")
    check(result.getString("id")==c.id&&result.getLong("revision")==j.getLong("expectedRevision")+1&&!result.getBoolean("deleted")&&result.getLong("orderRevision")==wanted.getLong("expectedOrderRevision")+1){"FAVORITE_RECEIPT_MISMATCH"}
    if(!pageAccess.current(p))return
    val raw=data.readPageCache(p.scope,"ui-command|${p.scope.datasetEpoch}|${p.scope.deviceId}|$operation")
    val base=raw?.let{JSONObject(it).optString("favoriteBodyHash").takeIf{v->v.matches(Regex("[a-f0-9]{64}"))}}
    data.acknowledgeFavorite(p.scope,c.id,j.getLong("expectedRevision"),wanted.getLong("expectedOrderRevision"),base,wanted.getBoolean("favorite"),result.getLong("revision"),result.getLong("orderRevision"))
    if(!pageAccess.current(p))return
    val current=pageAccess.value.entry
    if(current!=null&&current.optString("id")==c.id&&current.optLong("revision")==j.getLong("expectedRevision")){
     val updated=JSONObject(current.toString()).put("favorite",wanted.getBoolean("favorite")).put("revision",result.getLong("revision")).put("orderRevision",result.getLong("orderRevision"))
     if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(entry=updated)
    }
    check(data.writePageCache(p.scope,"ui-command-state|$operation","ACK",current={pageAccess.current(p)}))
    diaryReads.changed(p,c.id,StoryReadingPolicy.date((current?:readingEntry)?.optString("date")),favorite=wanted.getBoolean("favorite"),revision=result.getLong("revision"),orderRevision=result.getLong("orderRevision"))
    // Favorite-only metadata does not manufacture an unsaved body edit in the diary outbox.
    if(pageAccess.value.screen in listOf(Screen.HOME,Screen.STORIES,Screen.DETAIL))refreshPage(p)
    if(pageAccess.current(p)&&pageAccess.value.refreshFailed)pageAccess.value=pageAccess.value.copy(notice="收藏已保存；最新内容暂未读到，请刷新。")
   }else if(reply.status in listOf(403,404,409,412)){
    check(data.writePageCache(p.scope,"ui-command-state|$operation","REJECTED_${reply.status}",current={pageAccess.current(p)}))
    if(pageAccess.current(p)){
     if(pageAccess.value.screen in listOf(Screen.HOME,Screen.STORIES)){
      diaryReads.changed(p,c.id,StoryReadingPolicy.date(readingEntry?.optString("date")),removed=reply.status in listOf(403,404))
      refreshPage(p)
      if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(notice=if(reply.status in listOf(409,412))"这篇日记已变化，收藏未应用。请核对最新内容后再试。"else"这篇日记暂时无法收藏。")
     }else{closeViewer();pageAccess.value=pageAccess.value.copy(phase=when(reply.status){403->"FORBIDDEN";404->"NOT_FOUND";else->"CHANGED"},entry=null,rows=emptyList(),panel=null,notice=if(reply.status in listOf(409,412))"内容已变化，收藏未应用。请重新读取后核对。"else"")}
    }
   }else pageAccess.value=pageAccess.value.copy(notice="收藏结果尚未确认，请重试确认。原操作仍保留。")
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(notice="收藏结果尚未确认，请重试确认。原操作仍保留。")}
  finally{if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(busy=false)}
 }
}
