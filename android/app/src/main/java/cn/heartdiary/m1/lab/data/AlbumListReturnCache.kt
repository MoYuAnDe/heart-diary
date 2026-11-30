package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp
import org.json.JSONArray
import org.json.JSONObject

/** A single in-memory reading snapshot, bound to the same authenticated dataset and range. */
internal class AlbumListReturnCache {
 private data class Snapshot(val scope:RequestStamp,val filter:String,val rows:List<JSONObject>,val panel:JSONObject)
 private var snapshot:Snapshot?=null
 private fun identity(scope:RequestStamp)=scope.copy(requestId="",entityId=null,draftRevision=null,submitRevision=null,mediaGeneration=null)
 private fun copyRows(rows:List<JSONObject>)=rows.map{JSONObject(it.toString())}

 fun remember(scope:RequestStamp,page:DiaryPage){
  check(page.screen==Screen.ALBUM&&page.phase=="READY"&&!page.busy)
  snapshot=Snapshot(identity(scope),page.filter,copyRows(page.rows),JSONObject(checkNotNull(page.panel).toString()))
 }
 fun restore(scope:RequestStamp,page:DiaryPage):DiaryPage? {
  val saved=snapshot?:return null
  if(page.screen!=Screen.ALBUM||page.phase!="LOADING"||saved.scope!=identity(scope)||saved.filter!=page.filter)return null
  return page.copy(rows=copyRows(saved.rows),panel=JSONObject(saved.panel.toString()),phase="READY",busy=false,notice="")
 }
 fun invalidate(scope:RequestStamp){if(snapshot?.scope==identity(scope))snapshot=null}
 fun commentPresence(scope:RequestStamp,id:String,present:Boolean){
  val saved=snapshot?.takeIf{it.scope==identity(scope)}?:return
  val row=saved.rows.find{it.optString("id")==id}?:return
  merge(scope,id,JSONObject(row.toString()).put("hasComments",present))
 }

 /** A changed date belongs to a new ordering; callers must restart, rather than hide overlap. */
 fun appendRows(existing:List<JSONObject>,incoming:List<JSONObject>):List<JSONObject>? {
  val merged=linkedMapOf<String,JSONObject>()
  for(row in existing)merged.putIfAbsent(row.getString("id"),row)
  for(row in incoming){
   val id=row.getString("id");val previous=merged[id]
   if(previous==null)merged[id]=row
   else if(row.getLong("revision")>=previous.getLong("revision")){
    if(rangeChanged(previous,row))return null
    merged[id]=row
   }
  }
  return merged.values.toList()
 }

 /** Server detail projections replace one known row; their permission and media fields stay intact. */
 fun merge(scope:RequestStamp,id:String,photo:JSONObject?){
  val saved=snapshot?.takeIf{it.scope==identity(scope)}?:return
  val previous=saved.rows.find{it.getString("id")==id}?:return
  if(photo!=null){
   check(photo.getString("id")==id);if(photo.getLong("revision")<previous.getLong("revision"))return
   if(rangeChanged(previous,photo)){invalidate(scope);return}
  }
  val replacement=photo?.let{row->JSONObject(row.toString()).apply{
   if(!has("hasComments")&&previous.has("hasComments"))put("hasComments",previous.getBoolean("hasComments"))
  }}
  val updated=saved.rows.mapNotNull{if(it.getString("id")!=id)it else replacement}
  val panel=JSONObject(saved.panel.toString())
  if(photo==null)day(previous)?.let{oldDay->panel.optJSONObject("dayCounts")?.let{counts->if(counts.has(oldDay))counts.put(oldDay,(counts.optInt(oldDay)-1).coerceAtLeast(0))}}
  panel.put("photos",JSONArray(updated));snapshot=saved.copy(rows=updated,panel=panel)
 }
 /** Only an accepted frozen payload can change cached list metadata. */
 fun acknowledge(scope:RequestStamp,form:AlbumForm,revision:Long){
  val saved=snapshot?.takeIf{it.scope==identity(scope)}?:return
  when(form.method){
   "PUT"->invalidate(scope)
   "DELETE"->merge(scope,form.id,null)
   "PATCH"->{
    val previous=saved.rows.find{it.getString("id")==form.id}?:return
    val payload=JSONObject(checkNotNull(form.frozen)).getJSONObject("payload")
    val updated=JSONObject(previous.toString()).put("photoDate",payload.get("photoDate")).put("datePrecision",payload.getString("datePrecision")).put("caption",payload.getString("caption")).put("revision",revision)
    merge(scope,form.id,updated)
   }
  }
 }
 private fun day(photo:JSONObject)=albumString(photo,"photoDate")?.takeIf{photo.optString("datePrecision")=="day"}
 private fun rangeChanged(before:JSONObject,after:JSONObject)=albumString(before,"photoDate")!=albumString(after,"photoDate")||before.optString("datePrecision")!=after.optString("datePrecision")
}
