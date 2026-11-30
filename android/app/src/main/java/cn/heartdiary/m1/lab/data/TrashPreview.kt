package cn.heartdiary.m1.lab.data

import org.json.JSONObject
import java.time.LocalDate

/** Display only. Never merged into the tombstone used for a restore confirmation. */
data class TrashPreview(val entryId:String,val deletedRevision:Long,val date:String?,val text:String?,val ownerRole:String,val photos:List<String>?)
private fun integer(j:JSONObject,key:String):Long?=when(val value=j.opt(key)){is Int->value.toLong();is Long->value;else->null}

internal fun trashPreview(tombstone:JSONObject,history:JSONObject):TrashPreview? {
 val id=tombstone.optString("id");val revision=integer(tombstone,"deleted_revision")?:return null;val owner=tombstone.optString("owner_role")
 if(id.isBlank()||revision !in 2..9007199254740991L||owner !in listOf("peng","ping","admin"))return null
 val rows=history.optJSONArray("history")?:return null
 val matching=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)}.filter{integer(it,"toRevision")==revision&&integer(it,"fromRevision")==revision-1}
 val snapshot=matching.singleOrNull()?.optJSONObject("snapshot")?:return null
 if(snapshot.opt("deleted")!=false)return null
 val entry=snapshot.optJSONObject("entry")?:return null
 if(entry.optString("id")!=id)return null
 val declaredOwner=entry.opt("owner_role") as? String
 if(declaredOwner!=null&&declaredOwner!=owner)return null
 val date=(entry.opt("date") as? String)?.takeIf{try{LocalDate.parse(it);true}catch(_:Exception){false}}
 val text=entry.opt("text") as? String
 val pictures=when {
  entry.has("photos")->{val a=entry.optJSONArray("photos");if(a==null||a.length()>9)null else {
   val values=(0 until a.length()).map{a.optJSONObject(it)}
   val ids=values.map{it?.opt("assetId") as? String}
   if(values.indices.any{i->values[i]?.let{integer(it,"sortOrder")}!=i.toLong()||ids[i]?.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}"))!=true}||ids.distinct().size!=ids.size)null else ids.filterNotNull()
  }}
  entry.has("assetId")->(entry.opt("assetId") as? String)?.takeIf{it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}"))}?.let{listOf(it)}
  else->{val links=snapshot.optJSONArray("links");if(links==null||links.length()>9)null else {
   val values=(0 until links.length()).map{links.optJSONObject(it)}.sortedBy{it?.optInt("sort_order",-1)}
   val ids=values.map{it?.opt("asset_id") as? String}
   if(values.indices.any{i->values[i]?.optString("owner_id")!=id||values[i]?.optString("owner_type")!="entry"||values[i]?.let{integer(it,"sort_order")}!=i.toLong()||ids[i]?.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}"))!=true}||ids.distinct().size!=ids.size)null else ids.filterNotNull()
  }}
 }
 return TrashPreview(id,revision,date,text,owner,pictures)
}
