package cn.heartdiary.m1.lab
import android.content.Context
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import cn.heartdiary.m1.lab.auth.*
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.sync.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import cn.heartdiary.m1.lab.media.*
data class LabUi(val accountKey:String?=null,val draftId:String?=null,val text:String="",val localRevision:Long=0,val ackRevision:Long=0,val message:String="未登录",val stamp:RequestStamp?=null,val draftIds:List<String> = emptyList()){override fun toString()="LabUi($accountKey,$draftId,$localRevision,$ackRevision)"}
data class DraftView(val id:String,val text:String,val localRevision:Long,val remoteRevision:Long?){override fun toString()="DraftView($id,$localRevision)"}
data class OutboxView(val operationId:String,val draftId:String,val submitRevision:Long,val state:String,val remoteRevision:Long?,val canCheckSave:Boolean=false)
data class DraftPhotoUi(val attachmentId:String,val assetId:String,val local:LocalOriginal,val uploadId:String?,val verified:Boolean,val serverLinked:Boolean=false)
class DraftPresentation(val row:DraftRow,val fields:JSONObject,val photos:List<DraftPhotoUi>,val sourceCurrent:Boolean,val pendingSelection:Boolean,val operation:OutboxView?,
 val hasContent:Boolean=hasDiaryDraftContent(fields,row,photos.isNotEmpty())){override fun toString()="DraftPresentation(${row.draftId},${row.localRevision})"}
data class RemoteDraftPhoto(val attachmentId:String,val local:LocalOriginal)
data class ReviewOriginal(val attachmentId:String,val local:LocalOriginal)
class DraftReview internal constructor(val stamp:RequestStamp,val text:String,val date:String,val original:LocalOriginal?,internal val sourceCipherHash:String,internal val fields:String?=null,val originals:List<ReviewOriginal> = emptyList(),internal val sourceSetHash:String=""){override fun toString()="DraftReview(protected)"}
class DraftReviewReceipt internal constructor(val id:String,val stamp:RequestStamp?,val reconciled:Boolean)
class RecoveryView internal constructor(val revision:Long,val deleted:Boolean,val history:org.json.JSONArray,val remoteText:String?,val ownerRole:String?){override fun toString()="RecoveryView($revision,$deleted)"}
class RecoveryCommand internal constructor(val stamp:RequestStamp,internal val method:String,internal val path:String,internal val envelope:String){override fun toString()="RecoveryCommand(protected)"}
data class RequestStamp(val accountKey:String,val deviceId:String,val sessionGeneration:Long,val scopeNonce:String,val datasetEpoch:String,val requestId:String=UUID.randomUUID().toString(),val entityId:String?=null,val draftRevision:Long?=null,val submitRevision:Long?=null,val mediaGeneration:String?=null)
class CapturedResponse(val stamp:RequestStamp,val status:Int,val body:org.json.JSONObject,val operationId:String?=null){override fun toString()="CapturedResponse($status)"}
enum class SubmissionDelivery { ACKNOWLEDGED, RETRY, PAUSED }
fun submissionMessage(state:String)=when(state){"ACK"->"实验服务端已确认";"PENDING"->"已提交，等待自动补传；未确认的修改仍仅在本机";"CONFLICT"->"服务端已有新版本，自动补传已暂停，请核对冲突";"CATALOG_REJECTED"->"所选心情词或表情包已不可用，请核对上次保存结果后更换或移除素材";"AUTH_REQUIRED"->"身份已失效，补传已暂停；重新登录后请明确重试";"LOCAL_REVIEW"->"原件或提交内容需核对，补传已暂停";"REVIEW_REQUIRED"->"旧身份或旧队列需人工核对，未自动重放";"REJECTED"->"服务端拒绝此提交，已停止重试，请核对内容与权限";else->"本机内容保留"}
class LabEngine private constructor(private val context:Context){
 internal val applicationContext get()=context
 val state=MutableStateFlow(LabUi())
 private val dependencies=AppDependencies(context)
 internal val db=dependencies.database
 internal val protection=dependencies.protection
 internal val sessions=dependencies.sessions
 internal val api=dependencies.api
 internal val mediaFiles=dependencies.mediaFiles
 private val catalogStorage=object:ReferenceCatalogStorage {
  override suspend fun readCatalogSnapshot(stamp:RequestStamp,key:String):String?=locked {
   check(key==ReferenceCachePolicy.catalogKey(BuildConfig.API_BASE,stamp)&&fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_CATALOG_SCOPE"}
   val a=account()
   db.withTransaction {
    for(row in db.drafts().mediaCaches(a.accountKey,CATALOG_CACHE_PREFIX))if(row.entryId!=key)db.drafts().removeCache(a.accountKey,row.entryId)
    try{privateCache(a,key)}catch(e:CancellationException){throw e}catch(_:Exception){db.drafts().removeCache(a.accountKey,key);null}
   }
  }
  override suspend fun writeCatalogSnapshot(stamp:RequestStamp,key:String,value:String?)=locked {
   check(key==ReferenceCachePolicy.catalogKey(BuildConfig.API_BASE,stamp)&&fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_CATALOG_SCOPE"}
   require(value==null||value.toByteArray(Charsets.UTF_8).size<=CATALOG_PAYLOAD_LIMIT+160)
   storePrivateCache(account(),key,value)
  }
 }
 internal val referenceCatalogs:ReferenceCatalogRepository by lazy {
  ReferenceCatalogRepository(BuildConfig.API_BASE,CoroutineScope(SupervisorJob()+Dispatchers.IO),::isCurrentOperation,
   catalogStorage::readCatalogSnapshot,catalogStorage::writeCatalogSnapshot,
   {scope,path,tag->
    val session=pageSession(scope)
    api.call("GET",path,session.token,ifNoneMatch=tag,current={isCurrentOperation(scope)})
   },{scope,reply->applyUnauthorized(CapturedResponse(scope,reply.status,reply.body))},
   System::currentTimeMillis,android.os.SystemClock::elapsedRealtime)
 }
 internal val pageData:AppPageData=object:AppPageData {
 override val api get()=this@LabEngine.api
 override suspend fun pageSession(stamp:RequestStamp)=this@LabEngine.pageSession(stamp)
 override suspend fun applyUnauthorized(response:CapturedResponse, notice:String?, current:()->Boolean)=this@LabEngine.applyUnauthorized(response, notice, current)
 override suspend fun readPageCache(stamp:RequestStamp, key:String)=this@LabEngine.readPageCache(stamp, key)
 override suspend fun writePageCache(stamp:RequestStamp, key:String, value:String, immutable:Boolean, current:()->Boolean, accept:(()->Boolean)?)=this@LabEngine.writePageCache(stamp, key, value, immutable, current, accept)
 override suspend fun pageDraftDeletion(stamp:RequestStamp, key:String, id:String, shape:String, current:()->Boolean)=this@LabEngine.pageDraftDeletion(stamp, key, id, shape, current)
 override suspend fun deletePageDraft(stamp:RequestStamp, key:String, id:String, shape:String, current:()->Boolean)=this@LabEngine.deletePageDraft(stamp, key, id, shape, current)
 override suspend fun preparePrivateFormSubmission(stamp:RequestStamp, key:String, slot:String)=this@LabEngine.preparePrivateFormSubmission(stamp, key, slot)
 override suspend fun readDisposableCache(stamp:RequestStamp, key:String)=this@LabEngine.readDisposableCache(stamp, key)
 override suspend fun writeDisposableCache(stamp:RequestStamp, key:String, value:String, keep:Int, current:()->Boolean)=this@LabEngine.writeDisposableCache(stamp, key, value, keep, current)
 override suspend fun removeDisposableCache(stamp:RequestStamp, key:String, current:()->Boolean)=this@LabEngine.removeDisposableCache(stamp, key, current)
 override suspend fun dropAlbumCacheFamily(stamp:RequestStamp, prefix:String, current:()->Boolean) { this@LabEngine.dropAlbumCacheFamily(stamp, prefix, current) }
 override suspend fun pageContinueDrafts(stamp:RequestStamp)=this@LabEngine.pageContinueDrafts(stamp)
 override suspend fun pageDrafts(stamp:RequestStamp)=this@LabEngine.pageDrafts(stamp)
 override suspend fun pageOperations(stamp:RequestStamp)=this@LabEngine.pageOperations(stamp)
 override fun favoriteBodyHash(fields:JSONObject, photos:JSONArray)=this@LabEngine.favoriteBodyHash(fields, photos)
 override suspend fun acknowledgeFavorite(stamp:RequestStamp, id:String, expected:Long, expectedOrder:Long, bodyHash:String?, favorite:Boolean, revision:Long, order:Long) { this@LabEngine.acknowledgeFavorite(stamp, id, expected, expectedOrder, bodyHash, favorite, revision, order) }
 override suspend fun currentDeviceInstallation(capturedNonce:String)=this@LabEngine.currentDeviceInstallation(capturedNonce)
 override suspend fun noteSecurityRequest(stamp:RequestStamp, targetRole:String, password:Boolean) { this@LabEngine.noteSecurityRequest(stamp, targetRole, password) }
 override suspend fun resolveSecurityRequest(stamp:RequestStamp) { this@LabEngine.resolveSecurityRequest(stamp) }
}
 internal val deviceSessions:DeviceSessions=object:DeviceSessions {
 override val api get()=this@LabEngine.api
 override val accountKey get()=this@LabEngine.state.value.accountKey
 override val stamp get()=this@LabEngine.state.value.stamp
 override suspend fun captureDeviceAuthNonce()=this@LabEngine.captureDeviceAuthNonce()
 override suspend fun currentDeviceInstallation(capturedNonce:String)=this@LabEngine.currentDeviceInstallation(capturedNonce)
 override suspend fun currentDeviceToken(capturedNonce:String,installationId:String)=this@LabEngine.currentDeviceToken(capturedNonce,installationId)
 override suspend fun acceptDeviceSession(capturedNonce:String,installationId:String,body:JSONObject)=
  this@LabEngine.acceptDeviceSession(capturedNonce,installationId,body)
 override suspend fun renewDeviceSession(expected:RequestStamp,installationId:String,body:JSONObject)=
  this@LabEngine.renewDeviceSession(expected,installationId,body)
 override suspend fun rejectDeviceSession(expected:RequestStamp)=
  this@LabEngine.applyUnauthorized(CapturedResponse(expected,401,JSONObject()),"设备会话已失效，本机内容保留")
 override suspend fun lockDeviceSession(capturedNonce:String,installationId:String,includeLegacy:Boolean)=
  this@LabEngine.lockDeviceSession(capturedNonce,installationId,includeLegacy)
}
 internal val originals=mediaFiles.originals(::isCurrentMedia)
 private val drafts=dependencies.drafts
 private val entries=dependencies.entries
 private val privateDiary=PrivateDiaryDraft(db,drafts,entries,originals)
 internal val privateDraftSync=PrivateDraftSync(context,db,protection,originals,api,::isCurrentOperation,::pageSession).also {
  it.applyRemote=::applyPrivateDraft
  it.migrateLocal=::migratePrivateDrafts
  it.reconcileLocalOperations=::reconcilePrivateForms
 }
 private val formReceiptOffset=java.util.concurrent.atomic.AtomicInteger()
 @Volatile internal var privateDraftEditorAllows:(RequestStamp,String,String?)->Boolean={_,_,_->false}
 private val fence=dependencies.fence
 private val mutex=Mutex()
 private val mediaOperations:MediaOperations=object:MediaOperations {
 override val originals get()=this@LabEngine.originals
 override fun isCurrentMedia(stamp:RequestStamp)=this@LabEngine.isCurrentMedia(stamp)
 override fun isCurrentOperation(stamp:RequestStamp)=this@LabEngine.isCurrentOperation(stamp)
 override fun operationOriginalStore(stamp:RequestStamp)=this@LabEngine.operationOriginalStore(stamp)
 override suspend fun applyUnauthorized(response:CapturedResponse)=this@LabEngine.applyUnauthorized(response)
 override suspend fun mediaSession(stamp:RequestStamp, assetId:String?)=this@LabEngine.mediaSession(stamp, assetId)
 override suspend fun photo(stamp:RequestStamp)=this@LabEngine.photo(stamp)
 override suspend fun firstAttachment(stamp:RequestStamp)=this@LabEngine.firstAttachment(stamp)
 override suspend fun acceptPhoto(stamp:RequestStamp, local:LocalOriginal, selectionId:String?)=this@LabEngine.acceptPhoto(stamp, local, selectionId)
 override suspend fun attachmentSession(stamp:RequestStamp, id:String, expected:LocalOriginal?)=this@LabEngine.attachmentSession(stamp, id, expected)
 override suspend fun updateAttachmentUpload(stamp:RequestStamp, id:String, asset:String, uploadId:String, verified:Boolean)=this@LabEngine.updateAttachmentUpload(stamp, id, asset, uploadId, verified)
 override suspend fun updatePhoto(stamp:RequestStamp, assetId:String, uploadId:String, verified:Boolean)=this@LabEngine.updatePhoto(stamp, assetId, uploadId, verified)
 override suspend fun cachedMedia(stamp:RequestStamp, assetId:String, variant:String, expectedHash:String?)=this@LabEngine.cachedMedia(stamp, assetId, variant, expectedHash)
 override suspend fun publishMedia(stamp:RequestStamp, local:LocalOriginal, variant:String)=this@LabEngine.publishMedia(stamp, local, variant)
 override suspend fun mediaPublished(stamp:RequestStamp, local:LocalOriginal, variant:String)=this@LabEngine.mediaPublished(stamp, local, variant)
}
 internal val media=MediaCoordinator(mediaOperations,mediaFiles.http)
 private val submissions=SubmissionCoordinator(api,originals,::captureSubmission,::verifySubmission,::markLegacyReceiptMissing) {
  stamp,attachmentId,original,progress -> media.uploadAttachment(stamp,attachmentId,original,progress)
 }
 private var initialized=false
 private var queueRestoredScope:String?=null
 private var selectedId:String?=null
 private var workingDiary:DraftRow?=null
 private var workingPhotoSelection:JSONObject?=null
 private fun clearWorkingDiary(){workingDiary=null;workingPhotoSelection=null}
 private fun workingDiary(a:AccountRow,id:String)=workingDiary?.takeIf{
  it.draftId==id&&it.accountKey==a.accountKey&&it.sourceDeviceId==a.deviceId&&it.sourceEpoch==a.datasetEpoch
 }
 private suspend fun editorRow(a:AccountRow,id:String)=workingDiary(a,id)?:db.drafts().get(a.accountKey,id)
 private var mediaGeneration=UUID.randomUUID().toString()
 private var securityRequest:Pair<RequestStamp,String>?=null
 internal suspend fun noteSecurityRequest(stamp:RequestStamp,targetRole:String,password:Boolean)=locked {
  check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"}
  // This marker contains no credentials and survives a later 401 only in memory.
  securityRequest=stamp to if(password)"${securityRoleName(targetRole)}的密码提交结果未确认。请用新密码正常登录目标账号核对，勿重复提交。本机内容保留。"else"设备退出操作结果未确认，请正常登录后刷新设备列表核对。本机内容保留。"
 }
 internal suspend fun resolveSecurityRequest(stamp:RequestStamp)=locked {if(securityRequest?.first==stamp)securityRequest=null}
 private suspend fun <T> locked(action:suspend ()->T):T=withContext(Dispatchers.IO){mutex.withLock{action()}}
 private suspend fun ready(restoreQueue:Boolean){val restore=locked {
  if(!initialized){originals.cleanupAfterProcessStart();mediaFiles.stickerAssets.cleanupAfterStart();db.withTransaction{
   val old=db.sessions().scope();val row=old?.accountKey?.let{db.sessions().account(it)}
   val key=row?.takeIf{it.authorized&&it.accountKey in listOf("peng","ping")&&
    (BuildConfig.LEGACY_FIXTURE_LOGIN||sessions.installation(it)!=null)}?.accountKey
   if(key==null&&row?.authorized==true)db.sessions().lock(row.accountKey)
   db.sessions().scope(ScopeRow(accountKey=key,nonce=UUID.randomUUID().toString()))
  };initialized=true;refresh()}
  val current=state.value.stamp?.scopeNonce
  if(restoreQueue&&current!=null&&queueRestoredScope!=current){queueRestoredScope=current;current}else null
 };if(restore!=null)resumeSubmittedOperations(restore)}
 private suspend fun account():AccountRow {val scope=checkNotNull(db.sessions().scope());return checkNotNull(scope.accountKey?.let{db.sessions().account(it)}).also{check(it.authorized){"AUTH_REQUIRED"}}}
 private fun privateAccount(a:AccountRow)=a.accountKey in listOf("peng","ping")&&sessions.installation(a)!=null
 private fun syncClaimKey(a:AccountRow,id:String)="diary-sync-claim|${a.datasetEpoch}|$id"
 private suspend fun privateCache(a:AccountRow,key:String):String?=
  db.drafts().cached(a.accountKey,key)?.let{protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",it.contentCipher)}
 private suspend fun storePrivateCache(a:AccountRow,key:String,value:String?) {
  if(value==null)db.drafts().removeCache(a.accountKey,key)
  else db.drafts().cache(CacheRow(a.accountKey,key,1,protection.encrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",value)))
 }
 private suspend fun recordPrivateDiary(stamp:RequestStamp,a:AccountRow,id:String,legacy:Boolean=false) {
  if(!privateAccount(a))return
  val row=db.drafts().get(a.accountKey,id)?:return
  if(!row.photoSetManaged||row.sourceEpoch!=a.datasetEpoch||row.localRevision<=(row.lastAckRevision?:0))return
  if(!legacy&&row.sourceDeviceId!=a.deviceId)return
  if(db.drafts().cached(a.accountKey,selectionKey(id))!=null||knownReview(a,id))return
  if(legacy&&(db.outbox().unresolved(a.accountKey,id)!=null||row.sourceDeviceId!=a.deviceId&&row.remoteRevision!=null))return
  val snapshot=try{privateDiary.snapshot(a,row,legacy)}catch(e:CancellationException){throw e}catch(_:Exception){return}
  val content=requireNotNull(snapshot.content)
  if(row.remoteRevision==null&&!hasDiaryDraftContent(content.getJSONObject("fields"),row,snapshot.files.isNotEmpty(),
    content.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME)))return
  privateDraftSync.record(stamp,a,snapshot)
 }
 private suspend fun recordPrivateForms(stamp:RequestStamp,a:AccountRow,key:String,old:String?,value:String,legacy:Boolean=false) {
  if(!privateAccount(a)||PrivateDraftForms.kind(a.accountKey,a.datasetEpoch,a.deviceId,key)==null)return
  for(change in PrivateDraftForms.capture(a.accountKey,a.datasetEpoch,a.deviceId,key,old,value,legacy)){
   val file=try{change.localAttachment?.let(originals::decode)}catch(_:Exception){continue}
   if(file!=null&&(file.accountKey!=a.accountKey||file.datasetEpoch!=a.datasetEpoch||file.bucket!="drafts"))continue
   privateDraftSync.record(stamp,a,PrivateDraftEdit(change.kind,change.draftId,change.targetId,change.content,
    listOfNotNull(file),change.operationId,change.legacy,change.cleared))
  }
 }
 private suspend fun migratePrivateDrafts(stamp:RequestStamp,current:()->Boolean)=locked {
  if(!current()||!fence.current(stamp)||!isCurrentOperation(stamp))return@locked
  val a=account();if(!privateAccount(a))return@locked
  db.withTransaction {
   for(id in db.drafts().ids(a.accountKey)){
    if(!current())return@withTransaction
    recordPrivateDiary(stamp,a,id,legacy=true)
   }
   for(key in PrivateDraftForms.keys(a.accountKey,a.datasetEpoch,a.deviceId)){
    if(!current())return@withTransaction
    val raw=try{privateCache(a,key)}catch(e:CancellationException){throw e}catch(_:Exception){null}?:continue
    recordPrivateForms(stamp,a,key,null,raw,legacy=true)
   }
  }
 }
 private fun privateFormSubmissionKey(a:AccountRow,id:String)="private-form-submit|${a.datasetEpoch}|${a.deviceId}|$id"
 private suspend fun originalFormSubmission(a:AccountRow,id:String):PrivateDraftSubmission?=
  privateCache(a,privateFormSubmissionKey(a,id))?.let(::JSONObject)?.let{saved->
   saved.optString("mutationId").takeIf(String::isNotBlank)?.let{PrivateDraftSubmission(saved.getString("draftId"),it)}
  }
 private suspend fun reconcilePrivateForms(stamp:RequestStamp,guard:()->Boolean) {
  fun current()=guard()&&isCurrentOperation(stamp)
  fun safe(command:PrivateFormReceipt)=current()&&privateDraftEditorAllows(stamp,command.kind,command.targetId)
  val commands=locked {
   if(!current()||!fence.current(stamp))return@locked emptyList()
   val a=account();if(!privateAccount(a))return@locked emptyList()
   PrivateDraftForms.keys(a.accountKey,a.datasetEpoch,a.deviceId).flatMap{key->
    val raw=try{privateCache(a,key)}catch(e:CancellationException){throw e}catch(_:Exception){null}
    raw?.let{PrivateDraftForms.pendingReceipts(a.accountKey,a.datasetEpoch,a.deviceId,key,it).map{command->key to command}}.orEmpty()
   }.filter{safe(it.second)}
  }
  if(commands.isEmpty())return
  val offset=Math.floorMod(formReceiptOffset.getAndAdd(8),commands.size)
  for(i in 0 until minOf(8,commands.size)){
   val (key,command)=commands[(i+offset)%commands.size]
   if(!safe(command))continue
   try{
    val session=pageSession(stamp)
    if(!safe(command))continue
    var result=api.call("GET","/api/v1/operations/${command.operationId}",session.token)
    if(result.status==404&&result.body.optString("code")=="NOT_FOUND"&&command.method!=null&&command.path!=null){
     val stillFrozen=locked {
      if(!safe(command)||!fence.current(stamp))return@locked null
      val a=account();val raw=privateCache(a,key)?:return@locked null
      val unchanged=PrivateDraftForms.pendingReceipts(a.accountKey,a.datasetEpoch,a.deviceId,key,raw).any{
       it.operationId==command.operationId&&it.wire==command.wire&&it.method==command.method&&it.path==command.path
      }
      if(!unchanged)null else Pair(sessions.token(a),originalFormSubmission(a,command.operationId))
     }?:continue
     if(!safe(command))continue
     result=api.call(command.method,command.path,stillFrozen.first,command.wire,draftSubmission=stillFrozen.second)
    }
    if(result.status==401)throw PrivateDraftHttpException(401)
    if(result.status!=200)continue
    val accepted=locked {
     db.withTransaction {
      if(!safe(command)||!fence.current(stamp))return@withTransaction false
      val a=account();val raw=privateCache(a,key)?:return@withTransaction false
      val updated=PrivateDraftForms.acceptReceipt(a.accountKey,a.datasetEpoch,a.deviceId,key,raw,command,result.status,result.body)
       ?:return@withTransaction false
      val next=updated.value?:"{}"
      storePrivateCache(a,key,updated.value)
      recordPrivateForms(stamp,a,key,raw,next)
      true
     }
    }
    if(accepted)privateDraftSync.localReconciled()
   }catch(e:CancellationException){throw e}catch(e:PrivateDraftHttpException){if(e.status==401)throw e}catch(_:Exception){/* The original request remains durable. */}
  }
 }
 private fun formClaimDigest(form:PrivateFormChange)=cacheDigest(form.content.toString()+"|"+form.localAttachment?.optString("sha256").orEmpty())
 private suspend fun applyPrivateDraft(stamp:RequestStamp,remote:PrivateDraftRemote,guard:()->Boolean):Boolean=locked {
  fun current()=guard()&&isCurrentOperation(stamp)&&privateDraftEditorAllows(stamp,remote.kind,remote.targetId?:remote.draftId)
  if(!current()||!fence.current(stamp))return@locked false
  val a=account();if(!privateAccount(a))return@locked false
  val applied=db.withTransaction {
   if(!current()||!fence.current(stamp))return@withTransaction false
   if(remote.kind=="diary"){
    if(!applyPrivateDiary(stamp,a,remote))return@withTransaction false
   }else{
    val key=PrivateDraftForms.key(a.accountKey,a.datasetEpoch,a.deviceId,remote.kind,remote.targetId)?:return@withTransaction false
    val old=privateCache(a,key)
    val claimKey="form-sync-claim|${a.datasetEpoch}|${remote.kind}|${remote.draftId}"
    val local=old?.let{PrivateDraftForms.localVersion(a.accountKey,a.datasetEpoch,a.deviceId,key,it,remote.draftId)}
    if(remote.content==null&&local!=null){
     val claim=privateCache(a,claimKey)?.let(::JSONObject)
     val confirmed=privateDraftSync.confirmedLocalMutationLocked(stamp,a,remote.kind,remote.draftId,requireNotNull(local.content),
      listOfNotNull(local.localAttachment?.let(originals::decode)))
     val parent=remote.parentMutationId
     if(parent==null||parent!=confirmed&&!(claim!=null&&claim.optString("mutationId")==parent&&
       claim.optString("digest")==formClaimDigest(local)))return@withTransaction false
    }
    val value=PrivateDraftForms.apply(a.accountKey,a.datasetEpoch,a.deviceId,key,old,
     remote.kind,remote.draftId,remote.targetId,remote.content,remote.files.singleOrNull()?.let(originals::encode))?:return@withTransaction false
    if(!value.ignored){
     val retained=value.value?.let{filterPageDrafts(key,it)}
     storePrivateCache(a,key,retained)
     val appliedVersion=retained?.let{PrivateDraftForms.localVersion(a.accountKey,a.datasetEpoch,a.deviceId,key,it,remote.draftId)}
     if(appliedVersion!=null)storePrivateCache(a,claimKey,JSONObject().put("mutationId",remote.mutationId)
      .put("digest",formClaimDigest(appliedVersion)).toString())
    }
   }
   check(current()&&fence.current(stamp)){"STALE_PRIVATE_DRAFT_APPLY"}
   privateDraftSync.markAppliedLocked(stamp,a,remote)
   true
  }
  if(applied&&remote.kind=="diary"){
   val id=remote.targetId?:remote.draftId
   if(workingDiary(a,id)!=null&&db.drafts().get(a.accountKey,id)!=null)clearWorkingDiary()
   refresh()
  }
  applied
 }
 private suspend fun applyPrivateDiary(stamp:RequestStamp,a:AccountRow,remote:PrivateDraftRemote):Boolean {
  val id=remote.targetId?:remote.draftId
  val row=db.drafts().get(a.accountKey,id)
  if(row!=null&&(!row.photoSetManaged||row.sourceEpoch!=a.datasetEpoch||db.outbox().unresolved(a.accountKey,id)!=null||
     db.drafts().cached(a.accountKey,selectionKey(id))!=null||knownReview(a,id)))return false
  val markerKey=syncClaimKey(a,remote.draftId)
  val claim=privateCache(a,markerKey)?.let(::JSONObject)
  if(remote.state!="active"){
   if(row==null||privateDiary.lane(a,id,row.remoteRevision)!=remote.draftId)return true
   val matched=remote.parentMutationId!=null&&(
    claim!=null&&claim.optString("mutationId")==remote.parentMutationId&&claim.optLong("localRevision")==row.localRevision||
    privateDiary.snapshot(a,row,false).let{local->
     privateDraftSync.confirmedLocalMutationLocked(stamp,a,"diary",remote.draftId,requireNotNull(local.content),local.files)==remote.parentMutationId
    })
   if(!matched)return false // unsubmitted local changes remain available
   if(remote.state=="complete")db.drafts().acknowledge(a.accountKey,id,row.localRevision)
   else if(remote.state=="deleted"){
    db.drafts().deleteLocalAttachments(a.accountKey,id)
    db.drafts().deleteLocal(a.accountKey,id)
   }
   return true
  }
  val content=requireNotNull(remote.content)
  val shared=if(content.isNull("sharedRevision"))null else content.getLong("sharedRevision")
  if(shared==null&&!hasDiaryDraftContent(content.getJSONObject("fields"),content.getLong("createdAt"),
    remote.files.isNotEmpty(),content.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME)))return true
  if(row!=null&&(row.remoteRevision?:0)>(shared?:0))return true
  if(row!=null&&row.sourceDeviceId==a.deviceId&&row.lastAckRevision==row.localRevision&&claim?.optString("mutationId")==remote.mutationId)return true
  val same=row?.let{privateDiary.snapshot(a,it,false).content?.toString()==content.toString()}==true
  val revision=if(row!=null&&same){
   if(row.sourceDeviceId!=a.deviceId)check(db.drafts().updateFromPrivateSync(row.copy(sourceDeviceId=a.deviceId))==1)
   row.localRevision
  }else privateDiary.install(a,id,row,remote)
  storePrivateCache(a,markerKey,JSONObject().put("mutationId",remote.mutationId).put("localRevision",revision).toString())
  return true
 }
 private suspend fun refresh(){
  val scope=db.sessions().scope();val a=scope?.accountKey?.let{db.sessions().account(it)}
  if(a==null||!a.authorized){state.value=LabUi();return}
  val draft=selectedId?.let{editorRow(a,it)}?:db.drafts().latest(a.accountKey)
  if(draft==null){state.value=LabUi(accountKey=a.accountKey,message="尚无本机草稿",stamp=fence.capture().copy(mediaGeneration=mediaGeneration));return}
  selectedId=draft.draftId
  val ack=draft.lastAckRevision?:0
  val view=try{LabUi(a.accountKey,draft.draftId,drafts.content(a,draft).getString("text"),draft.localRevision,ack,if(ack>=draft.localRevision)"已保存到实验服务端" else "已暂存本机")}
   catch(_:Exception){LabUi(accountKey=a.accountKey,draftId=draft.draftId,localRevision=draft.localRevision,ackRevision=ack,message="本机内容无法解锁，记录已保留")}
  val op=db.outbox().forRevision(a.accountKey,draft.draftId,draft.localRevision)
  state.value=view.copy(message=if(op!=null&&op.state!="ACK")submissionMessage(op.state)else if(workingDiary(a,draft.draftId)!=null)""else view.message,stamp=fence.capture(draft.draftId,draft.localRevision).copy(mediaGeneration=mediaGeneration),draftIds=db.drafts().ids(a.accountKey))
 }
 suspend fun login(role:String,password:String):Boolean=authenticate(role,password,false)
 private suspend fun authenticate(role:String,password:String,newDevice:Boolean):Boolean {
  if(!BuildConfig.LEGACY_FIXTURE_LOGIN||role !in listOf("peng","ping"))return false
  // Scope changes and UI locking precede the first suspension for network I/O.
  val attempt=locked {val nonce=UUID.randomUUID().toString();db.withTransaction{db.sessions().scope(ScopeRow(accountKey=null,nonce=nonce))};selectedId=null;clearWorkingDiary();state.value=LabUi(message="正在登录");referenceCatalogs.clear();originals.closeReadHandles();nonce}
  val input=locked{sessions.loginInput(role,password,newDevice)}
  val reply=api.call("POST","/api/v1/login",body=input.toString())
  val accepted=locked{
   var accepted=false
   db.withTransaction{if(db.sessions().scope()?.nonce==attempt){if(reply.status==200){val old=db.sessions().account(role);val a=sessions.accept(role,reply.body,newDevice);if(old!=null&&(old.deviceId!=a.deviceId||old.datasetEpoch!=a.datasetEpoch)){db.drafts().invalidateSavedClaims(role);db.drafts().dropCacheFamily(role,CATALOG_CACHE_PREFIX)};db.sessions().put(a);db.sessions().scope(ScopeRow(accountKey=role,nonce=UUID.randomUUID().toString()));accepted=true}}}
   if(db.sessions().scope()?.nonce==attempt){state.value=LabUi(message="登录未完成，本机内容保留")}else refresh()
   accepted
  };if(accepted)resumeSubmittedOperations();return accepted
 }
 suspend fun registerDevice(role:String,password:String):Boolean=authenticate(role,password,true)
 /** A proof response may commit only while the original local account scope survives. */
 suspend fun captureDeviceAuthNonce():String {ready(false);return locked{checkNotNull(db.sessions().scope()).nonce}}
 suspend fun currentDeviceInstallation(capturedNonce:String):String?=locked {
  val scope=db.sessions().scope()?:return@locked null
  if(scope.nonce!=capturedNonce)return@locked null
  val row=scope.accountKey?.let{db.sessions().account(it)}?:return@locked null
  sessions.installation(row)
 }
 internal suspend fun currentDeviceToken(capturedNonce:String,installationId:String):String?=locked {
  val scope=db.sessions().scope()?.takeIf{it.nonce==capturedNonce}?:return@locked null
  val row=scope.accountKey?.let{db.sessions().account(it)}?:return@locked null
  if(!row.authorized||sessions.installation(row)!=installationId)return@locked null
  sessions.token(row)
 }
 internal suspend fun resumeVerifiedDeviceQueue()=ready(true)
 suspend fun acceptDeviceSession(capturedNonce:String,installationId:String,body:JSONObject):Boolean {
  val accepted=locked {
   val previousStamp=state.value.stamp
   var accepted=false
   db.withTransaction {
    val scope=db.sessions().scope()?:return@withTransaction
    if(scope.nonce!=capturedNonce||scope.accountKey=="admin")return@withTransaction
    check(InstallationIdentity.uuid(installationId)&&body.getString("installationId")==installationId){"INSTALLATION_ID_MISMATCH"}
    val previous=scope.accountKey?.let{db.sessions().account(it)}
    val old=db.sessions().account(body.getString("role"));val next=sessions.acceptDevice(body)
    if(old!=null&&(old.deviceId!=next.deviceId||old.datasetEpoch!=next.datasetEpoch)){
     db.drafts().invalidateSavedClaims(next.accountKey);db.drafts().dropCacheFamily(next.accountKey,CATALOG_CACHE_PREFIX)
    }
    if(previous!=null&&previous.accountKey!=next.accountKey)db.sessions().lock(previous.accountKey)
    db.sessions().put(next);db.sessions().scope(ScopeRow(accountKey=next.accountKey,nonce=UUID.randomUUID().toString()));accepted=true
   }
   if(accepted){
    selectedId=null;clearWorkingDiary();mediaGeneration=UUID.randomUUID().toString();originals.closeReadHandles();referenceCatalogs.clear();refresh()
    previousStamp?.let{old->val now=state.value.stamp;mediaFiles.stickerAssets.detach(old,now!=null&&(old.accountKey!=now.accountKey||old.deviceId!=now.deviceId||old.datasetEpoch!=now.datasetEpoch))}
   }
   accepted
  }
  return accepted
 }
 private suspend fun renewDeviceSession(expected:RequestStamp,installationId:String,body:JSONObject):Boolean=locked {
  val accepted=db.withTransaction {
   if(!fence.current(expected)||!isCurrentOperation(expected))return@withTransaction false
   val old=account()
   if(sessions.installation(old)!=installationId||body.getString("installationId")!=installationId||
    body.getString("role")!=old.accountKey||body.getString("deviceId")!=old.deviceId||
    body.getString("datasetEpoch")!=old.datasetEpoch||body.getString("authGeneration")!=old.authGeneration||
    body.getLong("sessionGeneration")<=old.sessionGeneration)return@withTransaction false
   db.sessions().put(sessions.acceptDevice(body))
   true
  }
  // A new bearer invalidates old network responses, but keeps the editor and route in this binding.
  if(accepted)refresh()
  accepted
 }
 /** Only a proof-authenticated installation's current account is locally locked. */
 suspend fun lockDeviceSession(capturedNonce:String,installationId:String,includeLegacy:Boolean=false):Boolean=locked {
  val scope=db.sessions().scope()?:return@locked false
  if(scope.nonce!=capturedNonce||scope.accountKey==null||scope.accountKey=="admin")return@locked false
  val row=db.sessions().account(scope.accountKey)?:return@locked false
  val marker=runCatching{protection.decrypt(row.accountKey,row.wrappedKey,"credential|${row.deviceId}",row.credentialCipher)}.getOrNull()
  if(marker!="device-proof-only|$installationId"&&!(includeLegacy&&marker?.startsWith("device-proof-only|")!=true))return@locked false
  val retired=state.value.stamp
  db.withTransaction{db.sessions().lock(row.accountKey);db.sessions().scope(ScopeRow(accountKey=null,nonce=UUID.randomUUID().toString()));db.drafts().dropCacheFamily(row.accountKey,CATALOG_CACHE_PREFIX)}
  selectedId=null;clearWorkingDiary();mediaGeneration=UUID.randomUUID().toString();originals.closeReadHandles();state.value=LabUi(message="设备授权已变化，请联系管理员；本机原稿和照片保留");referenceCatalogs.clear()
  retired?.let{mediaFiles.stickerAssets.detach(it,true)}
  true
 }
 private fun cipherIdentity(cipher:String)=java.security.MessageDigest.getInstance("SHA-256").digest(cipher.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
 private fun selectionKey(id:String)="photo-selection|$id"
 private fun sendStateKey(id:String)="draft-send|$id"
 private suspend fun localDraftDeletionLocked(a:AccountRow,id:String):LocalDraftDeletion {
  val draft=editorRow(a,id)?:return LocalDraftDeletion("ABSENT","这份本机暂存已删除")
  for(op in db.drafts().operations(a.accountKey,id).filter{it.state !in listOf("ACK","RESOLVED","SUPERSEDED")}) {
   val unsent=op.contractVersion==2&&op.deviceId==a.deviceId&&op.datasetEpoch==a.datasetEpoch&&runCatching{db.drafts().cached(a.accountKey,sendStateKey(op.operationId))?.let{protection.decrypt(a.accountKey,a.wrappedKey,sendStateKey(op.operationId),it.contentCipher)}=="UNSENT"}.getOrDefault(false)
   if(!unsent){
    val checkable=canCheckDiarySave(a,draft,op)&&editorOperation(a,draft)==op&&db.outbox().unresolvedLegacy(a.accountKey,id)==null&&db.drafts().cached(a.accountKey,selectionKey(id))==null
    val message=if(isDiarySaveCheckState(op.state))"还不能确认上次是否保存，草稿未删除。"else"这份草稿有待处理的保存记录，未删除。"
    return LocalDraftDeletion("REVIEW_REQUIRED",message+if(checkable)""else"请保留草稿，可到故事页查看是否已有这篇日记。",checkable)
   }
  }
  return LocalDraftDeletion("DELETABLE","仅删除这份本机暂存并取消尚未发送的任务；共享日记保留")
 }
 internal suspend fun localDraftDeletion(stamp:RequestStamp,id:String):LocalDraftDeletion=locked {
  check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};localDraftDeletionLocked(account(),id)
 }
 suspend fun deleteLocalDraft(stamp:RequestStamp,id:String):Boolean=withContext(kotlinx.coroutines.NonCancellable) {
  val cancelled=locked {
   check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account()
   if(workingDiary(a,id)!=null){
    clearWorkingDiary()
    if(selectedId==id)selectedId=null
    mediaGeneration=UUID.randomUUID().toString();refresh()
    return@locked emptyList<String>()
   }
   val operations=db.withTransaction {
    if(localDraftDeletionLocked(a,id).status!="DELETABLE")return@withTransaction null
    val ops=db.drafts().operations(a.accountKey,id).filter{it.state !in listOf("ACK","RESOLVED","SUPERSEDED")}.map{it.operationId}
    if(privateAccount(a))db.drafts().get(a.accountKey,id)?.let{row->
     privateDraftSync.hide(stamp,a,"diary",privateDiary.lane(a,id,row.remoteRevision))
    }
    db.drafts().cancelLocalOperations(a.accountKey,id)
    db.drafts().deleteLocalAttachments(a.accountKey,id)
    db.drafts().removeCache(a.accountKey,selectionKey(id))
    check(db.drafts().deleteLocal(a.accountKey,id)==1)
    ops
   }?:return@locked null
   if(selectedId==id)selectedId=null
   mediaGeneration=UUID.randomUUID().toString();refresh();operations
  }?:return@withContext false
  for(op in cancelled)cancelSupersededWork(op)
  true
 }
 private suspend fun cancelSupersededWork(id:String)=dependencies.scheduler.cancel(id)
 private suspend fun photoSelection(a:AccountRow,id:String):JSONObject? =
  if(workingDiary(a,id)!=null) workingPhotoSelection
  else db.drafts().cached(a.accountKey,selectionKey(id))?.let{JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"selection|$id",it.contentCipher))}
 suspend fun beginPhotoSelection(stamp:RequestStamp):String=locked {
  check(currentMedia(stamp)){"STALE_SELECTION_SCOPE"};val a=account();val id=checkNotNull(stamp.entityId);val row=checkNotNull(editorRow(a,id))
  check(row.photoSetManaged&&row.sourceDeviceId==a.deviceId&&row.sourceEpoch==a.datasetEpoch&&db.outbox().unresolvedLegacy(a.accountKey,id)==null){"DRAFT_REVIEW_REQUIRED"}
  check(entries.active(a,id).size<9){"PHOTO_LIMIT"};check(photoSelection(a,id)==null){"PHOTO_SELECTION_INCOMPLETE"}
  val ticket=UUID.randomUUID().toString()
  val marker=JSONObject().put("selectionId",ticket).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("sourceRevision",stamp.draftRevision)
  if(workingDiary(a,id)!=null) workingPhotoSelection=marker
  else db.drafts().cache(CacheRow(a.accountKey,selectionKey(id),1,protection.encrypt(a.accountKey,a.wrappedKey,"selection|$id",marker.toString())))
  ticket
 }
 suspend fun pendingPhotoSelection(stamp:RequestStamp):JSONObject?=locked {
  check(currentMedia(stamp)){"STALE_SELECTION_SCOPE"};photoSelection(account(),checkNotNull(stamp.entityId))
 }
 suspend fun discardPhotoSelection(stamp:RequestStamp,selectionId:String?=null):Boolean=locked {
  if(!currentMedia(stamp))return@locked false
  val a=account();val id=checkNotNull(stamp.entityId)
  if(selectionId!=null&&photoSelection(a,id)?.optString("selectionId")!=selectionId)return@locked false
  if(workingDiary(a,id)!=null)workingPhotoSelection=null
  else db.drafts().removeCache(stamp.accountKey,selectionKey(id))
  true
 }
 private suspend fun reviewOriginals(a:AccountRow,row:DraftRow):List<ReviewOriginal>{
  if(row.photoSetManaged)return entries.active(a,row.draftId).map{ReviewOriginal(it.attachmentId,originals.decode(entries.metadata(a,it).getJSONObject("local")))}
  return drafts.content(a,row).optJSONObject("photo")?.getJSONObject("local")?.let{listOf(ReviewOriginal("legacy-"+row.draftId,originals.decode(it)))}?:emptyList()
 }
 private suspend fun reviewBinding(a:AccountRow,row:DraftRow):String {val refs=org.json.JSONArray();for(r in reviewOriginals(a,row))refs.put(JSONObject().put("attachmentId",r.attachmentId).put("original",originals.encode(r.local)));return cipherIdentity(JSONObject().put("cipher",cipherIdentity(row.contentCipher)).put("revision",row.localRevision).put("orderRevision",row.localOrderRevision).put("managed",row.photoSetManaged).put("sourceDeviceId",row.sourceDeviceId?:JSONObject.NULL).put("sourceEpoch",row.sourceEpoch?:JSONObject.NULL).put("originals",refs).toString())}
 suspend fun reviewOldDraft(stamp:RequestStamp):DraftReview=locked {
  check(currentMedia(stamp)){"STALE_REVIEW_SCOPE"};val a=account();val row=checkNotNull(db.drafts().get(a.accountKey,checkNotNull(stamp.entityId)));val content=drafts.content(a,row)
  check(db.drafts().cached(a.accountKey,selectionKey(row.draftId))==null){"PHOTO_SELECTION_INCOMPLETE"};val refs=java.util.Collections.unmodifiableList(reviewOriginals(a,row));check(refs.size<=9)
  DraftReview(stamp,content.getString("text"),content.getString("date"),refs.firstOrNull()?.local,cipherIdentity(row.contentCipher),entries.fields(content).toString(),refs,reviewBinding(a,row))
 }
 private class ReviewPlan(val account:AccountRow,val id:String,val lineage:JSONObject,val existing:Boolean)
 suspend fun confirmOldDraft(review:DraftReview,confirmed:Boolean,onCopy:(Int,Long)->Unit={_,_->}):String?=confirmOldDraftDetailed(review,confirmed,onCopy)?.id
 suspend fun confirmOldDraftDetailed(review:DraftReview,confirmed:Boolean,onCopy:(Int,Long)->Unit={_,_->},current:()->Boolean={true}):DraftReviewReceipt? {
  if(!confirmed)return null
  val plan=locked {
   check(current()&&fence.current(review.stamp)){"STALE_REVIEW_SCOPE"};val a=account();val source=checkNotNull(db.drafts().get(a.accountKey,checkNotNull(review.stamp.entityId)));check(reviewBinding(a,source)==review.sourceSetHash&&cipherIdentity(source.contentCipher)==review.sourceCipherHash){"REVIEW_CONTENT_CHANGED"}
   check(reviewOriginals(a,source)==review.originals){"REVIEW_ORIGINAL_SET_CHANGED"};check(db.drafts().cached(a.accountKey,selectionKey(source.draftId))==null){"PHOTO_SELECTION_INCOMPLETE"}
   val lineage=JSONObject().put("sourceDraftId",source.draftId).put("sourceCipherHash",review.sourceCipherHash).put("sourceSetHash",review.sourceSetHash).put("sourceRevision",source.localRevision).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch);val id=UUID.nameUUIDFromBytes((a.accountKey+"|"+lineage.toString()).toByteArray(Charsets.UTF_8)).toString();val existing=db.drafts().get(a.accountKey,id)
   if(existing!=null)check(drafts.content(a,existing).getJSONObject("confirmedFrom").toString()==lineage.toString()){"REPROPOSAL_IDENTITY_CHANGED"}else check(currentMedia(review.stamp)){"STALE_REVIEW_SCOPE"};ReviewPlan(a,id,lineage,existing!=null)
  }
  // Repeated confirmation is a read-only receipt lookup; a stale page cannot select
  // a new current draft or rewrite an operation by replaying that receipt.
  if(plan.existing)return DraftReviewReceipt(plan.id,null,true)
  val copier=OriginalStore(context,protection){current()&&isCurrentMedia(it)};val copies=mutableListOf<LocalOriginal>();var published=false;var primary:Throwable?=null
  try{
   withContext(Dispatchers.IO){for((i,ref)in review.originals.withIndex()){check(ref.local.accountKey==plan.account.accountKey);originals.openLocalReview(plan.account,ref.local,review.stamp).use{read->copies.add(copier.copyOriginal(read.file.inputStream(),ref.local.mime,plan.account,review.stamp,ref.local.sha256,"explicit-complete-local-review",onProgress={onCopy(i,it)}))}}}
   return withContext(kotlinx.coroutines.NonCancellable){locked {
    check(fence.current(review.stamp)){"STALE_REVIEW_SCOPE"};val existing=db.drafts().get(plan.account.accountKey,plan.id);if(existing!=null){check(drafts.content(plan.account,existing).getJSONObject("confirmedFrom").toString()==plan.lineage.toString());return@locked DraftReviewReceipt(plan.id,null,true)}
    db.withTransaction{check(current()&&currentMedia(review.stamp)){"STALE_REVIEW_SCOPE"};val source=checkNotNull(db.drafts().get(plan.account.accountKey,checkNotNull(review.stamp.entityId)));check(reviewBinding(plan.account,source)==review.sourceSetHash){"REVIEW_CONTENT_CHANGED"};check(copies.size==review.originals.size&&copies.size<=9)
     val content=JSONObject(checkNotNull(review.fields)).put("confirmedFrom",plan.lineage)
     if(source.sourceDeviceId!=plan.account.deviceId||source.sourceEpoch!=plan.account.datasetEpoch||
      !content.optBoolean("locationChanged")||content.isNull("location")){
      content.remove("location")
      content.remove("locationChanged")
     }
     db.drafts().insert(DraftRow(plan.account.accountKey,plan.id,drafts.seal(plan.account,plan.id,1,content),1,null,System.currentTimeMillis(),sourceDeviceId=plan.account.deviceId,sourceEpoch=plan.account.datasetEpoch,photoSetManaged=true));for(copy in copies)entries.attach(plan.account,checkNotNull(db.drafts().get(plan.account.accountKey,plan.id)),originals.encode(copy));check(current()&&fence.current(review.stamp)){"STALE_REVIEW_SCOPE"}}
    published=true;selectedId=plan.id;mediaGeneration=UUID.randomUUID().toString();refresh();DraftReviewReceipt(plan.id,state.value.stamp,false)
   }}
  }catch(e:Throwable){primary=e;throw e}finally{if(!published)for(copy in copies)try{copier.discardUnpublished(copy)}catch(cleanup:Throwable){if(primary!=null)primary.addSuppressed(cleanup)else throw cleanup}}
 }
 suspend fun logout(expected:RequestStamp?=null){
  val token=locked{
   if(expected!=null){
    val generation=state.value.stamp?.sessionGeneration?:return@locked null
    val signOut=expected.copy(sessionGeneration=generation)
    if(!fence.current(signOut)||!isCurrentOperation(signOut))return@locked null
   }
   val a=account();val retired=state.value.stamp;db.withTransaction{db.sessions().lock(a.accountKey);db.sessions().scope(ScopeRow(accountKey=null,nonce=UUID.randomUUID().toString()));db.drafts().dropCacheFamily(a.accountKey,CATALOG_CACHE_PREFIX)};selectedId=null;clearWorkingDiary();state.value=LabUi();referenceCatalogs.clear();retired?.let{mediaFiles.stickerAssets.detach(it,true)};originals.closeReadHandles();try{sessions.token(a)}catch(_:Exception){null}
  }?:return
  try{api.call("POST","/api/v1/logout",token,"{}")}catch(_:Exception){/* local scope stays locked; credentials and unique drafts persist */}
 }
 private suspend fun createDiaryLocked(stamp:RequestStamp,fields:JSONObject,date:String?=null):String {
  val a=account();val id=UUID.randomUUID().toString();val content=entries.initialFields(fields,date)
  val row=DraftRow(a.accountKey,id,drafts.seal(a,id,1,content),1,null,System.currentTimeMillis(),
   sourceDeviceId=a.deviceId,sourceEpoch=a.datasetEpoch,photoSetManaged=true)
  val valid=hasDiaryDraftContent(content,row,false,content.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME))
  db.withTransaction {
   check(fence.current(stamp))
   if(valid){db.drafts().insert(row);recordPrivateDiary(stamp,a,id)}
  }
  clearWorkingDiary()
  if(!valid)workingDiary=row
  selectedId=id;mediaGeneration=UUID.randomUUID().toString();refresh()
  return id
 }
 suspend fun createDraft(text:String):String=createEntryDraft(JSONObject().put("text",text))
 suspend fun createEntryDraft(fields:JSONObject):String=locked{createDiaryLocked(fence.capture(),fields)}
 suspend fun createDraftStamped(text:String,stamp:RequestStamp,date:String?=null):String?=locked {
  if(!fence.current(stamp)||!isCurrentOperation(stamp))return@locked null
  createDiaryLocked(stamp,JSONObject().put("text",text),date)
 }
 suspend fun selectDraftStamped(stamp:RequestStamp,id:String):Boolean=locked {
  val accepted=db.withTransaction{fence.current(stamp)&&isCurrentOperation(stamp)&&editorRow(account(),id)!=null}
  if(accepted){if(workingDiary?.draftId!=id)clearWorkingDiary();selectedId=id;mediaGeneration=UUID.randomUUID().toString();refresh()};accepted
 }
 private suspend fun retireEmptyDiary(stamp:RequestStamp,a:AccountRow,row:DraftRow,content:JSONObject,stored:Boolean):Boolean {
  val id=row.draftId
  val noContent=row.remoteRevision==null&&row.photoSetManaged&&row.sourceDeviceId==a.deviceId&&row.sourceEpoch==a.datasetEpoch&&
   !hasDiaryDraftContent(content,row,entries.active(a,id).isNotEmpty(),content.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME))
  if(noContent&&!knownReview(a,id)&&db.drafts().cached(a.accountKey,selectionKey(id))==null&&db.outbox().unresolved(a.accountKey,id)==null){
   if(stored){
    if(privateAccount(a))privateDraftSync.record(stamp,a,PrivateDraftEdit("diary",id,id,cleared=true))
    db.drafts().deleteLocalAttachments(a.accountKey,id)
    check(db.drafts().deleteLocal(a.accountKey,id)==1)
   }
   return true
  }
  return false
 }
 private suspend fun saveDiaryEdit(stamp:RequestStamp,a:AccountRow,row:DraftRow,content:JSONObject,revision:Long):DraftRow? {
  val id=row.draftId
  val next=row.copy(contentCipher=drafts.seal(a,id,revision,content),localRevision=revision)
  val stored=workingDiary(a,id)==null
  if(retireEmptyDiary(stamp,a,row,content,stored))return next
  if(stored)check(db.drafts().persist(a.accountKey,id,next.contentCipher,revision)==1)
  else db.drafts().insert(next)
  recordPrivateDiary(stamp,a,id)
  return null
 }
 suspend fun persistDraftStamped(stamp:RequestStamp,text:String,revision:Long):Boolean=locked {
  val id=stamp.entityId?:return@locked false
  if(!fence.current(stamp)||!isCurrentOperation(stamp))return@locked false
  val a=account();val row=editorRow(a,id)?:return@locked false
  persistDiaryTextLocked(stamp,a,row,text,revision)
  refresh();true
 }
 suspend fun persistDraft(id:String,text:String,localRevision:Long)=locked {
  val a=account();val stamp=fence.capture(id,localRevision)
  val row=checkNotNull(editorRow(a,id)){"DRAFT_NOT_IN_ACCOUNT"}
  if(workingDiary?.draftId!=id)clearWorkingDiary()
  persistDiaryTextLocked(stamp,a,row,text,localRevision);selectedId=id;refresh()
 }
 private suspend fun persistDiaryTextLocked(stamp:RequestStamp,a:AccountRow,row:DraftRow,text:String,revision:Long){
  if(revision<=row.localRevision)return
  val content=entries.editedContent(a,row,JSONObject().put("text",text))
  workingDiary=db.withTransaction{check(fence.current(stamp));saveDiaryEdit(stamp,a,row,content,revision)}
 }
 suspend fun loadDraft(id:String):DraftView=locked{val a=account();val row=checkNotNull(editorRow(a,id)){"DRAFT_NOT_IN_ACCOUNT"};DraftView(id,drafts.content(a,row).getString("text"),row.localRevision,row.remoteRevision)}
 suspend fun persistEntryFields(stamp:RequestStamp,fields:JSONObject):Boolean=locked{
  if(!currentMedia(stamp))return@locked false
  workingDiary=db.withTransaction{
   val a=account();val id=checkNotNull(stamp.entityId)
   val row=checkNotNull(editorRow(a,id))
   saveDiaryEdit(stamp,a,row,entries.editedContent(a,row,fields),row.localRevision+1)
  }
  refresh();true
 }
 suspend fun reorderDraft(stamp:RequestStamp,ids:List<String>):Long=locked{
  val revision=db.withTransaction{
   check(currentMedia(stamp)){"STALE_PHOTO_ORDER"};val a=account();val id=checkNotNull(stamp.entityId)
   entries.reorder(a,checkNotNull(db.drafts().get(a.accountKey,id)),ids).also{recordPrivateDiary(stamp,a,id)}
  };refresh();revision
 }
 suspend fun removeDraftAttachment(stamp:RequestStamp,id:String):Long=locked{
  val (revision,empty)=db.withTransaction{
   check(currentMedia(stamp)){"STALE_PHOTO_REMOVAL"};val a=account();val draftId=checkNotNull(stamp.entityId)
   val revision=entries.remove(a,checkNotNull(db.drafts().get(a.accountKey,draftId)),id)
   val row=checkNotNull(db.drafts().get(a.accountKey,draftId))
   val removed=retireEmptyDiary(stamp,a,row,drafts.content(a,row),stored=true)
   if(!removed)recordPrivateDiary(stamp,a,draftId)
   revision to row.takeIf{removed}
  };workingDiary=empty;refresh();revision
 }
 suspend fun enqueueSnapshot(id:String,revision:Long,expected:RequestStamp?=null):String=locked{enqueueLocked(id,revision,expected,true)}
 suspend fun freezeSubmission(stamp:RequestStamp):String {val id=locked{enqueueLocked(checkNotNull(stamp.entityId),checkNotNull(stamp.draftRevision),stamp,false)};if(outbox(id).state=="PENDING")enqueueWorker(id);return id}
 private suspend fun enqueueLocked(id:String,revision:Long,expected:RequestStamp?,requireVerified:Boolean):String {
  val a=account();val stamp=expected?:fence.capture(id,revision,revision)
  val operation=db.withTransaction{
   check(fence.current(stamp)&&isCurrentOperation(stamp)&&stamp.entityId==id&&stamp.draftRevision==revision){"STALE_SUBMIT_SCOPE"}
   if(workingDiary(a,id)!=null)throw EntrySubmissionRejected(listOf(EntrySubmissionValidation.EMPTY_CONTENT))
   val row=checkNotNull(db.drafts().get(a.accountKey,id));check(row.localRevision==revision){"DRAFT_REVISION_CHANGED"}
   check(db.drafts().cached(a.accountKey,selectionKey(id))==null){"PHOTO_SELECTION_INCOMPLETE"};val prior=db.outbox().forRevision(a.accountKey,id,revision)?:if(!row.photoSetManaged)db.outbox().pending(a.accountKey,id)else null
   if(prior!=null){check(prior.state !in listOf("CONFLICT","CATALOG_REJECTED","REVIEW_REQUIRED","REJECTED","RESOLVED","SUPERSEDED")){"SUBMISSION_REVIEW_REQUIRED"};if(prior.state in listOf("AUTH_REQUIRED","LOCAL_REVIEW"))db.outbox().explicitRetry(a.accountKey,prior.operationId);prior.operationId} else {
    check(db.outbox().unresolved(a.accountKey,id)==null){"PREVIOUS_SUBMISSION_REQUIRES_RECONCILIATION"}
    check(db.outbox().unresolvedLegacy(a.accountKey,id)==null){"LEGACY_RECEIPT_REVIEW_REQUIRED"}
    check(row.sourceDeviceId==a.deviceId&&row.sourceEpoch==a.datasetEpoch){"DRAFT_REVIEW_REQUIRED"}
    check(row.photoSetManaged){"LEGACY_DRAFT_REVIEW_REQUIRED"};val op=UUID.randomUUID().toString()
    val snapshot=JSONObject(entries.snapshot(a,row,op,requireVerified))
    if(privateAccount(a)){
     val active=privateDiary.snapshot(a,row,false)
     snapshot.put("privateDraftId",active.draftId)
     privateDraftSync.matchingSubmissionLocked(stamp,a,"diary",active.draftId,requireNotNull(active.content),active.files)?.let{
      snapshot.put("privateDraftMutation",it.mutationId)
     }
    }
    db.outbox().insert(OutboxRow(op,a.accountKey,id,a.deviceId,a.datasetEpoch,row.remoteRevision,revision,protection.encrypt(a.accountKey,a.wrappedKey,"snapshot|$op|$revision",snapshot.toString()),contractVersion=2))
    db.drafts().cache(CacheRow(a.accountKey,sendStateKey(op),1,protection.encrypt(a.accountKey,a.wrappedKey,sendStateKey(op),"UNSENT")));op
   }
  };refresh();return operation
 }
 suspend fun outbox(id:String):OutboxView=locked{val a=account();val row=checkNotNull(db.outbox().get(a.accountKey,id));OutboxView(row.operationId,row.draftId,row.submitRevision,row.state,row.ackRemoteRevision)}
 suspend fun retryConfirmedOperation(id:String,expected:RequestStamp):SubmissionDelivery {
  locked {check(fence.current(expected)&&isCurrentOperation(expected)){"STALE_RETRY_SCOPE"};val a=account();val row=checkNotNull(db.outbox().get(a.accountKey,id));check(row.contractVersion==2&&row.deviceId==a.deviceId&&row.datasetEpoch==a.datasetEpoch&&row.state in listOf("PENDING","AUTH_REQUIRED","LOCAL_REVIEW")){"OPERATION_REVIEW_REQUIRED"};db.outbox().explicitRetry(a.accountKey,id);refresh()}
  enqueueWorker(id);return deliverSubmitted(id)
 }
 private fun isDiarySaveCheckState(state:String)=state in setOf("PENDING","AUTH_REQUIRED","LOCAL_REVIEW","CATALOG_REJECTED")
 private suspend fun editorOperation(a:AccountRow,draft:DraftRow)=db.outbox().forRevision(a.accountKey,draft.draftId,draft.localRevision)?:db.outbox().unresolved(a.accountKey,draft.draftId)
 private fun canCheckDiarySave(a:AccountRow,draft:DraftRow,op:OutboxRow)=
  draft.photoSetManaged&&draft.sourceDeviceId==a.deviceId&&draft.sourceEpoch==a.datasetEpoch&&
   op.contractVersion==2&&op.deviceId==a.deviceId&&op.datasetEpoch==a.datasetEpoch&&isDiarySaveCheckState(op.state)
 /** Inspect the original request without resending it. Only catalog refusals can be reopened on an explicit 404. */
 internal suspend fun reviewCatalogRejection(stamp:RequestStamp,id:String):String=checkDiarySave(stamp,id,catalogRejected=true)
 internal suspend fun checkDiarySave(stamp:RequestStamp,id:String,catalogRejected:Boolean=false):String=submissions.exclusive {
  val request=locked {
   check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_OPERATION_SCOPE"}
   val a=account();val row=checkNotNull(db.outbox().get(a.accountKey,id)){"OPERATION_NOT_IN_ACCOUNT"}
   if(row.draftId!=stamp.entityId||selectedId!=row.draftId)return@locked null
   val draft=checkNotNull(db.drafts().get(a.accountKey,row.draftId))
   if(draft.localRevision!=stamp.draftRevision||!canCheckDiarySave(a,draft,row)||
    (row.state=="CATALOG_REJECTED")!=catalogRejected||editorOperation(a,draft)!=row||
    db.outbox().unresolvedLegacy(a.accountKey,draft.draftId)!=null||
    db.drafts().cached(a.accountKey,selectionKey(draft.draftId))!=null)return@locked null
   FrozenSubmission(stamp.copy(submitRevision=row.submitRevision),sessions.token(a),protection.decrypt(a.accountKey,a.wrappedKey,"snapshot|$id|${row.submitRevision}",row.snapshotCipher),row)
  }?:return@exclusive "UNCONFIRMED"
  val reply=try{api.call("GET","/api/v1/operations/$id",request.token)}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:java.io.IOException){return@exclusive "UNCONFIRMED"}
  if(reply.status==200)return@exclusive if(applyAck(CapturedResponse(request.stamp,200,reply.body,id)))"ACK"else"UNCONFIRMED"
  if(reply.status==401){applyUnauthorized(CapturedResponse(request.stamp,401,reply.body,id));return@exclusive "UNCONFIRMED"}
  if(!catalogRejected||reply.status!=404||reply.body.optString("code")!="NOT_FOUND")return@exclusive "UNCONFIRMED"
  val accepted=commitIfCurrent(request.stamp){
   val a=account();check(db.outbox().get(a.accountKey,id)==request.row){"ORIGINAL_OPERATION_CHANGED"}
   val draft=checkNotNull(db.drafts().get(a.accountKey,request.row.draftId))
   check(draft.localRevision==request.stamp.draftRevision){"DRAFT_CHANGED"}
   // The old revision stays associated with the immutable refusal. A new editable
   // revision only becomes available after this receipt-only confirmation.
   val revision=draft.localRevision+1
   check(db.drafts().persist(a.accountKey,draft.draftId,drafts.seal(a,draft.draftId,revision,drafts.content(a,draft)),revision)==1)
   check(db.outbox().resolveCatalogRejection(a.accountKey,id)==1){"ORIGINAL_OPERATION_CHANGED"}
   recordPrivateDiary(request.stamp,a,draft.draftId)
  }
  if(accepted)"EDIT"else"UNCONFIRMED"
 }
 internal suspend fun confirmConflict(review:DraftReview,remoteRevision:Long,remoteOrder:Long):String {
  val op=locked {val a=account();val id=checkNotNull(review.stamp.entityId)
   db.withTransaction {
    check(fence.current(review.stamp)&&isCurrentOperation(review.stamp)){"STALE_CONFLICT_REVIEW"}
    val row=checkNotNull(db.drafts().get(a.accountKey,id))
    check(row.sourceDeviceId==a.deviceId&&row.sourceEpoch==a.datasetEpoch&&row.photoSetManaged&&reviewBinding(a,row)==review.sourceSetHash){"CONFLICT_LOCAL_CONTENT_CHANGED"}
    check(db.outbox().needsReview(a.accountKey,id)?.state=="CONFLICT"&&remoteRevision>=(row.remoteRevision?:0)&&remoteOrder>=row.remoteOrderRevision){"CONFLICT_REVIEW_REQUIRED"}
    val revision=row.localRevision+1
    check(db.drafts().persist(a.accountKey,id,drafts.seal(a,id,revision,drafts.content(a,row)),revision)==1)
    db.drafts().remoteRevision(a.accountKey,id,remoteRevision);db.drafts().remoteOrder(a.accountKey,id,remoteOrder)
    db.outbox().resolveConflict(a.accountKey,id)
    enqueueLocked(id,revision,null,false)
   }
  };enqueueWorker(op);return op
 }
 suspend fun sendSnapshot(id:String,onUploadProgress:(String,Long)->Unit={_,_->}):CapturedResponse=
  submissions.exclusive{send(id,onUploadProgress)}
 private suspend fun captureSubmission(id:String,expectedScope:RequestStamp?):FrozenSubmission =
  locked{if(expectedScope!=null)check(fence.current(expectedScope)){"STALE_OPERATION_SCOPE"};val a=account();val row=checkNotNull(db.outbox().get(a.accountKey,id)){"OPERATION_NOT_IN_ACCOUNT"};check(row.deviceId==a.deviceId&&row.datasetEpoch==a.datasetEpoch){"OPERATION_SCOPE_CHANGED"};check(row.state in listOf("PENDING","ACK","REVIEW_REQUIRED")){"OPERATION_SUPERSEDED"};val draft=checkNotNull(db.drafts().get(a.accountKey,row.draftId));val request=FrozenSubmission(fence.capture(row.draftId,draft.localRevision,row.submitRevision),sessions.token(a),protection.decrypt(a.accountKey,a.wrappedKey,"snapshot|${row.operationId}|${row.submitRevision}",row.snapshotCipher),row)
   // Durable before the first network boundary. Absence on an older operation is unknown.
   db.drafts().cache(CacheRow(a.accountKey,sendStateKey(id),1,protection.encrypt(a.accountKey,a.wrappedKey,sendStateKey(id),"STARTED")));request}
 private suspend fun verifySubmission(request:FrozenSubmission,refs:org.json.JSONArray){
  locked{db.withTransaction{check(fence.current(request.stamp)&&isCurrentOperation(request.stamp)){"STALE_OPERATION_SCOPE"};val row=checkNotNull(db.outbox().get(request.row.accountKey,request.row.operationId));check(row==request.row){"OPERATION_CHANGED"};for(i in 0 until refs.length()){val ref=refs.getJSONObject(i);val r=checkNotNull(db.attachments().get(row.accountKey,row.draftId,ref.getString("attachmentId")));check(r.sortOrder!=null&&entries.metadata(account(),r).getBoolean("verified")){"PHOTO_UPLOAD_NOT_VERIFIED"}}}}
 }
 private suspend fun markLegacyReceiptMissing(request:FrozenSubmission){
  commitIfCurrent(request.stamp){db.outbox().reviewLegacy(request.row.accountKey,request.row.operationId)}
 }
 private suspend fun commitIfCurrent(stamp:RequestStamp,transaction:suspend ()->Unit):Boolean=locked {
  var accepted=false;db.withTransaction{if(fence.current(stamp)&&isCurrentOperation(stamp)){transaction();accepted=true}}
  if(accepted)refresh();accepted
 }
 suspend fun applyAck(response:CapturedResponse):Boolean {
  if(response.status!=200)return false
  return commitIfCurrent(response.stamp){
   val a=account();val op=checkNotNull(response.operationId);val row=checkNotNull(db.outbox().get(a.accountKey,op));val result=response.body.getJSONObject("result");val revision=result.getLong("revision")
   check(response.body.getInt("status")==200&&row.draftId==response.stamp.entityId&&row.submitRevision==response.stamp.submitRevision&&result.getString("id")==row.draftId&&revision==(row.expectedRevision?:0)+1&&!result.getBoolean("deleted")){"RECEIPT_BINDING_FAILED"}
   val draft=checkNotNull(db.drafts().get(a.accountKey,row.draftId));db.outbox().ack(a.accountKey,op,revision);db.drafts().remoteRevision(a.accountKey,row.draftId,revision);if(revision>=(draft.remoteRevision?:0))db.drafts().acknowledge(a.accountKey,row.draftId,row.submitRevision)
   if(row.contractVersion==2){
    val snapshot=JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"snapshot|$op|${row.submitRevision}",row.snapshotCipher))
    val payload=JSONObject(snapshot.getString("wire")).getJSONObject("payload")
    val expectedOrder=payload.getLong("expectedOrderRevision")
    check(result.getLong("orderRevision")==expectedOrder+1){"ORDER_RECEIPT_BINDING_FAILED"}
    if(payload.has("location")){
     val content=drafts.content(a,draft)
     if(acknowledgeDiaryLocation(content,payload,result)&&revision>=(draft.remoteRevision?:0)){
      val cipher=drafts.seal(a,draft.draftId,draft.localRevision,content)
      check(db.drafts().metadata(a.accountKey,draft.draftId,cipher,draft.localRevision)==1){"DRAFT_CHANGED"}
     }
    }
    db.drafts().remoteOrder(a.accountKey,row.draftId,result.getLong("orderRevision"))
    if(privateAccount(a)&&snapshot.has("privateDraftId")){
     if(draft.localRevision==row.submitRevision&&snapshot.optString("privateDraftMutation").isBlank())
      privateDraftSync.record(response.stamp,a,PrivateDraftEdit("diary",snapshot.getString("privateDraftId"),row.draftId,operationId=op))
     if(draft.localRevision>row.submitRevision)recordPrivateDiary(response.stamp,a,row.draftId)
    }
   }
  }
 }
 suspend fun fetchEntry(id:String):CapturedResponse {
  val captured=locked{val a=account();Triple(fence.capture(id).copy(mediaGeneration=mediaGeneration),sessions.token(a),db.drafts().get(a.accountKey,id)?.photoSetManaged==true)};val reply=api.call("GET","/api/v${if(captured.third)2 else 1}/entries/$id",captured.second);return CapturedResponse(captured.first,reply.status,reply.body)
 }
 suspend fun readRecovery(stamp:RequestStamp):RecoveryView {
  val session=mediaSession(stamp);val id=checkNotNull(stamp.entityId)
  suspend fun get(path:String):cn.heartdiary.m1.lab.sync.ApiReply {val response=api.call("GET",path,session.token);if(response.status==401)applyUnauthorized(CapturedResponse(stamp,401,response.body));return response}
  val entry=get("/api/v1/entries/$id");check(entry.status in listOf(200,404)){"RECOVERY_READ_UNCONFIRMED"};val history=get("/api/v1/entries/$id/history");check(history.status==200){"RECOVERY_READ_UNCONFIRMED"};val trash=get("/api/v1/trash");check(trash.status==200){"RECOVERY_READ_UNCONFIRMED"}
  val deleted=entry.status==404;val entries=trash.body.getJSONArray("entries");val tombstone=(0 until entries.length()).map{entries.getJSONObject(it)}.singleOrNull{it.getString("id")==id}
  check(!deleted||tombstone!=null){"RECOVERY_ENTRY_NOT_FOUND"};check(isCurrentMedia(stamp)){"STALE_RECOVERY_SCOPE"}
  return RecoveryView(if(deleted)checkNotNull(tombstone).getLong("deleted_revision") else entry.body.getLong("revision"),deleted,history.body.getJSONArray("history"),if(deleted)null else entry.body.getString("text"),(if(deleted)tombstone else entry.body)?.opt("owner_role") as? String)
 }
 suspend fun prepareRemoteChange(stamp:RequestStamp,view:RecoveryView,delete:Boolean,historyId:String?=null):RecoveryCommand=locked {
  check(currentMedia(stamp)){"STALE_RECOVERY_SCOPE"};require(view.revision>0);require(!delete||(!view.deleted&&view.ownerRole==stamp.accountKey));require(historyId==null||(0 until view.history.length()).any{view.history.getJSONObject(it).getString("historyId")==historyId})
  val a=account();val id=checkNotNull(stamp.entityId);val payload=JSONObject().put("entryId",id);historyId?.let{payload.put("historyId",it)}
  val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",view.revision).put("payload",payload)
  RecoveryCommand(stamp,if(delete)"DELETE" else "POST","/api/v1/entries/$id"+(if(delete)"" else "/restore"),envelope.toString())
 }
 suspend fun executeRemoteChange(command:RecoveryCommand):Boolean {
  val session=mediaSession(command.stamp);val response=api.call(command.method,command.path,session.token,command.envelope)
  if(response.status==401){applyUnauthorized(CapturedResponse(command.stamp,401,response.body));return false};check(response.status==200){"RECOVERY_CHANGE_UNCONFIRMED"}
  return locked{db.withTransaction{if(!currentMedia(command.stamp))return@withTransaction false;val envelope=JSONObject(command.envelope);val result=response.body.getJSONObject("result");check(response.body.getInt("status")==200&&result.getString("id")==command.stamp.entityId&&result.getLong("revision")==envelope.getLong("expectedRevision")+1&&result.getBoolean("deleted")==(command.method=="DELETE")){"RECOVERY_RECEIPT_BINDING_FAILED"};db.drafts().remoteChange(command.stamp.accountKey,checkNotNull(command.stamp.entityId),result.getLong("revision"));refresh();true}}
 }
 suspend fun applyGet(response:CapturedResponse):Boolean {
  if(response.status!=200)return false
  return commitIfCurrent(response.stamp){val a=account();val id=checkNotNull(response.stamp.entityId);check(response.body.getString("id")==id);val revision=response.body.getLong("revision");check(revision>0);db.drafts().cache(CacheRow(a.accountKey,id,revision,protection.encrypt(a.accountKey,a.wrappedKey,"cache|$id|$revision",response.body.toString())))}
 }
 suspend fun applyUnauthorized(response:CapturedResponse,notice:String?=null,current:()->Boolean={true}):Boolean {
  if(response.status!=401)return false
  return locked {
   if(!current()||!fence.current(response.stamp)||!isCurrentOperation(response.stamp))return@locked false
   val pending=securityRequest?.takeIf{it.first.accountKey==response.stamp.accountKey&&it.first.scopeNonce==response.stamp.scopeNonce}?.second
   db.withTransaction{db.sessions().lock(response.stamp.accountKey);db.sessions().scope(ScopeRow(accountKey=null,nonce=UUID.randomUUID().toString()));db.drafts().dropCacheFamily(response.stamp.accountKey,CATALOG_CACHE_PREFIX)}
   selectedId=null;clearWorkingDiary()
   state.value=LabUi(message=notice?:pending?:"登录已失效，请重新登录。本机内容保留。")
   referenceCatalogs.clear();mediaFiles.stickerAssets.detach(response.stamp,true);originals.closeReadHandles();true
  }
 }
 suspend fun deliverSubmitted(id:String,onProgress:(String,Long)->Unit={_,_->}):SubmissionDelivery=submissions.exclusive {
  val scope=locked{val a=account();val row=db.outbox().get(a.accountKey,id)?:return@locked null;val stamp=fence.capture(row.draftId,submitRevision=row.submitRevision);if(row.state !in listOf("PENDING","ACK"))return@locked Triple(a.accountKey,"PAUSED",stamp);if(row.deviceId!=a.deviceId||row.datasetEpoch!=a.datasetEpoch||row.contractVersion!=2){db.outbox().pause(a.accountKey,id,"REVIEW_REQUIRED");return@locked Triple(a.accountKey,"PAUSED",stamp)};Triple(a.accountKey,"SEND",stamp)}?:return@exclusive SubmissionDelivery.PAUSED
  if(scope.second!="SEND")return@exclusive SubmissionDelivery.PAUSED
  suspend fun pause(state:String){locked{if(fence.current(scope.third)){db.outbox().pause(scope.first,id,state);refresh()}}}
  suspend fun submittedLocation():Boolean=locked {
   if(!fence.current(scope.third))return@locked false
   val a=account()
   val row=db.outbox().get(a.accountKey,id)?:return@locked false
   val snapshot=JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"snapshot|$id|${row.submitRevision}",row.snapshotCipher))
   JSONObject(snapshot.getString("wire")).getJSONObject("payload").has("location")
  }
  try{val response=send(id,onProgress,scope.third);when(response.status){
   200->if(applyAck(response))SubmissionDelivery.ACKNOWLEDGED else SubmissionDelivery.PAUSED
   401->{pause("AUTH_REQUIRED");applyUnauthorized(response);SubmissionDelivery.PAUSED}
   400->{pause(if(response.body.optString("code")=="INVALID_ENTRY"&&submittedLocation())"LOCAL_REVIEW" else "REJECTED");SubmissionDelivery.PAUSED}
   426->{pause(if(response.body.optString("code")=="ENTRY_LOCATION_UNSUPPORTED")"LOCAL_REVIEW" else "REJECTED");SubmissionDelivery.PAUSED}
   409->{pause(when(response.body.optString("code")){"CATALOG_NOT_SELECTABLE"->{referenceCatalogs.ensure(response.stamp,ReferenceCatalogReason.MEDIA_MISMATCH,"business:catalog");"CATALOG_REJECTED"};"REVISION_CONFLICT","ENTRY_DELETED"->"CONFLICT";else->"REVIEW_REQUIRED"});SubmissionDelivery.PAUSED}
   408,425,429->SubmissionDelivery.RETRY
   in 500..599->SubmissionDelivery.RETRY
   else->{pause("REJECTED");SubmissionDelivery.PAUSED}
  }}catch(e:kotlinx.coroutines.CancellationException){throw e}
  catch(e:MediaHttpException){when{e.status==401->{pause("AUTH_REQUIRED");applyUnauthorized(CapturedResponse(scope.third,401,JSONObject()));SubmissionDelivery.PAUSED};e.status==409||e.status==429||e.status>=500->SubmissionDelivery.RETRY;else->{pause("REJECTED");SubmissionDelivery.PAUSED}}}
  catch(_:java.io.IOException){SubmissionDelivery.RETRY}
  catch(_:IllegalStateException){pause("LOCAL_REVIEW");SubmissionDelivery.PAUSED}
 }
 suspend fun reconcile(id:String):Boolean {
  val legacy=locked{val a=account();db.outbox().get(a.accountKey,id)?.contractVersion==1}
  if(!legacy)return deliverSubmitted(id)==SubmissionDelivery.ACKNOWLEDGED
  // Explicit receipt-only reconciliation remains available; missing v1 receipts never replay the payload.
  return try{val response=sendSnapshot(id);when(response.status){200->applyAck(response);401->{applyUnauthorized(response);false};else->false}}catch(_:java.io.IOException){false}
 }
 private suspend fun resumeSubmittedOperations(expectedNonce:String?=null){val ids=locked{if(expectedNonce!=null&&state.value.stamp?.scopeNonce!=expectedNonce)return@locked emptyList<String>();val key=state.value.accountKey?:return@locked emptyList<String>();val a=account();db.outbox().allPending(key).filter{it.state=="PENDING"}.mapNotNull{r->if(r.contractVersion==2&&r.deviceId==a.deviceId&&r.datasetEpoch==a.datasetEpoch)r.operationId else{db.outbox().pause(key,r.operationId,"REVIEW_REQUIRED");null}}};for(id in ids)enqueueWorker(id,replace=true)}
 suspend fun enqueueWorker(id:String,replace:Boolean=false):UUID {
  val account=locked{val a=account();val row=checkNotNull(db.outbox().get(a.accountKey,id));check(row.deviceId==a.deviceId&&row.datasetEpoch==a.datasetEpoch&&row.contractVersion==2&&row.state in listOf("PENDING","ACK")){"OPERATION_SCOPE_CHANGED"};a.accountKey}
  val requestId=dependencies.scheduler.enqueue(account,id,replace)
  val runnable=locked{db.outbox().get(account,id)?.state in listOf("PENDING","ACK")}
  if(!runnable)cancelSupersededWork(id)
  return requestId
 }
 fun isCurrentMedia(s:RequestStamp):Boolean {val now=state.value.stamp?:return false;return now.accountKey==s.accountKey&&now.deviceId==s.deviceId&&now.scopeNonce==s.scopeNonce&&now.datasetEpoch==s.datasetEpoch&&now.sessionGeneration==s.sessionGeneration&&now.entityId==s.entityId&&now.mediaGeneration==s.mediaGeneration&&(s.draftRevision==null||now.draftRevision==s.draftRevision)}
 internal fun isCurrentOperation(s:RequestStamp):Boolean {val now=state.value.stamp?:return false;return now.accountKey==s.accountKey&&now.deviceId==s.deviceId&&now.scopeNonce==s.scopeNonce&&now.datasetEpoch==s.datasetEpoch&&now.sessionGeneration==s.sessionGeneration&&(s.mediaGeneration==null||now.mediaGeneration==s.mediaGeneration)}
 internal fun operationOriginalStore(stamp:RequestStamp):OriginalStore = mediaFiles.originals{it==stamp&&isCurrentOperation(it)}
 internal suspend fun pageBoundary(stamp:RequestStamp,renew:Boolean=false):RequestStamp=locked {check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};if(renew){mediaGeneration=UUID.randomUUID().toString();refresh()};fence.capture().copy(mediaGeneration=mediaGeneration)}
 internal suspend fun hasLocalAccount(role:String)=db.sessions().account(role)!=null
 internal suspend fun hasLocalDraft(role:String,id:String)=db.drafts().get(role,id)!=null
 internal suspend fun pageSession(stamp:RequestStamp):MediaSession=locked {check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account();MediaSession(a,sessions.token(a))}
 private fun pageKey(key:String){require(key.length<=240&&key.matches(Regex("[A-Za-z0-9_|-]+"))&&listOf("ui-nav|","ui-command|","ui-command-state|","entry|","entrymedia|","couple-form|","events-forms|","wishes-forms|","wishes-inline|","notes-forms|","comments-forms|","moods-forms|","moods-home|","questions-forms|","questions-catalog|","notifications-ledger|","suggestions-forms|","album-forms-v1|","album-comment-forms|","catalogs-forms-v1|","monthly-forms-v1|","monthly-operation|","monthly-local-history|").any{key.startsWith(it)}){"FIXED_PAGE_CACHE_KEY_REQUIRED"}}
 internal suspend fun readPageCache(stamp:RequestStamp,key:String):String?=locked {
  pageKey(key);check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"}
  privateCache(account(),key)?.let{filterPageDrafts(key,it)}
 }
 internal suspend fun pageCommands(stamp:RequestStamp):List<String> = locked {check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account();val prefix="ui-command|${a.datasetEpoch}|${a.deviceId}|";db.drafts().mediaCaches(a.accountKey,prefix).mapNotNull{row->val j=protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|${row.entryId}",row.contentCipher);val op=JSONObject(JSONObject(j).getString("envelope")).getString("operationId");if(db.drafts().cached(a.accountKey,"ui-command-state|$op")==null)j else null}}
 internal suspend fun writePageCache(stamp:RequestStamp,key:String,value:String,immutable:Boolean=false,current:()->Boolean={true},accept:(()->Boolean)?=null):Boolean=locked {
  pageKey(key);require(value.toByteArray().size<=1_220_000)
  db.withTransaction {
   if(!current()||!fence.current(stamp)||!isCurrentOperation(stamp))return@withTransaction false
   val a=account()
   val isForm=privateAccount(a)&&PrivateDraftForms.kind(a.accountKey,a.datasetEpoch,a.deviceId,key)!=null
   val old=if(immutable||isForm)privateCache(a,key)else null
   if(immutable&&old!=null){check(old==value){"IMMUTABLE_UI_COMMAND_CHANGED"};return@withTransaction true}
   if(accept!=null&&(!fence.current(stamp)||!isCurrentOperation(stamp)||!current()||!accept()))return@withTransaction false
   val retained=filterPageDrafts(key,value)
   if(retained!=null||old!=null||db.drafts().cached(a.accountKey,key)!=null)storePrivateCache(a,key,retained)
   if(isForm)recordPrivateForms(stamp,a,key,old,value)
   true
  }
 }
 internal suspend fun preparePrivateFormSubmission(stamp:RequestStamp,key:String,slot:String):PrivateDraftSubmission?=locked {
  if(!fence.current(stamp)||!isCurrentOperation(stamp))return@locked null
  val a=account();if(!privateAccount(a))return@locked null
  val raw=privateCache(a,key)?:return@locked null
  val change=PrivateDraftForms.submission(a.accountKey,a.datasetEpoch,a.deviceId,key,raw,slot)?:return@locked null
  val command=PrivateDraftForms.pendingReceipts(a.accountKey,a.datasetEpoch,a.deviceId,key,raw).singleOrNull{it.draftId==change.draftId}
   ?:return@locked null
  val associationKey=privateFormSubmissionKey(a,command.operationId)
  if(privateCache(a,associationKey)!=null)return@locked originalFormSubmission(a,command.operationId)
  val association=privateDraftSync.matchingSubmissionLocked(stamp,a,change.kind,change.draftId,requireNotNull(change.content),
   listOfNotNull(change.localAttachment?.let(originals::decode)))
  storePrivateCache(a,associationKey,JSONObject().put("draftId",change.draftId)
   .put("mutationId",association?.mutationId?:JSONObject.NULL).toString())
  association
 }
 private fun disposablePrefix(key:String):String {
  val prefix=if(key.startsWith("read1047|album|"))key.substringBeforeLast('|')+"|" else key.substringBefore('|')+"|"
  require(prefix.matches(Regex("read1047[|]album[|][a-f0-9]{64}[|]"))||prefix in setOf("read1047|","thumb1047|","image1047|"))
  require(key.removePrefix(prefix).matches(Regex("[a-f0-9]{64}")))
  return prefix
 }
 internal suspend fun readDisposableCache(stamp:RequestStamp,key:String):String?=locked {
  disposablePrefix(key);check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account()
  val row=db.drafts().cached(a.accountKey,key)?:return@locked null
  try{val value=protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",row.contentCipher);db.drafts().touchCache(a.accountKey,key,System.currentTimeMillis());value}
  catch(e:kotlinx.coroutines.CancellationException){throw e}
  catch(_:Exception){db.drafts().removeCache(a.accountKey,key);null}
 }
 internal suspend fun writeDisposableCache(stamp:RequestStamp,key:String,value:String,keep:Int,current:()->Boolean):List<String> =locked {
  val prefix=disposablePrefix(key);require(keep in 1..128&&value.toByteArray().size<=1_220_000)
  db.withTransaction {
   check(current()&&fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account()
   val old=db.drafts().cached(a.accountKey,key)
   db.drafts().cache(CacheRow(a.accountKey,key,System.currentTimeMillis(),protection.encrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",value)))
   val retired=db.drafts().expiredCaches(a.accountKey,if(prefix.startsWith("read1047|"))"read1047|" else prefix,keep)
   for(r in retired)db.drafts().removeCache(a.accountKey,r.entryId)
   (retired+listOfNotNull(old)).mapNotNull{runCatching{protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|${it.entryId}",it.contentCipher)}.getOrNull()}
  }
 }
 internal suspend fun removeDisposableCache(stamp:RequestStamp,key:String,current:()->Boolean):String?=locked {
  disposablePrefix(key);if(!current()||!fence.current(stamp)||!isCurrentOperation(stamp))return@locked null;val a=account()
  val row=db.drafts().cached(a.accountKey,key)?:return@locked null
  db.drafts().removeCache(a.accountKey,key)
  runCatching{protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",row.contentCipher)}.getOrNull()
 }
 internal suspend fun dropAlbumCacheFamily(stamp:RequestStamp,prefix:String,current:()->Boolean)=locked {
  require(prefix.matches(Regex("read1047[|]album[|][a-f0-9]{64}[|]")))
  if(current()&&fence.current(stamp)&&isCurrentOperation(stamp))db.drafts().dropCacheFamily(stamp.accountKey,prefix)
 }
 private fun pageDraftRow(value:JSONObject?,id:String,shape:String):JSONObject?=when(shape){
  "MAP"->value?.optJSONObject(id)
  "SINGLE"->value?.takeIf{it.optString("target")==id}
  "CATALOG"->value?.optJSONArray("forms")?.let{a->(0 until a.length()).map{a.getJSONObject(it)}.singleOrNull{it.optString("key")==id}}
  else->error("LOCAL_DRAFT_SHAPE_REQUIRED")
 }
 internal suspend fun pageDraftDeletion(stamp:RequestStamp,key:String,id:String,shape:String="MAP",current:()->Boolean):LocalDraftDeletion=locked {
  pageKey(key);check(current()&&fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account()
  val value=db.drafts().cached(a.accountKey,key)?.let{JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",it.contentCipher))}
  localFormDeletion(pageDraftRow(value,id,shape))
 }
 internal suspend fun deletePageDraft(stamp:RequestStamp,key:String,id:String,shape:String="MAP",current:()->Boolean):Boolean=locked {
  pageKey(key);db.withTransaction {
   if(!current()||!fence.current(stamp)||!isCurrentOperation(stamp))return@withTransaction false
   val a=account();val cached=db.drafts().cached(a.accountKey,key)?:return@withTransaction false
   val value=JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",cached.contentCipher))
   if(localFormDeletion(pageDraftRow(value,id,shape)).status!="DELETABLE")return@withTransaction false
   if(privateAccount(a))PrivateDraftForms.wireIdAt(a.accountKey,a.datasetEpoch,a.deviceId,key,value.toString(),id)?.let{(kind,draftId)->
    privateDraftSync.hide(stamp,a,kind,draftId)
   }
   if(shape=="SINGLE")db.drafts().removeCache(a.accountKey,key)else {
    if(shape=="MAP")value.remove(id)else {val forms=value.getJSONArray("forms");value.put("forms",org.json.JSONArray((0 until forms.length()).map{forms.getJSONObject(it)}.filter{it.optString("key")!=id}));if(value.optString("selected")==id)value.put("selected",JSONObject.NULL)}
    db.drafts().cache(CacheRow(a.accountKey,key,cached.revision,protection.encrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",value.toString())))
   }
   true
  }
 }
 internal suspend fun draftPresentation(stamp:RequestStamp,id:String):DraftPresentation=locked {
  check(fence.current(stamp)&&isCurrentOperation(stamp)&&selectedId==id){"STALE_EDITOR_SCOPE"}
  val a=account()
  val row=checkNotNull(editorRow(a,id))
  val content=drafts.content(a,row)
  val photos=if(row.photoSetManaged)entries.active(a,id).map { attachment ->
   val metadata=entries.metadata(a,attachment)
   DraftPhotoUi(attachment.attachmentId,attachment.assetId,originals.decode(metadata.getJSONObject("local")),
    metadata.optString("uploadId").takeIf(String::isNotBlank),metadata.getBoolean("verified"),metadata.optBoolean("serverLinked",false))
  }else reviewOriginals(a,row).map { DraftPhotoUi(it.attachmentId,it.local.assetId,it.local,null,false) }
  val fields=entries.fields(content)
  DraftPresentation(
   row,fields,photos,
   sourceCurrent=row.photoSetManaged&&row.sourceDeviceId==a.deviceId&&row.sourceEpoch==a.datasetEpoch&&db.outbox().unresolvedLegacy(a.accountKey,id)==null,
   pendingSelection=workingDiary(a,id)!=null&&workingPhotoSelection!=null||db.drafts().cached(a.accountKey,selectionKey(id))!=null,
   operation=editorOperation(a,row)?.let { OutboxView(it.operationId,id,it.submitRevision,it.state,it.ackRemoteRevision,canCheckDiarySave(a,row,it)) },
   hasContent=hasDiaryDraftContent(fields,row,photos.isNotEmpty(),content.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME)),
  )
 }
 /** Reconcile only the acknowledged favorite command against a fully saved local copy.
  * Never advance the body base or replace input on an unsent/uncertain draft. */
 internal fun favoriteBodyHash(fields:JSONObject,photos:org.json.JSONArray):String {
  val projection=entries.fields(fields).apply{remove("favorite")}.put("photos",org.json.JSONArray((0 until photos.length()).map{i->val p=photos.getJSONObject(i);JSONObject().put("attachmentId",p.getString("attachmentId")).put("assetId",p.getString("assetId")).put("sortOrder",i)}))
  return java.security.MessageDigest.getInstance("SHA-256").digest(projection.toString().toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
 }
 internal suspend fun acknowledgeFavorite(stamp:RequestStamp,id:String,expected:Long,expectedOrder:Long,bodyHash:String?,favorite:Boolean,revision:Long,order:Long)=locked {
  check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account()
  db.withTransaction {
   val row=db.drafts().get(a.accountKey,id)?:return@withTransaction
   val key="entry|${a.datasetEpoch}|$id";val oldMarker=db.drafts().cached(a.accountKey,key)?.let{JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",it.contentCipher))}
   if((row.remoteRevision?:0)>revision)return@withTransaction
   val content=drafts.content(a,row);val active=if(row.photoSetManaged)entries.active(a,id)else emptyList()
   val photos=org.json.JSONArray(active.map{r->val m=entries.metadata(a,r);JSONObject().put("attachmentId",m.optString("serverAttachmentId",r.attachmentId)).put("assetId",r.assetId)})
   val saved=row.remoteRevision==expected&&row.remoteOrderRevision==expectedOrder&&row.photoSetManaged&&row.sourceDeviceId==a.deviceId&&row.sourceEpoch==a.datasetEpoch&&row.lastAckRevision==row.localRevision&&db.outbox().unresolved(a.accountKey,id)==null&&db.drafts().cached(a.accountKey,selectionKey(id))==null&&oldMarker?.optBoolean("requiresReview")!=true
   if(saved&&bodyHash!=null&&favoriteBodyHash(content,photos)==bodyHash){
    content.put("favorite",favorite);check(db.drafts().metadata(a.accountKey,id,drafts.seal(a,id,row.localRevision,content),row.localRevision)==1)
    db.drafts().remoteRevision(a.accountKey,id,revision);db.drafts().remoteOrder(a.accountKey,id,order)
   }else if(row.remoteRevision!=revision||row.remoteOrderRevision!=order){
    val marker=JSONObject().put("requiresReview",true).put("remoteRevision",revision)
    db.drafts().cache(CacheRow(a.accountKey,key,1,protection.encrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",marker.toString())))
   }
  }
  refresh()
 }
 private suspend fun pendingPageEntries(a:AccountRow):Set<String> = try {
  db.drafts().mediaCaches(a.accountKey,"ui-command|${a.datasetEpoch}|${a.deviceId}|").mapNotNull{row->
   val j=JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|${row.entryId}",row.contentCipher));val envelope=JSONObject(j.getString("envelope"));val op=envelope.getString("operationId")
   if(db.drafts().cached(a.accountKey,"ui-command-state|$op")==null)envelope.getJSONObject("payload").getString("entryId")else null
  }.toSet()
 }catch(_:Exception){db.drafts().ids(a.accountKey).toSet()}
 private suspend fun knownReview(a:AccountRow,id:String):Boolean {val key="entry|${a.datasetEpoch}|$id";return db.drafts().cached(a.accountKey,key)?.let{JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"ui-cache|$key",it.contentCipher)).optBoolean("requiresReview")}?:false}
 /** The navigation badge excludes proven empty working rows after a device change. */
 private suspend fun hasStoredDiaryContent(a:AccountRow,row:DraftRow,content:JSONObject):Boolean =
  hasDiaryDraftContent(content,row,entries.active(a,row.draftId).isNotEmpty()||content.optJSONObject("photo")!=null,
   content.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME))
 internal suspend fun restorableDiaryDraft(stamp:RequestStamp,id:String):Boolean=locked {
  check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"}
  val a=account();val row=db.drafts().get(a.accountKey,id)?:return@locked false
  try{row.remoteRevision!=null||knownReview(a,id)||db.drafts().cached(a.accountKey,selectionKey(id))!=null||
   db.outbox().unresolved(a.accountKey,id)!=null||db.outbox().unresolvedLegacy(a.accountKey,id)!=null||hasStoredDiaryContent(a,row,drafts.content(a,row))}
  catch(e:CancellationException){throw e}catch(_:Exception){true}
 }
 internal suspend fun pageReviewDraftIds(stamp:RequestStamp):Set<String> = locked {
  check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account()
  db.drafts().ids(a.accountKey).filter { id ->
   val row=checkNotNull(db.drafts().get(a.accountKey,id))
   if(db.drafts().cached(a.accountKey,selectionKey(id))!=null||knownReview(a,id)||db.outbox().unresolvedLegacy(a.accountKey,id)!=null)return@filter true
   if(row.photoSetManaged&&row.sourceDeviceId==a.deviceId&&row.sourceEpoch==a.datasetEpoch)return@filter false
   if(row.remoteRevision!=null||db.outbox().unresolved(a.accountKey,id)!=null)return@filter true
   try {
    hasStoredDiaryContent(a,row,drafts.content(a,row))
   } catch(e:CancellationException){throw e}catch(_:Exception){true}
  }.toSet()
 }
 /** Only ordinary unsent edits on this account/device/epoch; never a pending command. */
 internal suspend fun pageContinueDrafts(stamp:RequestStamp):List<JSONObject> = locked {
  check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account()
  val pending=pendingPageEntries(a)
  val candidates=db.drafts().ids(a.accountKey).mapNotNull{db.drafts().get(a.accountKey,it)}
   .filter{it.photoSetManaged&&it.sourceDeviceId==a.deviceId&&it.sourceEpoch==a.datasetEpoch&&it.localRevision>(it.lastAckRevision?:0)&&
    (it.remoteRevision==null||(it.lastAckRevision?:0)>0)&&db.outbox().unresolved(a.accountKey,it.draftId)==null&&db.drafts().cached(a.accountKey,selectionKey(it.draftId))==null&&!knownReview(a,it.draftId)&&it.draftId !in pending}
   .sortedWith(compareByDescending<DraftRow>{it.createdAt}.thenByDescending{it.draftId})
  candidates.mapNotNull{row->try{
   val content=drafts.content(a,row);val f=entries.fields(content);val photos=entries.active(a,row.draftId).size
   if(row.remoteRevision==null&&!hasDiaryDraftContent(content,row,photos>0,content.optJSONObject(DIARY_DRAFT_INITIAL_DATE_TIME)))return@mapNotNull null
   JSONObject().put("id",row.draftId).put("text",f.getString("text")).put("date",f.getString("date")).put("photos",photos).put("createdAt",row.createdAt)
    .put("remoteRevision",row.remoteRevision?:JSONObject.NULL).put("hasChanges",true)
  }catch(_:Exception){null}}
 }
 private suspend fun collectDraftRows(stamp:RequestStamp,includePhotoCount:Boolean):List<JSONObject> = locked {
  check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};val a=account()
  db.drafts().ids(a.accountKey).asReversed().mapNotNull{id->val row=checkNotNull(db.drafts().get(a.accountKey,id))
   try{
    val content=drafts.content(a,row);val f=entries.fields(content)
    val explicitReview=knownReview(a,id)
    val review=!row.photoSetManaged||row.sourceDeviceId!=a.deviceId||row.sourceEpoch!=a.datasetEpoch||explicitReview
    val selection=db.drafts().cached(a.accountKey,selectionKey(id))!=null
    val unresolved=db.outbox().unresolved(a.accountKey,id)!=null||db.outbox().unresolvedLegacy(a.accountKey,id)!=null
    if(!review&&!selection&&!unresolved&&(row.lastAckRevision?:0)>0&&row.lastAckRevision==row.localRevision)return@mapNotNull null
    if(row.remoteRevision==null&&!explicitReview&&!selection&&!unresolved&&!hasStoredDiaryContent(a,row,content))return@mapNotNull null
    val result=JSONObject().put("id",id).put("text",f.getString("text")).put("date",f.getString("date")).put("revision",row.localRevision).put("needsReview",review).put("pendingSelection",selection)
    if(includePhotoCount)result.put("photos",reviewOriginals(a,row).size)
    result
   }catch(_:Exception){JSONObject().put("id",id).put("text","本机内容无法解锁，记录已保留").put("date","").put("locked",true)}
  }
 }
 internal suspend fun pageDrafts(stamp:RequestStamp):List<JSONObject> = collectDraftRows(stamp,includePhotoCount=true)
 /** Count the same retained rows without unlocking original attachment metadata. */
 internal suspend fun pageDraftCount(stamp:RequestStamp):Int = collectDraftRows(stamp,includePhotoCount=false).size
 internal suspend fun pageOperations(stamp:RequestStamp):List<OutboxView> = locked {check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};db.outbox().allPending(stamp.accountKey).map{OutboxView(it.operationId,it.draftId,it.submitRevision,it.state,it.ackRemoteRevision)}}
 internal suspend fun remoteChanged(stamp:RequestStamp,id:String,revision:Long)=locked {check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_PAGE_SCOPE"};db.withTransaction{db.drafts().remoteChange(stamp.accountKey,id,revision)};refresh()}
 internal suspend fun importRemoteDraft(stamp:RequestStamp,entry:JSONObject,copies:List<RemoteDraftPhoto>,current:()->Boolean):String=locked {
  check(current()&&fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_IMPORT_SCOPE"};val a=account();val id=entry.getString("id");require(id.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")));check(a.accountKey=="admin"||entry.optString("owner_role",entry.optString("authorRole"))==a.accountKey){"EDIT_FORBIDDEN"};check(db.drafts().get(a.accountKey,id)==null){"LOCAL_DRAFT_ALREADY_EXISTS"};val photos=entry.optJSONArray("photos")?:org.json.JSONArray();require(photos.length()==copies.size&&copies.size<=9);val revision=entry.getLong("revision");require(revision>0);val fields=entries.fields(entry)
  db.withTransaction{check(current()&&fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_IMPORT_SCOPE"};db.drafts().insert(DraftRow(a.accountKey,id,drafts.seal(a,id,1,fields),1,revision,System.currentTimeMillis(),lastAckRevision=1,sourceDeviceId=a.deviceId,sourceEpoch=a.datasetEpoch,photoSetManaged=true,remoteOrderRevision=entry.optLong("orderRevision",0)));for((i,photo)in copies.withIndex()){val p=photos.getJSONObject(i);check(photo.attachmentId==p.getString("attachmentId")&&photo.local.assetId==p.getString("assetId")&&photo.local.accountKey==a.accountKey&&photo.local.datasetEpoch==a.datasetEpoch&&photo.local.bucket=="drafts");val localId=UUID.nameUUIDFromBytes((a.accountKey+"|"+id+"|"+photo.attachmentId).toByteArray()).toString();val row=DraftAttachmentRow(localId,a.accountKey,id,photo.local.assetId,i,"",System.currentTimeMillis());val metadata=JSONObject().put("local",originals.encode(photo.local)).put("verified",true).put("serverLinked",true).put("serverAttachmentId",photo.attachmentId);db.attachments().insert(row.copy(metadataCipher=entries.metadataCipher(a,row,metadata)))};check(current()&&fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_IMPORT_SCOPE"}};id
 }
 private suspend fun currentMedia(stamp:RequestStamp,assetId:String?=null):Boolean {if(!fence.current(stamp)||selectedId!=stamp.entityId||stamp.entityId==null||stamp.mediaGeneration!=mediaGeneration)return false;val a=account();val row=editorRow(a,stamp.entityId)?:return false;if(stamp.draftRevision==null||row.localRevision!=stamp.draftRevision)return false;return assetId==null||if(row.photoSetManaged)entries.active(a,row.draftId).any{it.assetId==assetId}else drafts.content(a,row).optJSONObject("photo")?.getJSONObject("local")?.getString("assetId")==assetId}
 internal suspend fun mediaSession(stamp:RequestStamp,assetId:String?=null):MediaSession=locked{check(currentMedia(stamp,assetId)){"STALE_MEDIA_SCOPE"};val a=account();MediaSession(a,sessions.token(a))}
 internal suspend fun photo(stamp:RequestStamp):PhotoDraft?=locked{check(currentMedia(stamp)){"STALE_MEDIA_SCOPE"};val a=account();val row=checkNotNull(editorRow(a,checkNotNull(stamp.entityId)));val j=if(row.photoSetManaged)entries.active(a,row.draftId).firstOrNull()?.let{entries.metadata(a,it)}else drafts.content(a,row).optJSONObject("photo");j?.let{PhotoDraft(originals.decode(it.getJSONObject("local")),it.optString("uploadId").takeIf{v->v.isNotBlank()},it.getBoolean("verified"),it.optBoolean("serverLinked",false))}}
 internal suspend fun firstAttachment(stamp:RequestStamp):String?=locked{check(currentMedia(stamp)){"STALE_MEDIA_SCOPE"};entries.active(account(),checkNotNull(stamp.entityId)).firstOrNull()?.attachmentId}
 internal suspend fun acceptPhoto(stamp:RequestStamp,local:LocalOriginal,selectionId:String?=null):Boolean=locked {
  val accepted=db.withTransaction{if(!currentMedia(stamp))false else {
  val a=account();val id=checkNotNull(stamp.entityId);val row=checkNotNull(editorRow(a,id));check(row.localRevision==stamp.draftRevision){"PHOTO_DRAFT_CHANGED"};check(row.sourceDeviceId==a.deviceId&&row.sourceEpoch==a.datasetEpoch){"DRAFT_REVIEW_REQUIRED"};check(local.accountKey==a.accountKey&&local.datasetEpoch==a.datasetEpoch&&local.bucket=="drafts")
  val marker=photoSelection(a,id)
  if(marker!=null)check(marker.getString("selectionId")==selectionId&&marker.getString("deviceId")==a.deviceId&&marker.getString("datasetEpoch")==a.datasetEpoch){"STALE_SELECTION_SCOPE"}
  else check(selectionId==null){"STALE_SELECTION_SCOPE"}
  if(workingDiary(a,id)!=null)db.drafts().insert(row)
  entries.attach(a,row,originals.encode(local));if(marker!=null)db.drafts().removeCache(a.accountKey,selectionKey(id))
   recordPrivateDiary(stamp,a,id)
   true
  }}
  if(accepted){clearWorkingDiary();refresh()};accepted
 }
 internal suspend fun attachmentSession(stamp:RequestStamp,id:String,expected:LocalOriginal?=null):AttachmentSession=locked {
  check(fence.current(stamp)&&isCurrentOperation(stamp)){"STALE_UPLOAD_SCOPE"};val a=account();val draft=checkNotNull(db.drafts().get(a.accountKey,checkNotNull(stamp.entityId)));check(draft.sourceDeviceId==a.deviceId&&draft.sourceEpoch==a.datasetEpoch){"DRAFT_REVIEW_REQUIRED"};val r=checkNotNull(db.attachments().get(a.accountKey,draft.draftId,id));check(r.sortOrder!=null){"ATTACHMENT_NOT_ACTIVE"};val j=entries.metadata(a,r);val local=originals.decode(j.getJSONObject("local"));check(local.accountKey==a.accountKey&&local.datasetEpoch==a.datasetEpoch&&local.assetId==r.assetId&&local.bucket=="drafts");check(expected==null||expected==local){"FROZEN_ORIGINAL_IDENTITY_CHANGED"};if(j.optBoolean("serverLinked",false))check(draft.remoteRevision!=null&&j.getString("serverAttachmentId").matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")));AttachmentSession(a,sessions.token(a),PhotoDraft(local,j.optString("uploadId").takeIf{it.isNotBlank()},j.getBoolean("verified"),j.optBoolean("serverLinked",false)))
 }
 internal suspend fun updateAttachmentUpload(stamp:RequestStamp,id:String,asset:String,uploadId:String,verified:Boolean):Boolean=locked {
  db.withTransaction{if(!fence.current(stamp)||!isCurrentOperation(stamp))false else {val a=account();val r=db.attachments().get(a.accountKey,checkNotNull(stamp.entityId),id);if(r==null||r.sortOrder==null||r.assetId!=asset)false else {val j=entries.metadata(a,r);val old=j.optString("uploadId");check(old.isBlank()||old==uploadId){"UPLOAD_ID_CHANGED"};check(!j.getBoolean("verified")||verified){"VERIFIED_UPLOAD_REGRESSION"};j.put("uploadId",uploadId).put("verified",verified);check(db.attachments().metadata(a.accountKey,r.draftId,id,asset,entries.metadataCipher(a,r,j))==1);true}}}
 }
 internal suspend fun updatePhoto(stamp:RequestStamp,assetId:String,uploadId:String,verified:Boolean):Boolean=commitIfCurrent(stamp){
  val a=account();val id=checkNotNull(stamp.entityId);val row=checkNotNull(db.drafts().get(a.accountKey,id));val content=drafts.content(a,row);val photo=content.getJSONObject("photo");check(photo.getJSONObject("local").getString("assetId")==assetId){"PHOTO_REPLACED"};val old=photo.optString("uploadId");check(old.isBlank()||old==uploadId){"UPLOAD_ID_CHANGED"};photo.put("uploadId",uploadId).put("verified",verified);check(db.drafts().metadata(a.accountKey,id,drafts.seal(a,id,row.localRevision,content),row.localRevision)==1)
 }
 internal fun mediaCacheKey(local:LocalOriginal,variant:String)="media|${local.datasetEpoch}|${local.assetId}|$variant|${local.sha256}"
 private fun mediaPrefix(stamp:RequestStamp,assetId:String,variant:String)="media|${stamp.datasetEpoch}|$assetId|$variant|"
 private fun cacheLocal(a:AccountRow,row:CacheRow)=originals.decode(JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"media-cache|${row.entryId}",row.contentCipher)))
 internal suspend fun cachedMedia(stamp:RequestStamp,assetId:String,variant:String,expectedHash:String?):LocalOriginal?=locked {
  check(currentMedia(stamp,assetId)){"STALE_MEDIA_SCOPE"};val a=account();for(row in db.drafts().mediaCaches(a.accountKey,mediaPrefix(stamp,assetId,variant))){try{val local=cacheLocal(a,row);if(local.bucket=="cache"&&local.accountKey==a.accountKey&&local.datasetEpoch==stamp.datasetEpoch&&local.assetId==assetId&&(expectedHash==null||local.sha256==expectedHash)){originals.openVerified(a,local,stamp).use{};return@locked local}}catch(_:Exception){/* disposable cache is not authority; verified network retry may replace it */}};null
 }
 internal suspend fun publishMedia(stamp:RequestStamp,local:LocalOriginal,variant:String):Boolean=locked {
  val retired=mutableListOf<LocalOriginal>();val accepted=db.withTransaction{if(!currentMedia(stamp,local.assetId))false else{val a=account();check(local.accountKey==a.accountKey&&local.datasetEpoch==a.datasetEpoch&&local.bucket=="cache");val key=mediaCacheKey(local,variant);for(row in db.drafts().mediaCaches(a.accountKey,mediaPrefix(stamp,local.assetId,variant))){val old=try{cacheLocal(a,row)}catch(_:Exception){null};if(old!=null&&old.bucket=="cache"&&old.accountKey==a.accountKey&&old.assetId==local.assetId&&old.datasetEpoch==stamp.datasetEpoch&&old.localId!=local.localId)retired.add(old);if(row.entryId!=key)db.drafts().removeCache(a.accountKey,row.entryId)};db.drafts().cache(CacheRow(a.accountKey,key,1,protection.encrypt(a.accountKey,a.wrappedKey,"media-cache|$key",originals.encode(local).toString())));true}}
  if(accepted)for(old in retired.distinctBy{it.localId})originals.discardCache(old);accepted
 }
 internal suspend fun mediaPublished(stamp:RequestStamp,local:LocalOriginal,variant:String):Boolean=locked{check(currentMedia(stamp,local.assetId)){"STALE_MEDIA_SCOPE"};val a=account();val row=db.drafts().cached(a.accountKey,mediaCacheKey(local,variant))?:return@locked false;cacheLocal(a,row).localId==local.localId}
 companion object {
  @Volatile private var instance:LabEngine?=null
  suspend fun get(context:Context,restoreQueue:Boolean=true):LabEngine {val result=instance?:synchronized(this){instance?:LabEngine(context.applicationContext).also{instance=it}};result.ready(restoreQueue);return result}
 }
}
