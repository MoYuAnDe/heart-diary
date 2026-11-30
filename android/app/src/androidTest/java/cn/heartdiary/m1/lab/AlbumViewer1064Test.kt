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

/** Native drawing/ownership checks with generated pixels; never opens a service or stored photo. */
class AlbumViewer1064Test {
 @Test fun explicitResetRetainsFullFrameAndRecyclesDetailPixels()=onMain {
  val stamp=RequestStamp("peng","synthetic-album",1,"synthetic-scope","synthetic-epoch")
  var active=true
  val view=OriginalViewer(InstrumentationRegistry.getInstrumentation().targetContext){active&&it==stamp}
  val base=Bitmap.createBitmap(800,600,Bitmap.Config.ARGB_8888)
  Canvas(base).apply{drawColor(Color.RED);drawRect(400f,0f,800f,600f,android.graphics.Paint().apply{color=Color.GREEN})}
  val original=DecodedImage(base,stamp,"synthetic-original-hash",Rect(0,0,800,600),1,"original")
  view.layout(0,0,400,300);assertTrue(view.bind(original))
  var requested:Rect?=null;var resets=0
  view.onZoom={requested=Rect(it)};view.onZoomReset={resets++}
  draw(view).recycle()
  tap(view,200f,150f)
  val region=checkNotNull(requested)
  assertTrue(region.width()<800)
  val tile=Bitmap.createBitmap(region.width(),region.height(),Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLUE)}
  assertTrue(view.bindDetail(DecodedImage(tile,stamp,"synthetic-original-hash",region,1,"original")))
  draw(view).also{assertEquals(Color.BLUE,it.getPixel(200,150));it.recycle()}
  view.resetZoom()
  assertEquals(1,resets);assertTrue(tile.isRecycled);assertFalse(base.isRecycled)
  draw(view).also{assertEquals(Color.RED,it.getPixel(20,150));assertEquals(Color.GREEN,it.getPixel(380,150));it.recycle()}
  // Page or identity invalidation still clears the frame before another draw.
  active=false
  draw(view).also{assertEquals(Color.BLACK,it.getPixel(20,150));it.recycle()}
  assertTrue(base.isRecycled)
 }
 private fun draw(view:OriginalViewer)=Bitmap.createBitmap(400,300,Bitmap.Config.ARGB_8888).also{view.draw(Canvas(it))}
 private fun tap(view:OriginalViewer,x:Float,y:Float){val now=SystemClock.uptimeMillis();for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP))MotionEvent.obtain(now,now+action*20,action,x,y,0).let{try{assertTrue(view.dispatchTouchEvent(it))}finally{it.recycle()}}}
 private fun onMain(block:()->Unit){var failure:Throwable?=null;InstrumentationRegistry.getInstrumentation().runOnMainSync{try{block()}catch(t:Throwable){failure=t}};failure?.let{throw it}}
}
