package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.sync.ApiReply

/** A frozen command may be sent only while its original page and identity remain current. */
internal suspend fun deliverConfirmedPageChange(current:()->Boolean,receipt:suspend()->ApiReply,send:suspend()->ApiReply):ApiReply {
 check(current()){"STALE_COMMAND_SCOPE"}
 val previous=receipt()
 check(current()){"STALE_COMMAND_SCOPE"}
 return if(previous.status==404&&previous.body.optString("code")=="NOT_FOUND"){
  check(current()){"STALE_COMMAND_SCOPE"};send()
 }else previous
}
