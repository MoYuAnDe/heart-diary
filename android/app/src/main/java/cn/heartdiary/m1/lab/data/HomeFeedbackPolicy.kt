package cn.heartdiary.m1.lab.data

import org.json.JSONObject

/** A server list is already permission-filtered and ordered; local form caches are never inputs. */
object HomeNotePreviewPolicy {
 fun savedToday(today:String,rows:List<JSONObject>):List<JSONObject> = rows.filter {
  StoryReadingPolicy.date(today)!=null&&it.optString("date")==today&&it.optString("role") in listOf("peng","ping")&&it.isNull("deletedAt")
 }
}

data class UnreadNotificationState(val owner:String="",val count:Int?=null,val phase:String="IDLE") {
 fun visibleCount(currentOwner:String)=count.takeIf{owner==currentOwner}
 fun loading(currentOwner:String)=UnreadNotificationState(currentOwner,count.takeIf{owner==currentOwner},"LOADING")
}

internal fun removedMonthlyNotification(j:JSONObject):Boolean = listOf("entityType","type","kind").any {
 val name=j.optString(it).lowercase();name=="monthly"||name=="monthly_memory"||name=="monthly_memories"||name.startsWith("monthly_memory_")||name.startsWith("monthly_memories_")
}
