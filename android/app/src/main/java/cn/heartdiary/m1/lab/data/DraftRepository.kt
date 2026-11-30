package cn.heartdiary.m1.lab.data
import cn.heartdiary.m1.lab.auth.ContentProtection
import org.json.JSONObject
import java.time.LocalDate
class DraftRepository(private val db:LabDatabase,private val protection:ContentProtection){
 fun content(account:AccountRow,row:DraftRow):JSONObject=JSONObject(protection.decrypt(account.accountKey,account.wrappedKey,"draft|${row.draftId}|${row.localRevision}",row.contentCipher))
 fun cipher(account:AccountRow,id:String,revision:Long,text:String,date:String=LocalDate.now().toString(),photo:JSONObject?=null):String {
  require(text.toByteArray(Charsets.UTF_8).size<=1_000_000){"DRAFT_LIMIT"}
  return seal(account,id,revision,JSONObject().put("text",text).put("date",date).also{if(photo!=null)it.put("photo",photo)})
 }
 fun seal(account:AccountRow,id:String,revision:Long,content:JSONObject)=protection.encrypt(account.accountKey,account.wrappedKey,"draft|$id|$revision",content.toString())
 suspend fun persist(account:AccountRow,id:String,text:String,revision:Long){
  val row=checkNotNull(db.drafts().get(account.accountKey,id)){"DRAFT_NOT_IN_ACCOUNT"};val existing=content(account,row)
  if(revision<=row.localRevision)return
  require(text.toByteArray(Charsets.UTF_8).size<=1_000_000){"DRAFT_LIMIT"}
  db.drafts().persist(account.accountKey,id,seal(account,id,revision,existing.put("text",text)),revision)
 }
}
