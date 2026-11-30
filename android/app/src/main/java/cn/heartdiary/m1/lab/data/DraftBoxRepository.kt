package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.OutboxView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

/** Labels and display order belong to the index; the original modules retain their storage. */
val draftBoxCategories=listOf("diary" to "日记","comments" to "留言","notes" to "小纸条","album" to "纪念册","album-comments" to "照片留言","events" to "纪念日与见面","wishes" to "愿望","questions" to "每日一问","moods" to "每日心情","suggestions" to "建议","couple" to "双方资料","catalogs" to "表情包与心情词库","question-catalog" to "共同题库")

/** Read-only projection of the actual encrypted queues, never a second draft store.
 * Cache keys mirror each module's existing account/device/epoch scoped storage.
 * Mutations are permitted only on the Draft Box page, after navigation has fenced
 * every originating editor. The engine rechecks deletion eligibility atomically. */
class DraftBoxRepository internal constructor(private val data:DraftBoxData,private val privateDraftSync:PrivateDraftSync,private val pageAccess:PageAccess,private val diaryDeletion:suspend (PageStamp,String)->LocalDraftDeletion,private val deleteDiaryDraft:suspend (PageStamp,String)->Boolean) {
 private var readGeneration=0L
 private var appliedAtRead=0L
 private data class Source(val module:String,val prefix:String,val shape:String="MAP",val target:String="") {
  fun key(p:PageStamp)=if(module=="album-comments")PrivateDraftForms.albumCommentKey(p.scope.datasetEpoch,p.scope.deviceId)
   else "$prefix|${p.scope.datasetEpoch}|${p.scope.deviceId}"+if(target.isBlank())""else"|$target"
 }
 private val sources=listOf(Source("comments","comments-forms"),Source("notes","notes-forms"),Source("album","album-forms-v1"),Source("album-comments","album-comment-forms"),Source("events","events-forms"),Source("wishes","wishes-forms"),Source("questions","questions-forms"),Source("moods","moods-forms"),Source("suggestions","suggestions-forms"),Source("couple","couple-form","SINGLE","peng"),Source("couple","couple-form","SINGLE","ping"),Source("couple","couple-form","SINGLE","start"),Source("catalogs","catalogs-forms-v1","CATALOG"),Source("question-catalog","questions-catalog","QUESTION_CATALOG"))
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)&&pageAccess.value.screen==Screen.DRAFTS){"STALE_DRAFT_BOX_PAGE"}}
 private fun text(j:JSONObject,key:String)=j.opt(key).let{if(it is String)it else ""}
 private fun frozen(j:JSONObject)=j.has("frozen")&&!j.isNull("frozen")
 private fun label(module:String)=draftBoxCategories.first{it.first==module}.second
 private fun errorRow(module:String,id:String="@storage",failure:String="RECORD")=JSONObject().put("module",module).put("id",id).put("label",label(module)).put("title","${label(module)}读取失败").put("text",when(failure){"SOURCE"->"这部分本机内容尚未读全，原记录保留。";"OPERATIONS"->"日记保存状态暂时无法读取，原稿与原请求保留。";else->"这份本机记录暂时无法读取，原记录保留。"}).put("date","").put("phase","UNREADABLE").put("readFailure",failure).put("canOpen",false).put("protected",true)
 private fun route(j:JSONObject,screen:Screen,id:String?=null):JSONObject=j.put("targetScreen",screen.name).put("targetId",id?:JSONObject.NULL)
 private fun ordinaryId(id:String){require(id.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")))}
 private fun completed(j:JSONObject)=text(j,"phase") in listOf("SAVED","DELETED","CLOSED","ARCHIVED")&&!frozen(j)
 /** Album editor also caches an unchanged remote photo as EDIT. Compare only a
  * bound, acknowledged snapshot; uncertain/conflicted rows must stay visible. */
 private fun unchangedAlbum(j:JSONObject):Boolean {
  if(text(j,"phase")!="EDIT"||frozen(j))return false
  val remote=j.optJSONObject("remote")?:return false
  return !j.isNull("revision")&&j.optLong("revision",-1)>0&&j.optLong("revision")==remote.optLong("revision",-2)&&text(j,"id")==text(remote,"id")&&text(j,"date")==text(remote,"photoDate")&&text(j,"precision")==text(remote,"datePrecision").ifBlank{"unknown"}&&text(j,"caption")==text(remote,"caption")
 }
 private fun project(p:PageStamp,source:Source,id:String,form:JSONObject):JSONObject? {
  val module=source.module
  require((module=="album-comments"||form.opt("phase") is String)&&(!frozen(form)||form.opt("frozen") is String))
  val phase=if(module=="album-comments")if(frozen(form))"PENDING"else"EDIT" else form.getString("phase")
  require(phase.isNotBlank())
  val row=JSONObject().put("module",module).put("id",id).put("label",label(module)).put("date",text(form,"date")).put("phase",if(frozen(form)&&phase in listOf("SAVED","DELETED","CLOSED","ARCHIVED"))"REVIEW_REQUIRED"else phase).put("protected",frozen(form)).put("hasOriginalRequest",frozen(form)).put("canOpen",true)
  var title=label(module)
  var content=text(form,"text")
  when(module){
   "notes"->{require(form.getString("id")==id);checkedNoteId(id);row.put("date",text(form,"businessDate"));route(row,Screen.NOTE_EDITOR,id)}
   "comments"->{require(form.getString("id")==id);checkedCommentId(id);route(row,Screen.COMMENT_EDITOR,id)}
   "album-comments"->{
    if(form.optBoolean("unchanged")&&!frozen(form))return null
    val photo=checkedAlbumId(PrivateDraftForms.albumCommentPhoto(id))
    val comment=UUID.fromString(form.getString("id")).toString()
    route(row,Screen.ALBUM_DETAIL,photo).put("targetFilter","comment-draft:$comment")
   }
   "events"->{require(form.getString("id")==id);ordinaryId(id);title=form.getString("title").ifBlank{title};form.getString("date");form.getBoolean("annual");form.getBoolean("meeting");form.getString("endDate");route(row,Screen.EVENT_EDITOR,id)}
   "wishes"->{require(form.getString("id")==id);ordinaryId(id);route(row,Screen.WISH_EDITOR,id)}
   "suggestions"->{require(form.getString("id")==id);checkedSuggestionId(id);title=text(form,"title").ifBlank{title};content=text(form,"description");route(row,Screen.SUGGESTION_EDITOR,id)}
   "album"->{require(form.getString("id")==id&&form.getInt("version")==1);checkedAlbumId(id);val batch=checkedAlbumId(form.getString("batchId"));form.getString("precision");if(unchangedAlbum(form))return null;content=text(form,"caption").ifBlank{text(form,"filename")};row.put("photos",if(!form.isNull("local"))1 else 0);route(row,Screen.ALBUM_EDITOR,batch)}
   "moods"->{val date=checkedMoodDate(form.getString("date"));val role=form.getString("role");require(role in listOf("peng","ping")&&id=="${date}_$role");title="${if(role=="peng")"鹏"else"萍"}的每日心情";content=text(form,"moodKey");row.put("role",role).put("targetFilter","draft").put("canOpen",p.scope.accountKey=="admin"||p.scope.accountKey==role);route(row,Screen.MOODS,date)}
   "questions"->{val date=checkedMoodDate(form.getString("date"));require(id==form.getString("assignmentId")+"_"+date);title=form.getString("question").ifBlank{title};form.getString("text");route(row,Screen.QUESTION_DAY,date)}
   "couple"->{require(form.getString("target")==id&&id==source.target);title=when(id){"start"->"相恋起点";"peng"->"鹏的资料";else->"萍的资料"};content=if(id=="start")form.getString("date")else form.getString("name");route(row,if(id=="start")Screen.START_DATE else Screen.PROFILE,if(id=="start")null else id)}
   "catalogs"->{require(form.getString("key")==id&&id.isNotBlank());form.getString("kind");form.getString("action");form.getBoolean("enabled");form.getLong("revision");form.getJSONArray("ids");content=form.getString("label");route(row,Screen.CATALOG_ADMIN);row.put("canOpen",p.scope.accountKey=="admin")}
  }
  if(completed(form))return null
  return row.put("title",title).put("text",content.ifBlank{if(frozen(form))"原保存请求保留。"else"尚未填写内容。"})
 }
 private fun assignment(p:PageStamp,id:String,body:Any?):JSONObject {
  require(body is String);val wire=JSONObject(body);val date=checkedMoodDate(id.removePrefix("assignment_"));require(wire.getJSONObject("payload").getString("date")==date&&wire.getString("deviceId")==p.scope.deviceId&&wire.getString("datasetEpoch")==p.scope.datasetEpoch&&wire.getString("operationId").isNotBlank())
  return route(JSONObject().put("module","questions").put("id",id).put("label",label("questions")).put("title","题目领取结果").put("text","原日期与原领取请求保留。").put("date",date).put("phase","PENDING").put("protected",true).put("hasOriginalRequest",true).put("targetFilter","assignment").put("canOpen",p.scope.accountKey in listOf("peng","ping")),Screen.QUESTION_DAY,date)
 }
 private suspend fun collect(p:PageStamp,source:Source):List<JSONObject> {
  checkPage(p)
  val raw=try{data.readPageCache(p.scope,source.key(p))}catch(e:CancellationException){throw e}catch(_:Exception){checkPage(p);return listOf(errorRow(source.module,if(source.shape=="SINGLE")source.target else "@storage","SOURCE"))}
  checkPage(p);if(raw==null)return emptyList()
  val value=try{JSONObject(raw)}catch(_:Exception){return listOf(errorRow(source.module,if(source.shape=="SINGLE")source.target else "@storage","SOURCE"))}
  val result=mutableListOf<JSONObject>()
  fun add(id:String,form:Any?){try{if(source.module=="questions"&&id.startsWith("assignment_"))result.add(assignment(p,id,form))else result.addAll(listOfNotNull(project(p,source,id,form as? JSONObject?:error("INVALID_DRAFT_RECORD"))))}catch(_:Exception){result.add(errorRow(source.module,id))}}
  when(source.shape){
   "SINGLE"->add(source.target,value)
   "CATALOG"->try{require(value.getInt("version")==1);val forms=value.getJSONArray("forms");val seen=mutableSetOf<String>();for(i in 0 until forms.length()){val form=forms.optJSONObject(i);val id=form?.optString("key")?.takeIf{it.isNotBlank()};if(id==null||!seen.add(id))result.add(errorRow(source.module,"@record-$i"))else add(id,form)}}catch(_:Exception){result.add(errorRow(source.module,failure="SOURCE"))}
   "QUESTION_CATALOG"->{if(value.length()>0){try{val wire=JSONObject(value.getString("body"));require(wire.getString("operationId").isNotBlank()&&wire.getString("deviceId")==p.scope.deviceId&&wire.getString("datasetEpoch")==p.scope.datasetEpoch);result.add(route(JSONObject().put("module",source.module).put("id","catalog").put("label",label(source.module)).put("title","共同题库保存结果").put("text","原题库请求保留。").put("date","").put("phase","PENDING").put("protected",true).put("hasOriginalRequest",true).put("canOpen",p.scope.accountKey=="admin"),Screen.QUESTION_CATALOG))}catch(_:Exception){result.add(errorRow(source.module,"catalog"))}}}
   else->for(id in value.keys().asSequence().toList().sorted())add(id,value.opt(id))
  }
  return result
 }
 suspend fun rows(p:PageStamp):List<JSONObject> {
  checkPage(p);val result=mutableListOf<JSONObject>()
  val diaries=try{data.pageDrafts(p.scope)}catch(e:CancellationException){throw e}catch(_:Exception){checkPage(p);listOf(errorRow("diary",failure="SOURCE"))};checkPage(p)
  val operations:List<OutboxView>?=try{data.pageOperations(p.scope)}catch(e:CancellationException){throw e}catch(_:Exception){checkPage(p);null};checkPage(p)
  // Share Home's exact eligibility selector. An unresolved base, page command or
  // older-device copy can be retained without being an ordinary editable draft.
  val continuing:Set<String>?=try{data.pageContinueDrafts(p.scope).map{it.getString("id")}.toSet()}catch(e:CancellationException){throw e}catch(_:Exception){checkPage(p);null};checkPage(p)
  if(operations==null||continuing==null)result.add(errorRow("diary","@status","OPERATIONS"))
  for(original in diaries){
   if(original.optString("phase")=="UNREADABLE"){result.add(original);continue}
   val id=original.getString("id");val op=operations?.lastOrNull{it.draftId==id}
   val phase=when{original.optBoolean("locked")->"UNREADABLE";op!=null->op.state;original.optBoolean("needsReview")||original.optBoolean("pendingSelection")||operations==null||continuing==null->"REVIEW_REQUIRED";continuing?.contains(id)==true->"EDIT";else->"REVIEW_REQUIRED"}
   val row=route(JSONObject(original.toString()).put("module","diary").put("label",label("diary")).put("title","日记").put("phase",phase).put("protected",phase!="EDIT").put("hasOriginalRequest",op!=null).put("canOpen",!original.optBoolean("locked")),Screen.EDITOR,id)
   if(phase=="UNREADABLE")row.put("readFailure","RECORD")
   result.add(row)
  }
  for(source in sources){result.addAll(collect(p,source));checkPage(p)}
  return result
 }
 suspend fun load(p:PageStamp,background:Boolean=false){
  checkPage(p)
  val generation=++readGeneration
  val applied=privateDraftSync.applied.value
  if(!background)pageAccess.value=pageAccess.value.copy(busy=true)
  val all=rows(p);checkPage(p)
  if(generation==readGeneration){
   appliedAtRead=applied
   pageAccess.value=pageAccess.value.copy(phase="READY",busy=false,rows=all)
  }
 }
 suspend fun syncApplied(p:PageStamp,applied:Long){
  if(applied>appliedAtRead&&pageAccess.current(p)&&pageAccess.value.screen==Screen.DRAFTS)load(p,background=true)
 }
 private suspend fun item(p:PageStamp,module:String,id:String)=rows(p).singleOrNull{it.optString("module")==module&&it.optString("id")==id}
 private fun source(module:String,id:String)=sources.single{it.module==module&&(it.shape!="SINGLE"||it.target==id)}
 suspend fun localDraftDeletion(p:PageStamp,module:String,id:String):LocalDraftDeletion {
  checkPage(p);val row=item(p,module,id);checkPage(p)
  if(row==null)return LocalDraftDeletion("ABSENT","这份本机暂存已处理")
  if(row.optString("phase")=="UNREADABLE")return LocalDraftDeletion("REVIEW_REQUIRED","这份记录暂时无法读取，原记录仍保留。请刷新后核对，当前不能删除。")
  if(module=="question-catalog"||(module=="questions"&&id.startsWith("assignment_")))return LocalDraftDeletion("REVIEW_REQUIRED","原操作结果尚未确认，请打开原功能核对或重试；原请求保留。")
  val decision=if(module=="diary")diaryDeletion(p,id)else source(module,id).let{data.pageDraftDeletion(p.scope,it.key(p),id,it.shape){pageAccess.current(p)&&pageAccess.value.screen==Screen.DRAFTS}}
  checkPage(p)
  return if(row.optBoolean("protected")&&decision.status=="ABSENT")LocalDraftDeletion("REVIEW_REQUIRED","原保存请求仍保留，请打开原功能核对结果。")else decision
 }
 suspend fun deleteLocalDraft(p:PageStamp,module:String,id:String):Boolean=withContext(NonCancellable) {
  checkPage(p);if(localDraftDeletion(p,module,id).status!="DELETABLE")return@withContext false;checkPage(p)
  val deleted=if(module=="diary")deleteDiaryDraft(p,id)else source(module,id).let{data.deletePageDraft(p.scope,it.key(p),id,it.shape){pageAccess.current(p)&&pageAccess.value.screen==Screen.DRAFTS}}
  if(deleted){
   if(module!="diary"){if(!pageAccess.current(p)||pageAccess.value.screen!=Screen.DRAFTS)return@withContext true;pageAccess.localDraftRemoved(p,id)}
   val next=pageAccess.value.stamp
   if(next!=null&&next.scope.accountKey==p.scope.accountKey&&next.scope.deviceId==p.scope.deviceId&&next.scope.datasetEpoch==p.scope.datasetEpoch&&next.scope.scopeNonce==p.scope.scopeNonce&&next.scope.sessionGeneration==p.scope.sessionGeneration&&pageAccess.current(next)&&pageAccess.value.screen==Screen.DRAFTS)load(next)
  }
  deleted
 }
 internal suspend fun openTarget(p:PageStamp,module:String,id:String):JSONObject{
  checkPage(p);val row=checkNotNull(item(p,module,id)){"DRAFT_NO_LONGER_AVAILABLE"};checkPage(p);check(row.optBoolean("canOpen")){"DRAFT_REQUIRES_READ_REVIEW"}
  if(module=="moods")check(p.scope.accountKey=="admin"||p.scope.accountKey==row.getString("role")){"MOOD_DRAFT_OWNER_MISMATCH"}
  return row
 }
}
