package cn.heartdiary.m1.lab.ui

import org.json.*

private fun entry(date:String,assets:List<String>)=JSONObject().put("id","synthetic-entry").put("text","相同正文").put("date",date).put("time","08:35").put("why","保留这段补充说明").put("memorial",true).put("photos",JSONArray(assets.mapIndexed{i,id->JSONObject().put("attachmentId","attachment-$id").put("assetId",id).put("sortOrder",i)}))
fun main(){
 val current=entry("2026-11-14",listOf("red","blue"))
 val target=entry("2025-06-18",listOf("blue","red"))
 val history=JSONObject().put("historyId","synthetic-history").put("fromRevision",3).put("toRevision",4).put("snapshot",JSONObject().put("entry",target).put("deleted",false).put("links",JSONArray()))
 val preview=historyEntryPreview(target)
 check(preview.date=="2025-06-18"&&preview.time=="08:35"&&preview.why=="保留这段补充说明"&&preview.memorial)
 check(preview.photos==listOf("blue","red")){"historical photos must retain their displayed restore order"}
 val summary=historyRestoreSummary(current,history)
 check(summary.contains("版本 3")&&summary.contains("2025-06-18")&&summary.contains("08:35"))
 check(summary.contains("2026-11-14 → 2025-06-18")&&summary.contains("照片顺序不同")){"same-text versions must disclose changed date and reordered photos"}
 check(summary.contains("正文、日期、时间、心情、补充说明、纪念标记和全部照片（含顺序）")){"confirmation must name the complete replacement scope"}
 check(summary.contains("这台设备上的草稿仍会保留"))
 val removed=entry("2025-06-18",emptyList());val removal=JSONObject(history.toString()).put("snapshot",JSONObject().put("entry",removed).put("deleted",false))
 check(historyRestoreSummary(current,removal).contains("2 张 → 0 张")){"restoring an empty photo set must be explicit"}
 val legacy=JSONObject().put("id","synthetic-entry").put("text","legacy").put("date",JSONObject.NULL).put("time",JSONObject.NULL)
 val links=JSONArray().put(JSONObject().put("asset_id","second").put("sort_order",1)).put(JSONObject().put("asset_id","first").put("sort_order",0))
 val old=historyEntryPreview(legacy,links)
 check(old.photos==listOf("first","second")&&old.date.isEmpty()&&old.time.isEmpty()){ "legacy links follow restore order, nullable fields never display null" }
 check(historyEntryPreview(entry("2026-11-14",emptyList()),links).photos.isEmpty()){ "an explicit empty v2 photo set cannot borrow legacy links" }
 println("PASS complete historical fields, same-body date/order differences, empty-photo replacement, legacy links and null values")
}
