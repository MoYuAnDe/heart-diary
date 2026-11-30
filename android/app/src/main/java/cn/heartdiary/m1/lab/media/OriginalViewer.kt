package cn.heartdiary.m1.lab.media
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.graphics.RectF
import android.graphics.BitmapRegionDecoder
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
class DecodedImage(val bitmap:Bitmap,val stamp:RequestStamp,val inputSha256:String,val region:Rect,val sample:Int,val variant:String)
class OriginalDecoder(private val media:MediaCoordinator){
 suspend fun decode(candidate:MediaCandidate,region:Rect?=null):DecodedImage=withContext(Dispatchers.IO){media.open(candidate).use{read->
  val decoder=checkNotNull(BitmapRegionDecoder.newInstance(read.file.path,false));try{val area=region?.let{Rect(it)}?:Rect(0,0,decoder.width,decoder.height);require(!area.isEmpty&&Rect(0,0,decoder.width,decoder.height).contains(area)){"DECODE_REGION_BOUNDS"};var sample=1;while(maxOf(area.width(),area.height())/sample>1280)sample*=2
   val bitmap=checkNotNull(decoder.decodeRegion(area,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888}));check(bitmap.width.toLong()*bitmap.height<=2_000_000){"DECODE_PIXEL_LIMIT"};DecodedImage(bitmap,candidate.stamp,candidate.local.sha256,area,sample,candidate.variant)
  }finally{decoder.recycle()}
 }}
}
/** The final drawing boundary checks scope again; a completed decoder is not authority. */
class OriginalViewer(context:Context,private val canvasColor:Int=Color.BLACK,private val current:(RequestStamp)->Boolean):View(context){
 private var image:DecodedImage?=null
 private var detail:DecodedImage?=null
 private val paint=Paint().apply{isFilterBitmap=true;isDither=false}
 private var drawn:String?=null
 private val destination=RectF()
 private val tileDestination=RectF()
 private val slop=ViewConfiguration.get(context).scaledTouchSlop
 private val swipeThreshold=48f*context.resources.displayMetrics.density
 private val doubleTapTimeout=ViewConfiguration.getDoubleTapTimeout().toLong()
 private val doubleTapSlop=slop*3f
 internal var panZoom=true
 var onZoom:((Rect)->Unit)?=null
 var onZoomReset:(()->Unit)?=null
 var onMove:((Int)->Unit)?=null
 private var downX=0f
 private var downY=0f
 private var lastX=0f
 private var lastY=0f
 private var lastTapTime=0L
 private var lastTapX=0f
 private var lastTapY=0f
 private var dragged=false
 private var pinched=false
 private var activeTouch=false
 private var viewportChanged=false
 private var pinchSpan=0f
 private var pinchX=0f
 private var pinchY=0f
 private var zoom=1f
 private var panX=0f
 private var panY=0f
 private var swipeOffsetX=0f
 private var zoomAnimator:ValueAnimator?=null
 private var requestedRegion:Rect?=null

 /** Copy only the already verified, bounded pixels shown on the source page. */
 internal fun bindThumbnail(source:Bitmap?,stamp:RequestStamp):Boolean {
  if(!current(stamp)||source==null||source.isRecycled||source.width.toLong()*source.height>400_000)return false
  val bitmap=source.copy(Bitmap.Config.ARGB_8888,false)?:return false
  return bind(DecodedImage(bitmap,stamp,"",Rect(0,0,bitmap.width,bitmap.height),1,"thumb"))
 }

 fun bind(value:DecodedImage):Boolean {
  if(!current(value.stamp)){value.bitmap.recycle();return false}
  clear()
  image=value
  contentDescription=if(value.variant=="original")"原图已加载，双击或双指可缩放，左右滑动切换"else"正在加载原图"
  invalidate()
  return true
 }

 /** A source-resolution tile overlays the whole-photo bitmap, preserving the viewport. */
 internal fun bindDetail(value:DecodedImage):Boolean {
  val base=image
  if(base==null||!current(value.stamp)||base.stamp!=value.stamp||base.inputSha256!=value.inputSha256||!base.region.contains(value.region)){
   value.bitmap.recycle()
   return false
  }
  if(zoom==1f){value.bitmap.recycle();return false}
  recycleDetail()
  detail=value
  invalidate()
  return true
 }

 private fun recycleDetail(){detail?.bitmap?.takeUnless{it.isRecycled}?.recycle();detail=null}
 private fun cancelZoomAnimation(){zoomAnimator?.cancel();zoomAnimator=null}
 fun clear(){
  cancelZoomAnimation()
  image?.bitmap?.takeUnless{it.isRecycled}?.recycle()
  image=null
  recycleDetail()
  requestedRegion=null
  activeTouch=false
  zoom=1f;panX=0f;panY=0f;swipeOffsetX=0f
  drawn=null
  contentDescription="照片暂不可用"
  invalidate()
 }
 val lastDrawnVariant:String? get()=drawn
 fun resetZoom(){
  val value=image?:return
  if(!current(value.stamp)){clear();return}
  cancelZoomAnimation()
  zoom=1f;panX=0f;panY=0f;swipeOffsetX=0f;viewportChanged=false
  finishViewport(value)
 }
 private fun fit(value:DecodedImage)=minOf(width.toFloat()/value.region.width(),height.toFloat()/value.region.height())
 private fun maxZoom(value:DecodedImage)=(maxOf(value.region.width(),value.region.height())/256f).coerceIn(4f,64f)
 private fun constrain(value:DecodedImage){
  val scale=fit(value)*zoom
  val x=maxOf(0f,(value.region.width()*scale-width)/2f)
  val y=maxOf(0f,(value.region.height()*scale-height)/2f)
  panX=panX.coerceIn(-x,x)
  panY=panY.coerceIn(-y,y)
 }
 private fun place(value:DecodedImage):Float{
  if(!panZoom){
   val scale=minOf(width.toFloat()/value.bitmap.width,height.toFloat()/value.bitmap.height)
   val w=value.bitmap.width*scale;val h=value.bitmap.height*scale
   destination.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
   return scale
  }
  constrain(value)
  val scale=fit(value)*zoom
  val w=value.region.width()*scale
  val h=value.region.height()*scale
  val offsetX=if(zoom==1f)swipeOffsetX else 0f
  destination.set((width-w)/2+panX+offsetX,(height-h)/2+panY,(width+w)/2+panX+offsetX,(height+h)/2+panY)
  return scale
 }
 override fun onDraw(canvas:Canvas){
  super.onDraw(canvas)
  canvas.drawColor(canvasColor)
  drawn=null
  val value=image?:return
  if(!current(value.stamp)){clear();return}
  if(value.bitmap.isRecycled)return
  val scale=place(value)
  paint.isFilterBitmap=true
  canvas.drawBitmap(value.bitmap,null,destination,paint)
  detail?.takeIf{zoom>1f&&!it.bitmap.isRecycled}?.let{tile->
   val l=destination.left+(tile.region.left-value.region.left)*scale
   val t=destination.top+(tile.region.top-value.region.top)*scale
   tileDestination.set(l,t,l+tile.region.width()*scale,t+tile.region.height()*scale)
   canvas.drawBitmap(tile.bitmap,null,tileDestination,paint)
  }
  drawn=value.variant
 }

 private fun animateZoomTo(value:DecodedImage,targetZoom:Float,targetPanX:Float,targetPanY:Float){
  cancelZoomAnimation()
  if(!ValueAnimator.areAnimatorsEnabled()){
   zoom=targetZoom;panX=targetPanX;panY=targetPanY
   constrain(value)
   finishViewport(value)
   return
  }
  val startZoom=zoom;val startPanX=panX;val startPanY=panY
  zoomAnimator=ValueAnimator.ofFloat(0f,1f).apply{
   duration=220L
   interpolator=DecelerateInterpolator()
   addUpdateListener{anim->
    val t=anim.animatedValue as Float
    zoom=startZoom+(targetZoom-startZoom)*t
    panX=startPanX+(targetPanX-startPanX)*t
    panY=startPanY+(targetPanY-startPanY)*t
    constrain(value)
    invalidate()
   }
   addListener(object:android.animation.AnimatorListenerAdapter(){
    override fun onAnimationEnd(animation:android.animation.Animator){
     if(zoomAnimator===animation)zoomAnimator=null
     if(image===value)finishViewport(value)
    }
   })
   start()
  }
 }

 private fun magnify(value:DecodedImage,factor:Float,fromX:Float,fromY:Float,toX:Float,toY:Float){
  val next=(zoom*factor).coerceIn(1f,maxZoom(value)).let{if(it<1.01f)1f else it}
  val ratio=next/zoom
  panX=(width/2f+panX-fromX)*ratio+toX-width/2f
  panY=(height/2f+panY-fromY)*ratio+toY-height/2f
  zoom=next
  constrain(value)
  viewportChanged=true
  invalidate()
 }

 private fun finishViewport(value:DecodedImage){
  if(zoom==1f){
   requestedRegion=null
   recycleDetail()
   onZoomReset?.invoke()
   invalidate()
   return
  }
  val scale=place(value)
  if(scale<=0f)return
  val left=(value.region.left+floor(-destination.left/scale).toInt()).coerceIn(value.region.left,value.region.right-1)
  val top=(value.region.top+floor(-destination.top/scale).toInt()).coerceIn(value.region.top,value.region.bottom-1)
  val right=(value.region.left+ceil((width-destination.left)/scale).toInt()).coerceIn(left+1,value.region.right)
  val bottom=(value.region.top+ceil((height-destination.top)/scale).toInt()).coerceIn(top+1,value.region.bottom)
  val region=Rect(left,top,right,bottom)
  if(region!=requestedRegion){requestedRegion=Rect(region);onZoom?.invoke(region)}
 }

 private fun pinch(event:MotionEvent,first:Int,second:Int,value:DecodedImage?,apply:Boolean){
  val x=(event.getX(first)+event.getX(second))/2
  val y=(event.getY(first)+event.getY(second))/2
  val span=hypot(event.getX(first)-event.getX(second),event.getY(first)-event.getY(second))
  if(apply&&value!=null&&pinchSpan>0f&&span>0f)magnify(value,span/pinchSpan,pinchX,pinchY,x,y)
  pinchX=x;pinchY=y;pinchSpan=span
 }

 override fun onTouchEvent(event:MotionEvent):Boolean {
  if(!panZoom)return legacyTouch(event)
  if(!activeTouch&&event.actionMasked!=MotionEvent.ACTION_DOWN)return true
  val bound=image
  if(bound!=null&&!current(bound.stamp)){clear();return true}
  val value=bound?.takeIf{it.variant=="original"&&onZoom!=null}
  when(event.actionMasked){
   MotionEvent.ACTION_DOWN->{
    cancelZoomAnimation()
    activeTouch=true
    downX=event.x;downY=event.y;lastX=event.x;lastY=event.y
    dragged=false;pinched=false;viewportChanged=false;pinchSpan=0f;swipeOffsetX=0f
    if(zoom>1f)parent?.requestDisallowInterceptTouchEvent(true)
   }
   MotionEvent.ACTION_POINTER_DOWN->{
    pinched=true
    swipeOffsetX=0f
    parent?.requestDisallowInterceptTouchEvent(true)
    if(event.pointerCount==2)pinch(event,0,1,value,false)else pinchSpan=0f
   }
   MotionEvent.ACTION_MOVE->{
    if(event.pointerCount==2)pinch(event,0,1,value,true)
    else if(event.pointerCount==1){
     val dx=event.x-downX;val dy=event.y-downY
     if(abs(dx)>slop||abs(dy)>slop)dragged=true
     if((dragged||pinched)&&value!=null&&zoom>1f){
      parent?.requestDisallowInterceptTouchEvent(true)
      panX+=event.x-lastX;panY+=event.y-lastY
      constrain(value);viewportChanged=true;invalidate()
     }else if(!pinched&&dragged&&zoom==1f&&onMove!=null&&abs(dx)>abs(dy)){
      parent?.requestDisallowInterceptTouchEvent(true)
      swipeOffsetX=dx.coerceIn(-width*.4f,width*.4f)
      invalidate()
     }
     if(dragged||pinched){lastX=event.x;lastY=event.y}
    }
   }
   MotionEvent.ACTION_POINTER_UP->{
    val remaining=(0 until event.pointerCount).filter{it!=event.actionIndex}
    if(remaining.size==2)pinch(event,remaining[0],remaining[1],value,false)
    else if(remaining.size==1){lastX=event.getX(remaining[0]);lastY=event.getY(remaining[0]);pinchSpan=0f}
   }
   MotionEvent.ACTION_UP->{
    activeTouch=false
    parent?.requestDisallowInterceptTouchEvent(false)
    val dx=event.x-downX
    val dy=event.y-downY
    val swiped=!pinched&&zoom==1f&&abs(dx)>swipeThreshold&&abs(dx)>abs(dy)
    if(swipeOffsetX!=0f){swipeOffsetX=0f;invalidate()}
    if(swiped&&onMove!=null){onMove?.invoke(if(dx<0)1 else -1);return true}
    if(value!=null){
     if(!pinched&&!dragged&&abs(dx)<=slop&&abs(dy)<=slop){
      val now=SystemClock.uptimeMillis()
      val isDoubleTap=now-lastTapTime<=doubleTapTimeout&&hypot(event.x-lastTapX,event.y-lastTapY)<=doubleTapSlop
      if(isDoubleTap){
       lastTapTime=0L
       place(value)
       if(zoom>1f){
        animateZoomTo(value,1f,0f,0f)
        performClick()
       }else if(destination.contains(event.x,event.y)){
        val targetZoom=minOf(2.5f,maxZoom(value))
        val targetPanX=(width/2f+panX-event.x)*targetZoom
        val targetPanY=(height/2f+panY-event.y)*targetZoom
        animateZoomTo(value,targetZoom,targetPanX,targetPanY)
        performClick()
       }
      }else{
       lastTapTime=now;lastTapX=event.x;lastTapY=event.y
      }
     }else if(viewportChanged){
      finishViewport(value)
     }
    }
   }
   MotionEvent.ACTION_CANCEL->{
    activeTouch=false
    parent?.requestDisallowInterceptTouchEvent(false)
    if(swipeOffsetX!=0f){swipeOffsetX=0f;invalidate()}
    if(value!=null&&viewportChanged)finishViewport(value)
   }
  }
  return true
 }

 private fun legacyTouch(event:MotionEvent):Boolean {
  if(event.action==MotionEvent.ACTION_DOWN){downX=event.x;return true}
  if(event.action!=MotionEvent.ACTION_UP)return true
  if(abs(event.x-downX)>64&&onMove!=null){onMove?.invoke(if(event.x<downX)1 else -1);return true}
  val value=image?:return true
  if(value.variant!="original"||!current(value.stamp)||!destination.contains(event.x,event.y))return true
  val x=(value.region.left+(event.x-destination.left)/destination.width()*value.region.width()).toInt()
  val y=(value.region.top+(event.y-destination.top)/destination.height()*value.region.height()).toInt()
  val w=minOf(256,value.region.width());val h=minOf(256,value.region.height())
  val left=(x-w/2).coerceIn(value.region.left,value.region.right-w)
  val top=(y-h/2).coerceIn(value.region.top,value.region.bottom-h)
  onZoom?.invoke(Rect(left,top,left+w,top+h))
  performClick()
  return true
 }
 override fun performClick():Boolean{super.performClick();return true}
}
