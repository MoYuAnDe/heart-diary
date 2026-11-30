package cn.heartdiary.m1.lab.auth
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.*
class ScopeFence(private val db:LabDatabase){
 suspend fun current(stamp:RequestStamp):Boolean {
  val scope=db.sessions().scope()?:return false;val account=scope.accountKey?.let{db.sessions().account(it)}?:return false
  return account.authorized&&scope.accountKey==stamp.accountKey&&scope.nonce==stamp.scopeNonce&&account.deviceId==stamp.deviceId&&account.sessionGeneration==stamp.sessionGeneration&&account.datasetEpoch==stamp.datasetEpoch
 }
 suspend fun capture(entity:String?=null,draftRevision:Long?=null,submitRevision:Long?=null):RequestStamp {
  val scope=checkNotNull(db.sessions().scope());val account=checkNotNull(scope.accountKey?.let{db.sessions().account(it)});check(account.authorized){"AUTH_REQUIRED"}
  return RequestStamp(account.accountKey,account.deviceId,account.sessionGeneration,scope.nonce,account.datasetEpoch,entityId=entity,draftRevision=draftRevision,submitRevision=submitRevision)
 }
}
