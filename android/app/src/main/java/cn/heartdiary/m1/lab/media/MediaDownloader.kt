package cn.heartdiary.m1.lab.media
import android.os.CancellationSignal
import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
/** Shared preview-to-original display sequence; completion never grants a fresh stamp. */
class MediaDownloader(private val media:MediaCoordinator,private val current:(RequestStamp)->Boolean){
 var lastFailure:String?=null;private set
 suspend fun load(stamp:RequestStamp,photo:PhotoDraft,target:OriginalViewer,cancellation:CancellationSignal?=null,onProgress:(Long)->Unit={},onPhase:(String)->Unit={}):MediaCandidate? {
  lastFailure=null;var pending:MediaCandidate?=null
  try{val preview=media.fetch(stamp,photo,"preview");pending=preview;if(!media.publish(preview))return null;val bitmap=OriginalDecoder(media).decode(preview);if(!withContext(Dispatchers.Main){target.bind(bitmap)})return null;withContext(Dispatchers.Main){onPhase("正在显示预览，正在获取原件")}
   val original=media.fetch(stamp,photo,"original",cancellation=cancellation,onProgress=onProgress);pending=original;if(!media.publish(original))return null;val decoded=OriginalDecoder(media).decode(original);if(!withContext(Dispatchers.Main){target.bind(decoded)})return null;withContext(Dispatchers.Main){onPhase("原件已校验，点击图片放大真实细节")};return original
  }catch(error:kotlinx.coroutines.CancellationException){throw error}catch(error:Exception){lastFailure=error.javaClass.simpleName;if(current(stamp))withContext(Dispatchers.Main){onPhase("原件获取未确认，保留预览；可重试")};return null}finally{pending?.let{media.discard(it)}}
 }
}
