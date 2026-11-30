package cn.heartdiary.m1.lab.ui

import org.json.JSONArray
import org.json.JSONObject

internal data class HistoryEntryPreview(val date:String,val time:String,val why:String,val memorial:Boolean,val photos:List<String>)

/** The same complete, ordered snapshot is used for preview and restore confirmation. */
internal fun historyEntryPreview(entry:JSONObject,links:JSONArray?=null):HistoryEntryPreview {
 fun text(key:String)=entry.opt(key) as? String?:""
 val photos=entry.optJSONArray("photos")
 val assets=when {
  photos!=null->(0 until photos.length()).map{photos.getJSONObject(it)}.sortedBy{it.optInt("sortOrder")}.map{it.getString("assetId")}
  text("assetId").isNotBlank()->listOf(text("assetId"))
  links!=null->(0 until links.length()).map{links.getJSONObject(it)}.sortedBy{it.optInt("sort_order")}.map{it.getString("asset_id")}
  else->emptyList()
 }
 return HistoryEntryPreview(text("date"),text("time"),text("why"),entry.optBoolean("memorial"),assets)
}

internal fun historyRestoreSummary(current:JSONObject,history:JSONObject):String {
 val snapshot=history.getJSONObject("snapshot");val entry=snapshot.getJSONObject("entry")
 val before=historyEntryPreview(current);val after=historyEntryPreview(entry,snapshot.optJSONArray("links"))
 fun shown(value:String)=value.ifBlank{"未填"}
 val changes=buildList {
  if(before.date!=after.date)add("日期：${shown(before.date)} → ${shown(after.date)}")
  if(before.time!=after.time)add("时间：${shown(before.time)} → ${shown(after.time)}")
  if(current.opt("text")!=entry.opt("text"))add("正文不同")
  if(before.why!=after.why)add("想记住的理由不同")
  if(before.memorial!=after.memorial)add("纪念标记：${if(before.memorial)"值得记住的一天"else"未标记"} → ${if(after.memorial)"值得记住的一天"else"未标记"}")
  if(listOf("mood","moodOptionId").any{current.opt(it)!=entry.opt(it)})add("心情不同")
  if(current.opt("stickerId")!=entry.opt("stickerId"))add("表情包不同")
  if(before.photos!=after.photos)add(if(before.photos.size==after.photos.size&&before.photos.toSet()==after.photos.toSet())"照片顺序不同（${after.photos.size} 张）"else"照片：${before.photos.size} 张 → ${after.photos.size} 张")
 }
 return buildString {
  append("恢复到第 ${history.getLong("fromRevision")} 版后，将替换当前日记的文字、心情、表情包和照片。")
  if(changes.isNotEmpty()){
   append("\n\n变化内容：\n")
   append(changes.joinToString("\n"))
  }
 }
}
