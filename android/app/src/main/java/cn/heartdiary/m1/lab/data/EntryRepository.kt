package cn.heartdiary.m1.lab.data
import cn.heartdiary.m1.lab.auth.ContentProtection
import cn.heartdiary.m1.lab.media.*
import org.json.*
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID

internal fun ownsDiaryEntry(role:String,entry:JSONObject)=entry.opt("owner_role")==role

private const val DIARY_LOCATION = "location"
private const val DIARY_LOCATION_CHANGED = "locationChanged"

private fun diaryLocationForWire(location: JSONObject): JSONObject {
 val latitude=(location.opt("latitude") as? Number)?.toDouble()
 val longitude=(location.opt("longitude") as? Number)?.toDouble()
 val accuracy=(location.opt("accuracyMeters") as? Number)?.toDouble()
 val captured=(location.opt("locatedAt") as? Number)?.toLong()
 val approximate=location.opt("approximate") as? Boolean
 val address=location.opt("address")
 require(latitude!=null&&latitude in -90.0..90.0&&longitude!=null&&longitude in -180.0..180.0&&
  accuracy!=null&&accuracy.isFinite()&&accuracy>0&&captured!=null&&captured>0&&
  (location.get("locatedAt") as Number).toDouble()==captured.toDouble()&&
  location.opt("coordinateSystem")=="WGS84"&&approximate!=null&&
  (location.isNull("address")||address is String&&address.length<=280)){"INVALID_DIARY_LOCATION"}
 return JSONObject().put("latitude",if(latitude==0.0)0.0 else latitude)
  .put("longitude",if(longitude==0.0)0.0 else longitude).put("coordinateSystem","WGS84")
  .put("locatedAt",captured).put("accuracyMeters",accuracy).put("approximate",approximate)
  .put("address",(address as? String)?.trim()?.takeIf{!approximate&&it.isNotEmpty()}?:JSONObject.NULL)
}

private fun pendingDiaryLocation(fields: JSONObject): Any? =
 if(fields.optBoolean(DIARY_LOCATION_CHANGED))
  fields.optJSONObject(DIARY_LOCATION)?.let(::diaryLocationForWire)?:JSONObject.NULL
 else null

/** Reconcile the acknowledged mutation only when a newer local edit has not changed it. */
internal fun acknowledgeDiaryLocation(draft: JSONObject, payload: JSONObject, result: JSONObject): Boolean {
 if(!payload.has(DIARY_LOCATION))return false
 val submitted=payload.optJSONObject(DIARY_LOCATION)
 val received=result.optJSONObject(DIARY_LOCATION)
 val submittedValue=submitted?.let(::diaryLocationForWire)?.toString()?:JSONObject.NULL.toString()
 val receivedValue=received?.let(::diaryLocationForWire)?.toString()?:JSONObject.NULL.toString()
 check(result.has(DIARY_LOCATION)&&(received!=null||result.isNull(DIARY_LOCATION))&&submittedValue==receivedValue){"LOCATION_RECEIPT_BINDING_FAILED"}
 if(pendingDiaryLocation(draft)?.toString()!=submittedValue)return false
 draft.remove(DIARY_LOCATION_CHANGED)
 if(received==null)draft.remove(DIARY_LOCATION) else draft.put(DIARY_LOCATION,received)
 return true
}

/** Called under the engine mutex and a Room transaction; ciphertext is never a wire payload. */
class EntryRepository(private val db:LabDatabase,private val protection:ContentProtection){
 private val drafts=DraftRepository(db,protection)
 private val names=listOf("date","time","text","why","mood","moodOptionId","stickerId","favorite","memorial",
  DIARY_LOCATION,DIARY_LOCATION_CHANGED)
 /** Only creation calls this; decoding/restoring/editing keeps an unknown historical time. */
 fun initialFields(source:JSONObject, selectedDate:String?=null):JSONObject {
  val now=ZonedDateTime.now(diaryDraftZone)
  val date=selectedDate?:now.toLocalDate().toString()
  val time=now.format(diaryDraftTimeFormat)
  val fresh=JSONObject(source.toString())
  if(!fresh.has("date"))fresh.put("date",date)
  if(!fresh.has("time"))fresh.put("time",time)
  return fields(fresh).put(DIARY_DRAFT_INITIAL_DATE_TIME,JSONObject().put("date",date).put("time",time))
 }
 fun fields(source:JSONObject):JSONObject=JSONObject().put("date",source.optString("date",LocalDate.now().toString())).put("time",JSONObject.NULL).put("text",source.optString("text","")).put("why","").put("mood",JSONObject.NULL).put("moodOptionId",JSONObject.NULL).put("stickerId",JSONObject.NULL).put("favorite",false).put("memorial",false).also{out->for(k in names)if(source.has(k))out.put(k,source.get(k));validate(out)}
 private fun validate(j:JSONObject){
  require(j.get("date") is String);LocalDate.parse(j.getString("date"))
  for(k in listOf("text","why"))require(j.get(k) is String&&j.getString(k).toByteArray(Charsets.UTF_8).size<=1_000_000){"ENTRY_TEXT_LIMIT"}
  for(k in listOf("favorite","memorial"))require(j.get(k) is Boolean){"ENTRY_BOOLEAN_REQUIRED"}
  for(k in listOf("time","mood","moodOptionId","stickerId"))require(j.isNull(k)||j.get(k) is String){"ENTRY_STRING_OR_NULL_REQUIRED"}
  require(j.isNull("time")||j.getString("time").matches(Regex("([01][0-9]|2[0-3]):[0-5][0-9]")))
  require(j.isNull("mood")||j.getString("mood").length<=100)
  for(k in listOf("moodOptionId","stickerId"))require(j.isNull(k)||j.getString(k).matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")))
  if(j.has(DIARY_LOCATION_CHANGED))require(j.get(DIARY_LOCATION_CHANGED) is Boolean)
  if(!j.isNull(DIARY_LOCATION))diaryLocationForWire(j.getJSONObject(DIARY_LOCATION))
  require(!j.optBoolean(DIARY_LOCATION_CHANGED)||j.has(DIARY_LOCATION))
 }
 fun editedContent(a:AccountRow,row:DraftRow,patch:JSONObject):JSONObject{
  require(patch.keys().asSequence().all{it in names}){"ENTRY_FIELD_NOT_ALLOWED"}
  val content=drafts.content(a,row)
  val next=fields(content)
  for(k in patch.keys())next.put(k,patch.get(k))
  validate(next)
  if(row.remoteRevision==null&&next.isNull(DIARY_LOCATION)){
   next.remove(DIARY_LOCATION)
   next.remove(DIARY_LOCATION_CHANGED)
  }
  // A drawn form can still contain a previously committed mutation when its ACK arrives.
  if(next.optBoolean(DIARY_LOCATION_CHANGED)&&!content.optBoolean(DIARY_LOCATION_CHANGED)){
   val before=content.optJSONObject(DIARY_LOCATION)?.let(::diaryLocationForWire)?.toString()
   val after=next.optJSONObject(DIARY_LOCATION)?.let(::diaryLocationForWire)?.toString()
   if(before==after){
    next.remove(DIARY_LOCATION_CHANGED)
    if(content.has(DIARY_LOCATION))next.put(DIARY_LOCATION,content.get(DIARY_LOCATION)) else next.remove(DIARY_LOCATION)
   }
  }
  for(k in names)if(next.has(k))content.put(k,next.get(k)) else content.remove(k)
  return content
 }
 suspend fun edit(a:AccountRow,row:DraftRow,patch:JSONObject){
  val content=editedContent(a,row,patch);val revision=row.localRevision+1
  check(db.drafts().persist(a.accountKey,row.draftId,drafts.seal(a,row.draftId,revision,content),revision)==1)
 }
 fun metadata(a:AccountRow,r:DraftAttachmentRow)=JSONObject(protection.decrypt(a.accountKey,a.wrappedKey,"attachment|${r.attachmentId}|${r.draftId}|${r.assetId}",r.metadataCipher))
 fun metadataCipher(a:AccountRow,r:DraftAttachmentRow,j:JSONObject)=protection.encrypt(a.accountKey,a.wrappedKey,"attachment|${r.attachmentId}|${r.draftId}|${r.assetId}",j.toString())
 suspend fun active(a:AccountRow,id:String)=db.attachments().ordered(a.accountKey,id).also{rows->check(rows.size<=9&&rows.map{it.assetId}.toSet().size==rows.size&&rows.withIndex().all{it.value.sortOrder==it.index&&it.value.attachmentId!=it.value.assetId}){"INVALID_DRAFT_PHOTO_SET"}}
 private suspend fun activate(a:AccountRow,row:DraftRow):List<DraftAttachmentRow>{
  if(!row.photoSetManaged){val old=drafts.content(a,row).optJSONObject("photo");if(old!=null){val local=old.getJSONObject("local");check(local.getString("datasetEpoch")==a.datasetEpoch){"DRAFT_REVIEW_REQUIRED"};insert(a,row,local,old.optString("uploadId").takeIf{it.isNotBlank()},old.getBoolean("verified"),0)}}
  return active(a,row.draftId)
 }
 private suspend fun insert(a:AccountRow,row:DraftRow,local:JSONObject,upload:String?,verified:Boolean,position:Int){
  val id=UUID.randomUUID().toString();val r=DraftAttachmentRow(id,a.accountKey,row.draftId,local.getString("assetId"),position,"",System.currentTimeMillis());val j=JSONObject().put("local",local).put("verified",verified);if(upload!=null)j.put("uploadId",upload);db.attachments().insert(r.copy(metadataCipher=metadataCipher(a,r,j)))
 }
 private suspend fun changed(a:AccountRow,row:DraftRow){
  val content=drafts.content(a,row);content.remove("photo");val revision=row.localRevision+1
  check(db.drafts().persist(a.accountKey,row.draftId,drafts.seal(a,row.draftId,revision,content),revision)==1);check(db.drafts().managePhotos(a.accountKey,row.draftId,row.localOrderRevision+1)==1)
 }
 suspend fun attach(a:AccountRow,row:DraftRow,local:JSONObject){val rows=activate(a,row);check(rows.size<9){"PHOTO_LIMIT"};insert(a,row,local,null,false,rows.size);changed(a,row)}
 suspend fun reorder(a:AccountRow,row:DraftRow,ids:List<String>):Long {val rows=activate(a,row);require(ids.size==rows.size&&ids.toSet().size==ids.size&&ids.toSet()==rows.map{it.attachmentId}.toSet()){"PHOTO_ORDER_SET_MISMATCH"};db.attachments().unposition(a.accountKey,row.draftId);ids.forEachIndexed{i,id->check(db.attachments().position(a.accountKey,row.draftId,id,i)==1)};changed(a,row);return row.localRevision+1}
 suspend fun remove(a:AccountRow,row:DraftRow,id:String):Long {val rows=active(a,row.draftId);require(rows.any{it.attachmentId==id}){"ATTACHMENT_NOT_ACTIVE"};db.attachments().unposition(a.accountKey,row.draftId);rows.filter{it.attachmentId!=id}.forEachIndexed{i,r->check(db.attachments().position(a.accountKey,row.draftId,r.attachmentId,i)==1)};db.outbox().supersede(a.accountKey,row.draftId,a.deviceId,a.datasetEpoch);changed(a,row);return row.localRevision+1}
 suspend fun snapshot(a:AccountRow,row:DraftRow,op:String,requireVerified:Boolean):String {
  val rows=active(a,row.draftId);val photos=JSONArray();val originals=JSONArray();val wireIds=mutableSetOf<String>();for((i,r)in rows.withIndex()){val j=metadata(a,r);if(requireVerified)check(j.getBoolean("verified")){"PHOTO_UPLOAD_NOT_VERIFIED"};val wireId=j.optString("serverAttachmentId",r.attachmentId);require(wireId.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}"))&&wireId!=r.assetId&&wireIds.add(wireId)){"INVALID_WIRE_ATTACHMENT_IDENTITY"};photos.put(JSONObject().put("attachmentId",wireId).put("assetId",r.assetId).put("sortOrder",i));originals.put(JSONObject().put("attachmentId",r.attachmentId).put("local",j.getJSONObject("local")))}
  val payload=fields(drafts.content(a,row)).put("entryId",row.draftId).put("photos",photos).put("expectedOrderRevision",row.remoteOrderRevision)
  val location=pendingDiaryLocation(payload)
  payload.remove(DIARY_LOCATION_CHANGED)
  if(location==null||location===JSONObject.NULL&&row.remoteRevision==null)payload.remove(DIARY_LOCATION)
  else payload.put(DIARY_LOCATION,location)
  val wire=EntrySubmissionValidation.requireWire(JSONObject().put("apiVersion",2).put("operationId",op).put("deviceId",a.deviceId).put("datasetEpoch",a.datasetEpoch).put("expectedRevision",row.remoteRevision?:JSONObject.NULL).put("payload",payload).toString())
  return JSONObject().put("wire",wire).put("originals",originals).toString()
 }
}
