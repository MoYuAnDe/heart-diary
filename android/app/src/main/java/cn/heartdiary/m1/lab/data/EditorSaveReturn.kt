package cn.heartdiary.m1.lab.data

/** A user's save intent is scoped to one visible revision, never an account-wide ACK. */
internal data class EditorSaveReturn(val page:PageStamp,val id:String,val revision:Long){
 fun acknowledged(now:PageStamp,id:String?,revision:Long,ack:Long?,operation:String?,sourceCurrent:Boolean,busy:Boolean,pending:Boolean,pendingSelection:Boolean=false):Boolean =
  page.nonce==now.nonce&&page.scope.accountKey==now.scope.accountKey&&page.scope.deviceId==now.scope.deviceId&&
  page.scope.sessionGeneration==now.scope.sessionGeneration&&page.scope.datasetEpoch==now.scope.datasetEpoch&&
  page.scope.scopeNonce==now.scope.scopeNonce&&this.id==id&&this.revision==revision&&ack==revision&&operation=="ACK"&&sourceCurrent&&!busy&&!pending&&!pendingSelection
}
