package cn.heartdiary.m1.lab.data

import org.json.JSONObject

internal data class EntrySubmissionCheck(val textUnits:Int?,val whyUnits:Int?,val errors:List<String>)
internal class EntrySubmissionRejected(val errors:List<String>):IllegalArgumentException(errors.joinToString("；"))

/** Submission only. Draft persistence deliberately retains its larger storage limits. */
internal object EntrySubmissionValidation {
 const val MAX_TEXT=3000
 const val MAX_WHY=500
 const val MAX_WIRE_BYTES=32768
 const val EMPTY_CONTENT="请填写正文、添加照片或选择表情包；只有补充说明不能提交"

 // ECMAScript WhiteSpace + LineTerminator, as used by parseEntryV2's String.trim.
 // Kotlin trim also removes U+001C..001F and does not remove U+FEFF.
 private fun trimForSubmission(value:String)=value.trim{c->
  c in '\u0009'..'\u000D'||c=='\u0020'||c=='\u00A0'||c=='\u1680'||
   c in '\u2000'..'\u200A'||c=='\u2028'||c=='\u2029'||c=='\u202F'||
   c=='\u205F'||c=='\u3000'||c=='\uFEFF'
 }
 fun fields(text:Any?,why:Any?,photoCount:Int,stickerId:String?):EntrySubmissionCheck {
  val errors=mutableListOf<String>()
  val body=(text as? String)?.let(::trimForSubmission)
  val explanation=(why as? String)?.let(::trimForSubmission)
  if(body==null)errors.add("正文必须是文字")
  else if(body.length>MAX_TEXT)errors.add("正文超过 $MAX_TEXT 个长度单位（当前 ${body.length}，部分表情占两个），缩短后才能提交")
  if(explanation==null)errors.add("补充说明必须是文字，可留空")
  else if(explanation.length>MAX_WHY)errors.add("补充说明超过 $MAX_WHY 个长度单位（当前 ${explanation.length}），缩短后才能提交")
  if(body!=null&&body.isEmpty()&&photoCount==0&&stickerId.isNullOrEmpty())errors.add(EMPTY_CONTENT)
  return EntrySubmissionCheck(body?.length,explanation?.length,errors)
 }
 /** Inspect the exact serialized candidate, returning it unchanged for freezing. */
 fun requireWire(wire:String):String {
  val payload=JSONObject(wire).getJSONObject("payload")
  val checked=fields(payload.opt("text"),payload.opt("why"),payload.getJSONArray("photos").length(),if(payload.isNull("stickerId"))null else payload.getString("stickerId"))
  val errors=checked.errors.toMutableList()
  if(wire.toByteArray(Charsets.UTF_8).size>MAX_WIRE_BYTES)errors.add("本次提交内容超过 32768 字节，请缩短文字或补充说明后重试")
  if(errors.isNotEmpty())throw EntrySubmissionRejected(errors)
  return wire
 }
}
