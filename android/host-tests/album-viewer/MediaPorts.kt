package cn.heartdiary.m1.lab.media

import android.graphics.*
import android.os.CancellationSignal
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.PageStamp
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

data class LocalOriginal(val sha256:String="synthetic-original")
class MediaFiles{fun originals(current:(RequestStamp)->Boolean)=OriginalStore(current)}
class OriginalStore(private val current:(RequestStamp)->Boolean){fun openVerified(account:String,local:LocalOriginal,stamp:RequestStamp):Read {check(current(stamp));return Read()};fun closeReadHandles(){}}
class Read:AutoCloseable{val file=File("synthetic-never-opened.png");override fun close(){}}
class PersistentPictures {var loads=0; suspend fun load(page:PageStamp,stamp:RequestStamp,asset:String,variant:String,store:OriginalStore,current:()->Boolean,cancel:CancellationSignal):LocalOriginal {check(current());check(!cancel.cancelled);loads++;return LocalOriginal("sha-$asset")}}
class MediaHttpException(val status:Int):Exception()
object OriginalLane {private val lock=Mutex();suspend fun <T> use(block:suspend()->T):T=lock.withLock{block()}}
class DecodedImage(val bitmap:Bitmap,val stamp:RequestStamp,val inputSha256:String,val region:Rect,val sample:Int,val variant:String)
class OriginalViewer(private val current:(RequestStamp)->Boolean) {
 var onZoom:((Rect)->Unit)?=null;var onMove:((Int)->Unit)?=null;var onZoomReset:(()->Unit)?=null
 var contentDescription="";var base:DecodedImage?=null;var detail:DecodedImage?=null
 fun clear(){base?.bitmap?.recycle();detail?.bitmap?.recycle();base=null;detail=null}
 fun bindThumbnail(source:Bitmap?,stamp:RequestStamp):Boolean {
  if(source==null||source.isRecycled||!current(stamp))return false
  return bind(DecodedImage(Bitmap(source.width,source.height),stamp,"",Rect(0,0,source.width,source.height),1,"thumb"))
 }
 fun bind(image:DecodedImage):Boolean {if(!current(image.stamp)){image.bitmap.recycle();return false};clear();base=image;return true}
 fun bindDetail(image:DecodedImage):Boolean {if(!current(image.stamp)||base?.stamp!=image.stamp||base?.inputSha256!=image.inputSha256){image.bitmap.recycle();return false};detail?.bitmap?.recycle();detail=image;return true}
 fun resetZoom(){detail?.bitmap?.recycle();detail=null;onZoomReset?.invoke()}
}
