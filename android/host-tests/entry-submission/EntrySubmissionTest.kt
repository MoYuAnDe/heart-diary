package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.auth.ContentProtection
import kotlinx.coroutines.*
import org.json.*
import java.io.File

fun main(args:Array<String>)=runBlocking {
 var passed=0;var failed=0
 suspend fun test(name:String,body:suspend()->Unit){try{body();println("PASS $name");passed++}catch(t:Throwable){println("FAIL $name: ${t.message}");failed++}}
 val cases=groovy.json.JsonSlurper().parse(File(args[0])) as List<*>
 fun fields(text:Any?,why:Any?)=JSONObject().put("date","2026-11-05").put("time","12:30").put("text",text?:JSONObject.NULL).put("why",why?:JSONObject.NULL)
 val a=AccountRow();val crypto=ContentProtection()
 val clientResults=JSONArray()
 fun setup(j:JSONObject,photoCount:Int=0):Pair<LabDatabase,EntryRepository> {
  val db=LabDatabase();db.draftIo.row=DraftRow(a.accountKey,"entry1",j.toString())
  repeat(photoCount){i->db.photoIo.rows.add(DraftAttachmentRow("att$i",a.accountKey,"entry1","asset$i",i,JSONObject().put("verified",true).put("local",JSONObject()).toString(),0))}
  return db to EntryRepository(db,crypto)
 }
 for(raw in cases){
  val c=raw as Map<*,*>
  test("C1-C4 shared UI validator ${c["name"]}"){
   val checked=EntrySubmissionValidation.fields(if(c["omitText"]==true)null else c["text"],if(c["omitWhy"]==true)null else c["why"],(c["photos"] as Number).toInt(),c["stickerId"] as? String)
   val accepted=checked.errors.isEmpty();check(accepted==c["accepted"])
   if(accepted){check(checked.textUnits==(c["textUnits"] as Number).toInt());check(checked.whyUnits==(c["whyUnits"] as Number).toInt())}
   clientResults.put(JSONObject().put("name",c["name"]).put("accepted",accepted).put("textUnits",checked.textUnits?:JSONObject.NULL).put("whyUnits",checked.whyUnits?:JSONObject.NULL))
  }
  if(c["omitText"]==true||c["omitWhy"]==true)continue
  test("C1-C4 snapshot ${c["name"]}"){
   val j=fields(c["text"],c["why"]).put("stickerId",c["stickerId"]?:JSONObject.NULL)
   // fields() intentionally provides draft defaults, so missing required wire
   // fields are checked directly by the shared field validator in the parity test.
   val(db,repo)=setup(j,(c["photos"] as Number).toInt())
   val result=runCatching{repo.snapshot(a,checkNotNull(db.draftIo.row),"op1",false)}
   check(result.isSuccess==(c["accepted"] as Boolean)){"expected accepted=${c["accepted"]}, snapshot success=${result.isSuccess}, error=${result.exceptionOrNull()?.message}"}
  }
 }
 test("C6 oversized persisted draft round-trips but cannot freeze"){
  val original="😀".repeat(1600);val(db,repo)=setup(fields("initial",""));val drafts=DraftRepository(db,crypto)
  repo.edit(a,checkNotNull(db.draftIo.row),fields(original,"why"))
  val row=checkNotNull(db.draftIo.row);check(drafts.content(a,row).getString("text")==original)
  check(repo.fields(drafts.content(a,row)).getString("text")==original)
  check(runCatching{repo.snapshot(a,row,"op1",false)}.isFailure){"oversized draft became a frozen snapshot"}
  check(drafts.content(a,checkNotNull(db.draftIo.row)).getString("text")==original)
 }
 test("C8 snapshot validates current persisted revision rather than an old view"){
  val oldView=fields("old visible text","");val(db,repo)=setup(oldView)
  repo.edit(a,checkNotNull(db.draftIo.row),fields("x".repeat(3001),""))
  check(oldView.getString("text")=="old visible text")
  check(runCatching{repo.snapshot(a,checkNotNull(db.draftIo.row),"op1",false)}.isFailure){"freeze accepted changed oversized payload"}
 }
 for(target in listOf(32767,32768,32769))test("C5 full serialized wire $target bytes"){
  val(baseDb,baseRepo)=setup(fields("x",""))
  val base=JSONObject(baseRepo.snapshot(a,checkNotNull(baseDb.draftIo.row),"op1",false)).getString("wire")
  val raw="x"+" ".repeat(target-base.toByteArray(Charsets.UTF_8).size)
  val(db,repo)=setup(fields(raw,""));val result=runCatching{repo.snapshot(a,checkNotNull(db.draftIo.row),"op1",false)}
  check(result.isSuccess==(target<=32768))
  if(result.isSuccess){val wire=JSONObject(result.getOrThrow()).getString("wire");check(wire.toByteArray(Charsets.UTF_8).size==target);check(JSONObject(wire).getJSONObject("payload").getString("text")==raw)}
 }
 test("C5 escaping and multibyte content count the serialized UTF8 wire"){
  val text="引号\"反斜杠\\换行\n😀";val(db,repo)=setup(fields(text,""))
  val wire=JSONObject(repo.snapshot(a,checkNotNull(db.draftIo.row),"op1",false)).getString("wire")
  check(JSONObject(wire).getJSONObject("payload").getString("text")==text)
  check(EntrySubmissionValidation.requireWire(wire)==wire)
  // The host JSON adapter escapes Unicode; also feed an equivalent raw UTF8 wire.
  val unicodeWire=wire.replace("\\u5f15","引")
  check(unicodeWire.toByteArray(Charsets.UTF_8).size>unicodeWire.length)
  check(EntrySubmissionValidation.requireWire(unicodeWire)==unicodeWire)
  val raw="x"+"\u00a0".repeat(17000);check(EntrySubmissionValidation.fields(raw,"",0,null).errors.isEmpty())
  val(bigDb,bigRepo)=setup(fields(raw,""));check(runCatching{bigRepo.snapshot(a,checkNotNull(bigDb.draftIo.row),"op1",false)}.isFailure)
 }
 test("C6 historical full edits use v2 limits without changing stored text"){
  val(db,repo)=setup(fields("x".repeat(3001),""));val row=checkNotNull(db.draftIo.row).copy(remoteRevision=4,remoteOrderRevision=3);db.draftIo.row=row
  check(runCatching{repo.snapshot(a,row,"op1",false)}.isFailure);check(repo.fields(JSONObject(row.contentCipher)).getString("text").length==3001)
 }
 test("Diary location survives draft edits and only explicit mutations enter the frozen request"){
  val saved=JSONObject().put("latitude",31.2).put("longitude",121.5).put("coordinateSystem","WGS84")
   .put("locatedAt",1795700000000L).put("accuracyMeters",12).put("approximate",false)
   .put("address","合成验收地址").put("city",JSONObject().put("code","310000").put("name","上海市"))
  val (db,repo)=setup(fields("有位置的历史日记","").put("location",saved))
  db.draftIo.row=checkNotNull(db.draftIo.row).copy(remoteRevision=4)
  val drafts=DraftRepository(db,crypto)
  fun row()=checkNotNull(db.draftIo.row)
  suspend fun payload()=JSONObject(JSONObject(repo.snapshot(a,row(),"op1",false)).getString("wire")).getJSONObject("payload")
  check(repo.fields(drafts.content(a,row())).optJSONObject("location")?.getLong("locatedAt")==1795700000000L)
  repo.edit(a,row(),JSONObject().put("text","仅修改正文"))
  check(!payload().has("location"))
  val refreshed=JSONObject(saved.toString()).put("locatedAt",1795700001000L)
  repo.edit(a,row(),JSONObject().put("location",refreshed).put("locationChanged",true))
  val mutation=payload()
  check(mutation.getJSONObject("location").getLong("locatedAt")==1795700001000L)
  check(!mutation.getJSONObject("location").has("city")&&!mutation.has("locationChanged"))
  val ack=JSONObject().put("location",refreshed)
  check(runCatching{acknowledgeDiaryLocation(drafts.content(a,row()),mutation,JSONObject())}.isFailure)
  val acknowledged=drafts.content(a,row())
  check(acknowledgeDiaryLocation(acknowledged,mutation,ack))
  check(!acknowledged.has("locationChanged")&&acknowledged.getJSONObject("location").has("city"))
  db.draftIo.row=row().copy(contentCipher=acknowledged.toString())
  repo.edit(a,row(),JSONObject().put("text","迟到的正文编辑").put("location",refreshed).put("locationChanged",true))
  check(!payload().has("location"))
  repo.edit(a,row(),JSONObject().put("location",JSONObject.NULL).put("locationChanged",true))
  check(!acknowledgeDiaryLocation(drafts.content(a,row()),mutation,ack))
  val cleared=payload()
  check(cleared.has("location")&&cleared.isNull("location"))
 }
 test("A new diary whose position was unchecked submits no location field"){
  val (db,repo)=setup(fields("正常保存","").put("location",JSONObject.NULL).put("locationChanged",true))
  val frozen=JSONObject(repo.snapshot(a,checkNotNull(db.draftIo.row),"op1",false))
  check(!JSONObject(frozen.getString("wire")).getJSONObject("payload").has("location"))
 }
 test("An approximate diary position does not send a street address"){
  val approximate=JSONObject().put("latitude",31.2).put("longitude",121.5).put("coordinateSystem","WGS84")
   .put("locatedAt",1795700000000L).put("accuracyMeters",1600).put("approximate",true)
   .put("address","合成街道")
  val (db,repo)=setup(fields("使用近似位置","").put("location",approximate).put("locationChanged",true))
  val frozen=JSONObject(repo.snapshot(a,checkNotNull(db.draftIo.row),"op1",false))
  val location=JSONObject(frozen.getString("wire")).getJSONObject("payload").getJSONObject("location")
  check(location.getBoolean("approximate")&&location.getInt("accuracyMeters")==1600&&location.isNull("address"))
 }
 test("A location on its own does not persist an empty working diary"){
  val empty=fields("","").put("location",JSONObject()).put("locationChanged",true)
  val initial=JSONObject().put("date","2026-11-05").put("time","12:30")
  check(!hasDiaryDraftContent(empty,0L,false,initial))
 }
 File(args[1],"client-fields.json").writeText(clientResults.toString(),Charsets.UTF_8)
 println("RESULT $passed passed, $failed failed; real EntryRepository/DraftRepository with synthetic storage IO; no Room/device/HTTP claim")
 check(failed==0){"$failed entry submission assertions failed"}
}
