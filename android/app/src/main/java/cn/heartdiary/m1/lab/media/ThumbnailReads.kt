package cn.heartdiary.m1.lab.media

import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.PageRequests
import cn.heartdiary.m1.lab.data.PageStamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal class ThumbnailReads(private val requests:PageRequests,private val mediaFiles:MediaFiles) {
 fun openStore(current:(RequestStamp)->Boolean)=mediaFiles.originals(current)

 suspend fun <T> local(
  p:PageStamp,original:LocalOriginal,stamp:()->RequestStamp,current:(RequestStamp)->Boolean,decode:(File)->T,
 ):T {
  val session=requests.pageSession(p.scope)
  return OriginalLane.use {
   openStore(current).openLocalReview(session.account,original,stamp()).use{decode(it.file)}
  }
 }

 suspend fun verified(p:PageStamp,store:OriginalStore,original:LocalOriginal,stamp:RequestStamp,decode:(File)->Unit){
  val account=requests.pageSession(p.scope).account
  withContext(Dispatchers.IO){store.openVerified(account,original,stamp).use{decode(it.file)}}
 }
}
