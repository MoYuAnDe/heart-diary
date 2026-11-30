package android.graphics

// Decoder IO boundary only; native drawing/gesture coverage lives in androidTest.
class Rect(val left:Int,val top:Int,val right:Int,val bottom:Int) {
 constructor(other:Rect):this(other.left,other.top,other.right,other.bottom)
 fun width()=right-left
 fun height()=bottom-top
 val isEmpty get()=width()<=0||height()<=0
 fun contains(other:Rect)=left<=other.left&&top<=other.top&&right>=other.right&&bottom>=other.bottom
}
class Bitmap(val width:Int,val height:Int) {
 enum class Config { ARGB_8888 }
 var isRecycled=false;private set
 fun recycle(){isRecycled=true}
}
object BitmapFactory { class Options {var inSampleSize=1;var inPreferredConfig=Bitmap.Config.ARGB_8888} }
class BitmapRegionDecoder {
 val width=4096;val height=3072
 fun decodeRegion(area:Rect,options:BitmapFactory.Options):Bitmap {
  if(failNext){failNext=false;error("synthetic decode failure")}
  return Bitmap(area.width()/options.inSampleSize,area.height()/options.inSampleSize).also{onDecode?.invoke(it)}
 }
 fun recycle(){}
 companion object {@Volatile var failNext=false;@Volatile var onDecode:((Bitmap)->Unit)?=null;fun newInstance(path:String,shareable:Boolean)=BitmapRegionDecoder()}
}
