package cn.heartdiary.m1.lab.data

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.*
import java.text.Normalizer
import java.util.UUID

object CatalogRules {
 const val DELETE_PHRASE="这个操作无法撤销。"
 private val invisible=android.icu.text.UnicodeSet("[[:White_Space:][:Default_Ignorable_Code_Point:][:M:]]").freeze()
 private fun trim(label:String)=label.trim{it=='\uFEFF'||it in " \t\n\r\u000B\u000C\u00A0\u1680\u2028\u2029\u202F\u205F\u3000"||it in '\u2000'..'\u200A'}
 fun normalized(label:String,kind:String="mood")=if(kind=="mood")Normalizer.normalize(trim(label),Normalizer.Form.NFC)else trim(label)
 fun valid(kind:String,label:String):Boolean {
  val value=normalized(label,kind)
  if(kind=="mood")return label.none{it.code in 0..31||it.code in 127..159||it=='\u2028'||it=='\u2029'}&&value.length<=512&&value.codePoints().anyMatch{!invisible.contains(it)}&&AlbumRules.graphemes(value) in 1..5
  return kind=="sticker"&&value.none{it=='\r'||it=='\n'}&&value.length in 1..80
 }
 fun enabled(j:JSONObject)=j.opt("enabled")==true||j.optInt("enabled",0)==1
 fun rows(catalog:JSONObject?,kind:String):List<JSONObject> {val a=catalog?.optJSONArray(if(kind=="mood")"moods"else"stickers")?:return emptyList();return (0 until a.length()).map{a.getJSONObject(it)}}
 fun selectable(j:JSONObject,kind:String)=enabled(j)&&(kind!="sticker"||j.optString("state")=="ready")
 fun asset(j:JSONObject)=albumString(j,"assetId").orEmpty().ifBlank{albumString(j,"asset_id").orEmpty()}
}

data class CatalogForm(val key:String,val kind:String,val action:String="create",val id:String?=null,val label:String="",val enabled:Boolean=true,val revision:Long=0,val ids:List<String> = emptyList(),val local:LocalOriginal?=null,val uploadId:String?=null,val verified:Boolean=false,val frozen:String?=null,val phase:String="EDIT",val message:String="",val base:JSONObject?=null,val comparison:JSONObject?=null,val previousOperations:List<String> = emptyList(),val toggleOnly:Boolean=false)
data class CatalogAdminState(val catalog:JSONObject?=null,val forms:List<CatalogForm> = emptyList(),val selected:String?=null,val busy:Boolean=false,val pending:Boolean=false,val leaving:Boolean=false,val message:String="") {val form:CatalogForm? get()=forms.find{it.key==selected}}

internal class SharedStickerCandidate(
    val page: PageStamp,
    val id: String,
    val operationId: String,
    val originalStamp: RequestStamp,
    val original: LocalOriginal,
    val store: OriginalStore,
    val preview: Bitmap,
) {
    var registered = false
    fun discard() = store.discardCache(original)
}

/** Administrative forms and the shared append action. Page reads use ReferenceCatalogRepository. */
class CatalogsRepository internal constructor(private val data:PageData,private val mediaFiles:MediaFiles,private val pageAccess:PageAccess,
 private val changed:(RequestStamp)->Unit){
 val state=MutableStateFlow(CatalogAdminState())

 internal suspend fun prepareSharedSticker(p: PageStamp, uri: Uri, visible: () -> Boolean): SharedStickerCandidate {
  fun current() = sharedStickerPage(p, visible)
  check(current())
  val account = data.pageSession(p.scope).account
  val id = UUID.randomUUID().toString()
  val operationId = UUID.randomUUID().toString()
  val stamp = p.scope.copy(entityId = id, draftRevision = 1)
  val originals = mediaFiles.originals { it == stamp && current() }
  var original: LocalOriginal? = null
  try {
   val candidate = withContext(Dispatchers.IO) {
    val copied = originals.copyPickedSticker(uri, account, stamp, temporary = true)
    original = copied
    val preview = originals.openVerified(account, copied, stamp).use { read ->
     ImageDecoder.decodeBitmap(ImageDecoder.createSource(read.file)) { decoder, info, _ ->
      val size = info.size
      val scale = minOf(1.0, 512.0 / maxOf(size.width, size.height))
      decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
      decoder.setTargetSize((size.width * scale).toInt().coerceAtLeast(1), (size.height * scale).toInt().coerceAtLeast(1))
     }
    }
    SharedStickerCandidate(p, id, operationId, stamp, copied, originals, preview)
   }
   check(current())
   original = null
   return candidate
  } finally {
   original?.let { withContext(NonCancellable + Dispatchers.IO) { originals.discardCache(it) } }
  }
 }

 internal suspend fun registerSharedSticker(p: PageStamp, candidate: SharedStickerCandidate, visible: () -> Boolean) {
  fun current() = candidate.page == p && sharedStickerPage(p, visible)
  check(current())
  if (candidate.registered) return
  val auth = data.pageSession(p.scope)
  val local = candidate.original
  val identity = JSONObject().put("deviceId", p.scope.deviceId).put("datasetEpoch", p.scope.datasetEpoch)
  val http = mediaFiles.http
  try {
   val begun = http.json("/api/v2/sticker-uploads", auth.token, JSONObject(identity.toString())
    .put("assetId", local.assetId).put("sha256", local.sha256).put("bytes", local.bytes).put("mime", local.mime), ::current)
   check(current())
   val upload = begun.getString("uploadId")
   val uploadState = begun.getString("state")
   check(upload.matches(Regex("[A-Za-z0-9_-]{1,80}")) && begun.getString("assetId") == local.assetId)
   check(uploadState in listOf("uploading", "receiving", "failed", "received", "published", "verified"))
   if (uploadState !in listOf("received", "published", "verified")) withContext(Dispatchers.IO) {
    candidate.store.openVerified(auth.account, local, candidate.originalStamp).use { read ->
     http.put(upload, auth.token, p.scope, read.file, current = ::current) {}
    }
   }
   val complete = http.json("/api/v1/uploads/$upload/complete", auth.token, identity, ::current)
   check(complete.getString("assetId") == local.assetId && complete.getString("state") == "verified")
   val receipt = http.json("/api/v2/stickers", auth.token, JSONObject(identity.toString())
    .put("assetId", local.assetId).put("id", candidate.id).put("operationId", candidate.operationId).put("label", "共享表情包"), ::current)
   val result = receipt.getJSONObject("result")
   check(receipt.getInt("status") == 200 && result.getString("kind") == "catalog" &&
    result.getString("id") == candidate.id && result.getLong("revision") >= 1)
   candidate.registered = true
   if (current()) changed(p.scope)
  } catch (e: MediaHttpException) {
   if (e.status == 401 && current()) data.applyUnauthorized(CapturedResponse(p.scope, 401, JSONObject()), current = ::current)
   throw e
  }
 }

 private fun sharedStickerPage(p: PageStamp, visible: () -> Boolean) =
  p.scope.accountKey in setOf("peng", "ping") && pageAccess.current(p) && visible()

 private val mutex=Mutex();private var sequence=0L
 private fun cacheKey(p:PageStamp)="catalogs-forms-v1|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,cacheKey(p),id,"CATALOG"){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutex.withLock {
  checkPage(p)
  if(state.value.pending){persist(p);state.value=state.value.copy(pending=false)}
  removeLocalForm(data,pageAccess,p,cacheKey(p),id,"CATALOG"){sequence++;val s=state.value;state.value=s.copy(forms=s.forms.filter{it.key!=id},selected=s.selected.takeUnless{it==id})}
 }
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)&&pageAccess.value.screen==Screen.CATALOG_ADMIN&&p.scope.accountKey=="admin"){"STALE_CATALOG_PAGE"}}
 private fun store(p:PageStamp)=mediaFiles.originals{pageAccess.current(p)}
 fun originalStamp(p:PageStamp,f:CatalogForm)=p.scope.copy(entityId=f.key,draftRevision=1)
 private fun encode(p:PageStamp,f:CatalogForm)=JSONObject().put("key",f.key).put("kind",f.kind).put("action",f.action).put("id",f.id?:JSONObject.NULL).put("label",f.label).put("enabled",f.enabled).put("revision",f.revision).put("ids",JSONArray(f.ids)).put("local",f.local?.let{store(p).encode(it)}?:JSONObject.NULL).put("uploadId",f.uploadId?:JSONObject.NULL).put("verified",f.verified).put("frozen",f.frozen?:JSONObject.NULL).put("phase",f.phase).put("message",f.message).put("base",f.base?:JSONObject.NULL).put("comparison",f.comparison?:JSONObject.NULL).put("previousOperations",JSONArray(f.previousOperations)).put("toggleOnly",f.toggleOnly)
 private fun strings(a:JSONArray?)=if(a==null)emptyList()else (0 until a.length()).map{a.getString(it)}
 private fun decode(p:PageStamp,j:JSONObject)=CatalogForm(j.getString("key"),j.getString("kind"),j.getString("action"),albumString(j,"id"),j.getString("label"),j.getBoolean("enabled"),j.getLong("revision"),strings(j.optJSONArray("ids")),j.optJSONObject("local")?.let{store(p).decode(it)},albumString(j,"uploadId"),j.optBoolean("verified"),albumString(j,"frozen"),j.getString("phase").let{if(it in listOf("SENDING","AUTH_REQUIRED"))"PENDING"else it},j.optString("message"),j.optJSONObject("base"),j.optJSONObject("comparison"),strings(j.optJSONArray("previousOperations")),j.optBoolean("toggleOnly"))
 private suspend fun persist(p:PageStamp){checkPage(p);val s=state.value;val json=JSONObject().put("version",1).put("selected",s.selected?:JSONObject.NULL).put("forms",JSONArray(s.forms.map{encode(p,it)}));check(data.writePageCache(p.scope,cacheKey(p),json.toString(),current={pageAccess.current(p)}));checkPage(p)}
 private suspend fun save(p:PageStamp,f:CatalogForm){checkPage(p);state.value=state.value.copy(forms=state.value.forms.map{if(it.key==f.key)f else it});persist(p)}
 suspend fun load(p:PageStamp)=mutex.withLock {
  checkPage(p);val cached=data.readPageCache(p.scope,cacheKey(p))?.let(::JSONObject);checkPage(p)
  val forms=cached?.getJSONArray("forms")?.let{a->(0 until a.length()).map{decode(p,a.getJSONObject(it))}}?:emptyList()
  state.value=CatalogAdminState(forms=forms,selected=cached?.let{albumString(it,"selected")})
  pageAccess.value=pageAccess.value.copy(phase="READY");refreshLocked(p)
 }
 private fun validated(j:JSONObject):JSONObject {require(j.getLong("revision")>=0);for(kind in listOf("mood","sticker")){val rows=CatalogRules.rows(j,kind);require(rows.map{it.getString("id")}.distinct().size==rows.size);for(row in rows)require(row.getString("id").isNotEmpty())};return JSONObject(j.toString())}
 private suspend fun read(p:PageStamp):JSONObject? {checkPage(p);val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/admin/catalogs",a.token);checkPage(p);if(r.status==200)return validated(r.body);state.value=state.value.copy(message=when(r.status){401->"需要重新登录，原稿和原请求保留";403->"只有管理员可以维护词库与表情包";else->"目录读取失败，已读资料与本机原稿保留"});if(r.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,r.body));return null}
 private suspend fun refreshLocked(p:PageStamp){checkPage(p);state.value=state.value.copy(busy=true);try{val catalog=read(p);checkPage(p);if(catalog!=null)state.value=state.value.copy(catalog=catalog,message="目录已读取；本机原稿仍按原版本保留")}catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))state.value=state.value.copy(message="目录读取失败，请重试；本机原稿和原请求保留")}finally{if(pageAccess.current(p))state.value=state.value.copy(busy=false)}}
 suspend fun refresh(p:PageStamp)=mutex.withLock{refreshLocked(p)}
 private suspend fun open(p:PageStamp,f:CatalogForm){checkPage(p);check(!state.value.busy&&!state.value.pending&&!state.value.leaving);state.value=state.value.copy(forms=state.value.forms+f,selected=f.key);persist(p)}
 suspend fun create(p:PageStamp,kind:String)=mutex.withLock {checkPage(p);require(kind in listOf("mood","sticker"));val c=checkNotNull(state.value.catalog);open(p,CatalogForm(UUID.randomUUID().toString(),kind,id=UUID.randomUUID().toString(),revision=c.getLong("revision"),base=JSONObject(c.toString())))}
 suspend fun edit(p:PageStamp,kind:String,id:String)=mutex.withLock {checkPage(p);val c=checkNotNull(state.value.catalog);val row=CatalogRules.rows(c,kind).single{it.getString("id")==id};open(p,CatalogForm(UUID.randomUUID().toString(),kind,"update",id,row.getString("label"),CatalogRules.enabled(row),c.getLong("revision"),base=JSONObject(c.toString())))}
 suspend fun select(p:PageStamp,key:String?)=mutex.withLock {checkPage(p);check(!state.value.busy&&!state.value.pending);require(key==null||state.value.forms.any{it.key==key});state.value=state.value.copy(selected=key);persist(p)}
 fun editable(f:CatalogForm)=f.phase=="EDIT"&&f.frozen==null&&!state.value.busy&&!state.value.leaving
 fun editVisible(p:PageStamp,label:String?=null,enabled:Boolean?=null):Long? {if(!pageAccess.current(p)||pageAccess.value.screen!=Screen.CATALOG_ADMIN||p.scope.accountKey!="admin")return null;val f=state.value.form?:return null;if(!editable(f))return null;state.value=state.value.copy(forms=state.value.forms.map{if(it.key==f.key)it.copy(label=label?:it.label,enabled=enabled?:it.enabled)else it},pending=true);return ++sequence}
 suspend fun persistEdit(p:PageStamp,ticket:Long)=mutex.withLock {checkPage(p);if(ticket!=sequence)return@withLock;persist(p);if(pageAccess.current(p)&&ticket==sequence)state.value=state.value.copy(pending=false)}
 suspend fun flushPending(p:PageStamp){checkPage(p);state.value=state.value.copy(leaving=true);try{mutex.withLock{checkPage(p);persist(p);state.value=state.value.copy(pending=false)}}catch(e:Exception){cancelLeaving(p);throw e}}
 fun cancelLeaving(p:PageStamp){if(pageAccess.current(p))state.value=state.value.copy(leaving=false)}
 suspend fun choose(p:PageStamp,uri:Uri)=mutex.withLock {
  checkPage(p);val f=checkNotNull(state.value.form);check(editable(f)&&f.kind=="sticker"&&f.action=="create");state.value=state.value.copy(busy=true)
  var copied:LocalOriginal?=null;val originals=store(p)
  try{val a=data.pageSession(p.scope);copied=withContext(Dispatchers.IO){originals.copyPickedSticker(uri,a.account,originalStamp(p,f))};checkPage(p);withContext(NonCancellable){save(p,f.copy(local=copied,verified=false,uploadId=null,message="静态原件已加密暂存本机，透明背景保留；尚未上传"));copied=null}}
  catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))save(p,f.copy(message="无法暂存这份表情包。请选择静态 PNG、JPEG 或 WebP（最多12MiB、3200万像素），本机原稿保留"))}finally{copied?.let{withContext(Dispatchers.IO){originals.discardUnpublished(it)}};if(pageAccess.current(p))state.value=state.value.copy(busy=false)}
 }
 fun valid(f:CatalogForm)=when(f.action){"reorder"->f.ids.isNotEmpty()&&f.ids.distinct().size==f.ids.size;"delete"->f.id!=null;else->(f.toggleOnly||CatalogRules.valid(f.kind,f.label))&&(f.kind!="sticker"||f.action!="create"||f.local!=null)}
 private fun freeze(p:PageStamp,f:CatalogForm,phrase:String?=null):CatalogForm {
  require(valid(f));val payload=JSONObject().put("kind",f.kind).put("action",f.action)
  f.id?.let{payload.put("id",it)}
  when(f.action){"delete"->{require(phrase==CatalogRules.DELETE_PHRASE);payload.put("confirm",phrase)};"reorder"->payload.put("ids",JSONArray(f.ids));else->{if(!f.toggleOnly)payload.put("label",CatalogRules.normalized(f.label,f.kind));payload.put("enabled",f.enabled);if(f.kind=="sticker"&&f.action=="create")payload.put("assetId",checkNotNull(f.local).assetId)}}
  return f.copy(label=if(!f.toggleOnly&&f.action in listOf("create","update"))CatalogRules.normalized(f.label,f.kind)else f.label,frozen=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision).put("payload",payload).toString(),phase="PENDING")
 }
 suspend fun submit(p:PageStamp,phrase:String?=null)=mutex.withLock {checkPage(p);check(!state.value.busy&&!state.value.pending&&!state.value.leaving);val original=checkNotNull(state.value.form);check(original.phase in listOf("EDIT","PENDING"));val retry=original.frozen!=null;val f=if(retry)original else freeze(p,original,phrase);save(p,f);runSend(p,f,retry)}
 suspend fun toggle(p:PageStamp,kind:String,id:String)=mutex.withLock {checkPage(p);val c=checkNotNull(state.value.catalog);val row=CatalogRules.rows(c,kind).single{it.getString("id")==id};val f=CatalogForm(UUID.randomUUID().toString(),kind,"update",id,row.getString("label"),!CatalogRules.enabled(row),c.getLong("revision"),base=JSONObject(c.toString()),toggleOnly=true);open(p,f);val frozen=freeze(p,f);save(p,frozen);runSend(p,frozen,false)}
 suspend fun reorder(p:PageStamp,kind:String,id:String,delta:Int)=mutex.withLock {checkPage(p);require(delta in listOf(-1,1));val c=checkNotNull(state.value.catalog);val ids=CatalogRules.rows(c,kind).map{it.getString("id")}.toMutableList();val at=ids.indexOf(id);require(at>=0&&at+delta in ids.indices);java.util.Collections.swap(ids,at,at+delta);val f=CatalogForm(UUID.randomUUID().toString(),kind,"reorder",revision=c.getLong("revision"),ids=ids,base=JSONObject(c.toString()));open(p,f);val frozen=freeze(p,f);save(p,frozen);runSend(p,frozen,false)}
 suspend fun delete(p:PageStamp,kind:String,id:String,displayed:JSONObject,revision:Long,phrase:String)=mutex.withLock {checkPage(p);val c=checkNotNull(state.value.catalog);check(c.getLong("revision")==revision&&CatalogRules.rows(c,kind).single{it.getString("id")==id}.toString()==displayed.toString());val f=CatalogForm(UUID.randomUUID().toString(),kind,"delete",id,displayed.getString("label"),CatalogRules.enabled(displayed),revision,base=JSONObject(c.toString()));open(p,f);val frozen=freeze(p,f,phrase);save(p,frozen);runSend(p,frozen,false)}
 private suspend fun runSend(p:PageStamp,f:CatalogForm,retry:Boolean){state.value=state.value.copy(busy=true);try{send(p,f,retry)}finally{if(pageAccess.current(p))state.value=state.value.copy(busy=false)}}
 private suspend fun acknowledge(p:PageStamp,f:CatalogForm,body:JSONObject){val result=body.getJSONObject("result");check(body.getInt("status")==200&&result.getString("kind")=="catalog"&&result.getLong("revision")==f.revision+1&&(f.id==null||result.optString("id")==f.id)){"CATALOG_RECEIPT_MISMATCH"};changed(p.scope);save(p,f.copy(phase="SAVED",frozen=null,message=if(f.action=="delete")"已删除，无法撤销"else"已保存并同步"));try{val c=read(p);if(c!=null)state.value=state.value.copy(catalog=c)}catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))state.value=state.value.copy(message="操作已确认；列表未刷新，请手动刷新")}}
 private suspend fun classify(p:PageStamp,f:CatalogForm,status:Int,body:JSONObject){val code=body.optString("code");val phase=when(status){401->"AUTH_REQUIRED";403->"FORBIDDEN";409->if(code=="REVISION_CONFLICT")"CONFLICT"else if(code in listOf("DATASET_EPOCH_MISMATCH","DATASET_CHANGED","DEVICE_REVOKED","DEVICE_MISMATCH"))"IDENTITY_CHANGED"else"REVIEW_REQUIRED";412->"IDENTITY_CHANGED";400,404,413,415,422->"REVIEW_REQUIRED";else->"PENDING"};save(p,f.copy(phase=phase,message=when(phase){"CONFLICT"->"词库或表情包已有新版本。本机完整原稿和原请求保留，请逐项比较后明确重新准备";"AUTH_REQUIRED"->"需要重新登录；原件、原稿和原请求保留";"FORBIDDEN"->"当前账号无权维护目录，原稿保留";"IDENTITY_CHANGED"->"身份或资料空间变化；原请求不会改投";"REVIEW_REQUIRED"->if(code.contains("USE")||code.contains("REFERENC"))"这项资料仍被使用，不能删除；可选择停用以保留历史"else"服务未接受本次操作（$code），请核对；原稿和原请求保留";else->"同步未确认，原件和原请求保留；请手动重试原操作"}));if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,body))}
 private suspend fun send(p:PageStamp,initial:CatalogForm,retry:Boolean){var f=initial
  try{checkPage(p);val a=data.pageSession(p.scope);val envelope=JSONObject(checkNotNull(f.frozen));check(envelope.getString("deviceId")==p.scope.deviceId&&envelope.getString("datasetEpoch")==p.scope.datasetEpoch&&envelope.getLong("expectedRevision")==f.revision&&envelope.getJSONObject("payload").getString("kind")==f.kind)
   if(retry){val receipt=data.api.call("GET","/api/v1/operations/${envelope.getString("operationId")}",a.token);checkPage(p);if(receipt.status==200){acknowledge(p,f,receipt.body);return};if(receipt.status!=404||receipt.body.optString("code")!="NOT_FOUND"){classify(p,f,receipt.status,receipt.body);return}}
   save(p,f.copy(phase="SENDING",message="正在同步本次明确确认的操作…"))
   if(f.kind=="sticker"&&f.action=="create"&&!f.verified){val local=checkNotNull(f.local);val identity=JSONObject().put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch);val http=mediaFiles.http;val begun=http.json("/api/v2/admin/sticker-uploads",a.token,JSONObject(identity.toString()).put("assetId",local.assetId).put("sha256",local.sha256).put("bytes",local.bytes).put("mime",local.mime));checkPage(p);val upload=begun.getString("uploadId");require(upload.matches(Regex("[A-Za-z0-9_-]{1,80}")));check(begun.getString("assetId")==local.assetId&&(f.uploadId==null||f.uploadId==upload));val status=begun.getString("state");check(status in listOf("uploading","receiving","failed","received","published","verified"));f=f.copy(uploadId=upload);save(p,f)
    if(status !in listOf("received","published","verified"))withContext(Dispatchers.IO){store(p).openVerified(a.account,local,originalStamp(p,f)).use{http.put(upload,a.token,p.scope,it.file){check(pageAccess.current(p)){"STALE_STICKER_UPLOAD"}}}}
    checkPage(p);val complete=http.json("/api/v1/uploads/$upload/complete",a.token,identity);checkPage(p);check(complete.getString("assetId")==local.assetId&&complete.getString("state")=="verified");f=f.copy(verified=true);save(p,f)
   }
   checkPage(p);val r=data.api.call("PUT","/api/v2/admin/catalogs",a.token,f.frozen);checkPage(p);if(r.status==200)acknowledge(p,f,r.body)else classify(p,f,r.status,r.body)
  }catch(e:CancellationException){throw e}catch(e:MediaHttpException){if(pageAccess.current(p))classify(p,f,e.status,JSONObject())}catch(_:Exception){if(pageAccess.current(p))save(p,f.copy(phase="PENDING",message="上传或同步未确认，原件与固定原请求保留；请手动重试"))}
 }
 suspend fun fetchConflict(p:PageStamp)=mutex.withLock {checkPage(p);val f=checkNotNull(state.value.form);check(f.phase=="CONFLICT");val c=read(p);if(c!=null){save(p,f.copy(comparison=c));state.value=state.value.copy(catalog=c)}}
 suspend fun rebase(p:PageStamp,displayed:JSONObject)=mutex.withLock {checkPage(p);val f=checkNotNull(state.value.form);check(f.phase=="CONFLICT"&&f.comparison?.toString()==displayed.toString());val live=read(p)?:return@withLock;if(live.toString()!=displayed.toString()){save(p,f.copy(comparison=live,message="目录再次变化，请重新逐项核对"));return@withLock};if(f.action in listOf("update","delete")&&CatalogRules.rows(live,f.kind).none{it.getString("id")==f.id}){save(p,f.copy(message="原项目已不存在，原稿保留；不能覆盖或自动重建"));return@withLock};if(f.action=="reorder"&&CatalogRules.rows(live,f.kind).map{it.getString("id")}.toSet()!=f.ids.toSet()){save(p,f.copy(message="目录项目发生增减；原顺序保留，请返回列表重新明确调整"));return@withLock};save(p,f.copy(revision=live.getLong("revision"),base=live,frozen=null,phase="EDIT",comparison=null,previousOperations=f.previousOperations+checkNotNull(f.frozen),message="已明确核对，本机内容仍保留；请再次保存才会提交"));state.value=state.value.copy(catalog=live)}
 suspend fun reopenRefused(p:PageStamp)=mutex.withLock {checkPage(p);val f=checkNotNull(state.value.form);check(f.phase=="REVIEW_REQUIRED");val fixed=checkNotNull(f.frozen);val a=data.pageSession(p.scope);val receipt=data.api.call("GET","/api/v1/operations/${JSONObject(fixed).getString("operationId")}",a.token);checkPage(p);if(receipt.status==200)acknowledge(p,f,receipt.body)else if(receipt.status==404&&receipt.body.optString("code")=="NOT_FOUND")save(p,f.copy(frozen=null,phase="EDIT",previousOperations=f.previousOperations+fixed,message="已核对原请求没有成功回执，请修改后明确再次保存"))else classify(p,f,receipt.status,receipt.body)}
}
