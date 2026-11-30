package cn.heartdiary.m1.lab
import cn.heartdiary.m1.lab.data.*
import org.junit.Test
import org.junit.Assert.*
class EditorSaveReturn1037Test {
 @Test fun onlyExactConfirmedVisibleRevisionCanEndWriting(){
  val p=PageStamp(RequestStamp("peng","device",1,"scope","epoch"));val target=EditorSaveReturn(p,"diary",3)
  fun matches(now:PageStamp=p,id:String="diary",revision:Long=3,ack:Long?=3,op:String="ACK",current:Boolean=true,busy:Boolean=false,pending:Boolean=false)=target.acknowledged(now,id,revision,ack,op,current,busy,pending)
  assertTrue(matches());assertFalse(matches(op="PENDING"));assertFalse(matches(ack=null));assertFalse(matches(busy=true));assertFalse(matches(pending=true));assertFalse(matches(current=false))
  assertFalse("an old ACK cannot close the photo picker",target.acknowledged(p,"diary",3,3,"ACK",true,false,false,pendingSelection=true))
  assertFalse(matches(id="other"));assertFalse(matches(revision=4,ack=4));assertFalse(matches(now=p.copy(nonce="another-page")))
  for(scope in listOf(p.scope.copy(accountKey="ping"),p.scope.copy(deviceId="new-device"),p.scope.copy(sessionGeneration=2),p.scope.copy(scopeNonce="new-scope"),p.scope.copy(datasetEpoch="new-epoch")))assertFalse(matches(now=p.copy(scope=scope)))
 }
}
