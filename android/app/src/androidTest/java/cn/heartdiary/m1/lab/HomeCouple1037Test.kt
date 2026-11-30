package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.ui.*
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Pure display rules; no login, remote mutation or real account data. */
class HomeCouple1037Test {
 @Test fun sameMinuteSaveIsVisibleWithoutReorderingOrInventingHomeRecords(){
  val earlier=JSONObject().put("id","a-earlier").put("date","2026-11-05").put("time","11:39")
  val saved=JSONObject().put("id","z-just-saved").put("date","2026-11-05").put("time","11:39")
  val home=JSONObject().put("entries",org.json.JSONArray().put(earlier).put(saved))
  val selected=homeRecentSelection(home,LocalDate.parse("2026-11-05"))
  assertEquals(listOf(earlier,saved),selected.rows)
  assertFalse(selected.needsHistory)
 }
 private val date="2026-11-05"
 private fun row(role:String,key:String,emoji:String)=JSONObject().put("date",date).put("role",role).put("moodKey",key).put("emoji",emoji)
 private fun option(key:String,emoji:String,label:String)=JSONObject().put("moodKey",key).put("emoji",emoji).put("label",label)
 private fun view(vararg rows:JSONObject)=MoodView("READY",date,date,rows.toList(),options=listOf(option("sweet","🥰","甜甜的"),option("calm","🙂","平静")))
 private fun saved(v:MoodView,role:String,actor:String="peng")=homeCoupleMood(v,role,actor,date)

 @Test fun confirmedEmptySlotsGiveDifferentSelfAndPeerActions(){
  assertEquals("记录我的心情",saved(view(),"peng").label)
  assertEquals("TA今天还没选心情",saved(view(),"ping").label)
  assertEquals("记录我的心情",saved(view(),"ping","ping").label)
  assertEquals("TA今天还没选心情",saved(view(),"peng","ping").label)
 }

 @Test fun eachSavedRoleUsesItsOwnRowEmojiAndCatalogLabel(){
  val onlyPeng=view(row("peng","sweet","💗"))
  assertEquals("💗",saved(onlyPeng,"peng").emoji)
  assertEquals("甜甜的",saved(onlyPeng,"peng").label)
  assertEquals("TA今天还没选心情",saved(onlyPeng,"ping").label)
  val both=view(row("peng","sweet","💗"),row("ping","calm","😌"))
  assertEquals("😌",saved(both,"ping").emoji)
  assertEquals("平静",saved(both,"ping").label)
  assertTrue(saved(both,"ping").confirmed)
 }

 @Test fun failedLoadingStaleAndPreviousDatesNeverClaimConfirmedAbsence(){
  for(phase in listOf("FAILED","LOADING","STALE"))for(role in listOf("peng","ping")){
   val shown=saved(view().copy(phase=phase),role)
   assertFalse(shown.confirmed)
   assertFalse(shown.label.contains("还没选"))
   assertFalse(shown.label.contains("记录我的心情"))
  }
  val old=view(row("peng","sweet","💗").put("date","2026-11-04")).copy(date="2026-11-04",today="2026-11-04",phase="STALE")
  assertEquals("",saved(old,"peng").emoji)
  assertEquals("暂时无法确认是否已记录",saved(old,"peng").label)
  assertFalse(saved(old,"peng").confirmed)
  assertTrue(saved(old,"peng").detail.isBlank())
  assertFalse(saved(view().copy(date="2026-11-04",today="2026-11-04"),"ping").confirmed)
 }

 @Test fun anUnsentLocalChoiceDoesNotReplaceSavedMoodAndStaysWithItsOwner(){
  val v=view(row("peng","calm","😌"))
  val local=MoodForm(date,"peng","sweet",message="已暂存本机，尚未同步")
  val draft=JSONObject().put("date",date).put("role","peng").put("moodKey","sweet").put("phase","EDIT").put("frozen",JSONObject.NULL)
  assertEquals("平静",saved(v,"peng").label)
  assertTrue(homeCoupleLocalMood(v,local,listOf(draft),"peng",date)!!.contains("尚未保存"))
  assertTrue(homeCoupleLocalMood(v,local,listOf(draft),"peng",date)!!.contains("甜甜的"))
  assertNull(homeCoupleLocalMood(v,local,listOf(draft),"ping",date))
  assertNull(homeCoupleLocalMood(v,local,listOf(draft),"peng","2026-11-06"))
 }

 @Test fun loadedSavedFormIsNotMistakenForALocalDraftAndFrozenResultStaysUncertain(){
  val v=view(row("peng","sweet","💗"))
  val opened=MoodForm(date,"peng","sweet",remote=v.rows.single())
  assertNull(homeCoupleLocalMood(v,opened,emptyList(),"peng",date))
  assertNull(homeCoupleLocalMood(v,opened.copy(phase="SAVED"),emptyList(),"peng",date))
  assertTrue(homeCoupleLocalMood(v,opened.copy(pending=true),emptyList(),"peng",date)!!.contains("尚未保存"))
  assertTrue(homeCoupleLocalMood(v,opened.copy(phase="PENDING",frozen="original"),emptyList(),"peng",date)!!.contains("无法确认保存结果"))
 }
}
