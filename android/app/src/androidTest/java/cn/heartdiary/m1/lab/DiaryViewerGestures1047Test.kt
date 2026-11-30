package cn.heartdiary.m1.lab

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.media.DecodedImage
import cn.heartdiary.m1.lab.media.OriginalViewer
import org.junit.Assert.*
import org.junit.Test

/** Native events on the production image View. The synthetic original never uses the service. */
class DiaryViewerGestures1047Test {
 @Test fun visibleThumbnailOwnsItsPixelsAndFitsTheSameViewportAsOriginal() = onMain {
  var active=true
  val view=OriginalViewer(InstrumentationRegistry.getInstrumentation().targetContext){active&&it==stamp}
  view.layout(0,0,400,300)
  val thumbnail=Bitmap.createBitmap(80,40,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.RED)}
  assertTrue(view.bindThumbnail(thumbnail,stamp))
  thumbnail.recycle()
  draw(view).also{assertEquals(Color.BLACK,it.getPixel(200,49));assertEquals(Color.RED,it.getPixel(200,50));it.recycle()}
  assertEquals("thumb",view.lastDrawnVariant)

  val full=Bitmap.createBitmap(800,400,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.GREEN)}
  assertTrue(view.bind(DecodedImage(full,stamp,"full",Rect(0,0,800,400),1,"original")))
  draw(view).also{assertEquals(Color.BLACK,it.getPixel(200,49));assertEquals(Color.GREEN,it.getPixel(200,50));it.recycle()}
  assertEquals("original",view.lastDrawnVariant)

  active=false
  draw(view).also{assertEquals(Color.BLACK,it.getPixel(200,150));it.recycle()}
  assertTrue(full.isRecycled)
 }

 @Test fun staleOrRecycledThumbnailCannotBecomeTheFirstFrame() = onMain {
  val view=OriginalViewer(InstrumentationRegistry.getInstrumentation().targetContext){it==stamp}
  view.layout(0,0,400,300)
  val thumbnail=Bitmap.createBitmap(80,40,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.RED)}
  assertFalse(view.bindThumbnail(thumbnail,stamp.copy(scopeNonce="old")))
  assertFalse(thumbnail.isRecycled)
  thumbnail.recycle()
  assertFalse(view.bindThumbnail(thumbnail,stamp))
  assertEquals(Color.BLACK,draw(view).usePixel(200,150))
 }

 @Test fun magnifiedOriginalPansAtItsEdgesWithoutChangingPhotos() = onMain {
  val view=viewer()
  val regions=mutableListOf<Rect>()
  val moves=mutableListOf<Int>()
  view.onZoom={regions.add(Rect(it))}
  view.onMove={moves.add(it)}
  draw(view).recycle()
  sequence(view,MotionEvent.ACTION_DOWN to (200f to 150f),MotionEvent.ACTION_UP to (200f to 150f))
  val center=regions.single()
  assertTrue("a tap opens a real crop of the original",center.width() in 1..799 && center.centerX() in 399..401)
  assertEquals(Color.RED,draw(view).usePixel(235,150))
  sequence(view,MotionEvent.ACTION_DOWN to (210f to 150f),MotionEvent.ACTION_MOVE to (28f to 150f),MotionEvent.ACTION_UP to (28f to 150f))
  assertTrue("a magnified drag must not page",moves.isEmpty())
  assertTrue("the visible source region must shift toward the right",regions.last().centerX()>center.centerX())
  repeat(4){
   sequence(view,MotionEvent.ACTION_DOWN to (335f to 255f),MotionEvent.ACTION_MOVE to (4f to 2f),MotionEvent.ACTION_UP to (4f to 2f))
  }
  assertEquals(800,regions.last().right)
  assertEquals(600,regions.last().bottom)
  assertTrue("edges cannot expose space beyond the photo",draw(view).usePixel(399,299)!=Color.BLACK)
  view.clear()
  assertTrue(view.bind(image("second")))
  draw(view).recycle()
  sequence(view,MotionEvent.ACTION_DOWN to (350f to 150f),MotionEvent.ACTION_MOVE to (40f to 152f),MotionEvent.ACTION_UP to (40f to 152f))
  assertEquals("a new photo fits again and can be swiped",listOf(1),moves)
  view.clear()
 }

 @Test fun twoPointerScaleCanReturnToFitWithoutPagingOnFingerLift() = onMain {
  val view=viewer()
  val regions=mutableListOf<Rect>()
  val moves=mutableListOf<Int>()
  view.onZoom={regions.add(Rect(it))}
  view.onMove={moves.add(it)}
  draw(view).recycle()
  pinch(view,listOf(80f,180f,270f,320f))
  assertTrue("the native pinch must request original pixels for the scaled region",regions.last().width() in 1..600)
  pinch(view,listOf(330f,240f,140f,40f))
  assertTrue("lifting either pinch finger cannot page",moves.isEmpty())
  sequence(view,MotionEvent.ACTION_DOWN to (340f to 150f),MotionEvent.ACTION_MOVE to (50f to 153f),MotionEvent.ACTION_UP to (50f to 153f))
  assertEquals("zooming out to fit restores swipe navigation",listOf(1),moves)
  view.clear()
 }

 private val stamp=RequestStamp("peng","viewer-test",1,"scope","epoch")
 private fun onMain(action:()->Unit) {
  var failure:Throwable?=null
  InstrumentationRegistry.getInstrumentation().runOnMainSync{try{action()}catch(t:Throwable){failure=t}}
  failure?.let{throw it}
 }
 private fun image(id:String):DecodedImage {
  val b=Bitmap.createBitmap(800,600,Bitmap.Config.ARGB_8888)
  for(x in 0 until b.width)for(y in 0 until b.height)b.setPixel(x,y,if(x<440)Color.RED else Color.GREEN)
  return DecodedImage(b,stamp,id,Rect(0,0,b.width,b.height),1,"original")
 }
 private fun viewer()=OriginalViewer(InstrumentationRegistry.getInstrumentation().targetContext){it==stamp}.apply{
  layout(0,0,400,300)
  assertTrue(bind(image("first")))
 }
 private fun draw(view:OriginalViewer):Bitmap=Bitmap.createBitmap(400,300,Bitmap.Config.ARGB_8888).also{view.draw(Canvas(it))}
 private fun Bitmap.usePixel(x:Int,y:Int)=getPixel(x,y).also{recycle()}
 private fun sequence(view:OriginalViewer,vararg events:Pair<Int,Pair<Float,Float>>){
  val start=SystemClock.uptimeMillis()
  for((i,event) in events.withIndex())MotionEvent.obtain(start,start+i*20,event.first,event.second.first,event.second.second,0).let{
   try{assertTrue(view.dispatchTouchEvent(it))}finally{it.recycle()}
  }
 }
 private fun pinch(view:OriginalViewer,spans:List<Float>){
  val start=SystemClock.uptimeMillis()
  var step=0
  fun emit(action:Int,vararg xs:Float){
   val ids=Array(xs.size){i->MotionEvent.PointerProperties().apply{id=i;toolType=MotionEvent.TOOL_TYPE_FINGER}}
   val points=Array(xs.size){i->MotionEvent.PointerCoords().apply{x=xs[i];y=150f;pressure=1f;size=1f}}
   MotionEvent.obtain(start,start+step++*30,action,xs.size,ids,points,0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0).let{
    try{assertTrue(view.dispatchTouchEvent(it))}finally{it.recycle()}
   }
  }
  emit(MotionEvent.ACTION_DOWN,200f-spans.first()/2)
  emit(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),200f-spans.first()/2,200f+spans.first()/2)
  for(span in spans)emit(MotionEvent.ACTION_MOVE,200f-span/2,200f+span/2)
  emit(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),200f-spans.last()/2,200f+spans.last()/2)
  emit(MotionEvent.ACTION_UP,200f-spans.last()/2)
 }
}
