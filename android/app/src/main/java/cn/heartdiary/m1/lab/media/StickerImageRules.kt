package cn.heartdiary.m1.lab.media

import android.graphics.BitmapFactory

/** Bounded original inspection before a sticker is copied into encrypted durable storage. */
object StickerImageRules {
 fun validate(raw:ByteArray,mime:String){
  require(raw.size in 1..12582912){"STICKER_LIMIT_12_MIB"}
  fun tag(at:Int)=String(raw,at,4,Charsets.US_ASCII)
  fun u32(at:Int,little:Boolean):Long {require(at>=0&&at+4<=raw.size);var n=0L;for(i in 0..3)n=n or ((raw[at+i].toLong() and 255) shl (if(little)i*8 else (3-i)*8));return n}
  when(mime){
   "image/png"->{require(raw.size>=8&&raw.copyOfRange(0,8).contentEquals(byteArrayOf(0x89.toByte(),80,78,71,13,10,26,10)));var at=8;var ended=false;while(at+12<=raw.size){val n=u32(at,false);require(n<=raw.size-at-12);val t=tag(at+4);require(t!="acTL"&&t!="fcTL"&&t!="fdAT"){"ANIMATED_STICKER_UNSUPPORTED"};at+=(n+12).toInt();if(t=="IEND"){ended=true;break}};require(ended&&at==raw.size)}
   "image/webp"->{require(raw.size>=20&&tag(0)=="RIFF"&&tag(8)=="WEBP"&&u32(4,true)+8==raw.size.toLong());var at=12;while(at+8<=raw.size){val t=tag(at);val n=u32(at+4,true);require(n<=raw.size-at-8);require(t!="ANIM"&&t!="ANMF"){"ANIMATED_STICKER_UNSUPPORTED"};if(t=="VP8X"){require(n>=10);require(raw[at+8].toInt() and 2==0){"ANIMATED_STICKER_UNSUPPORTED"}};at+=(8+n+(n and 1)).toInt()};require(at==raw.size)}
   "image/jpeg"->require(raw.size>=3&&raw[0]==0xff.toByte()&&raw[1]==0xd8.toByte()&&raw[2]==0xff.toByte())
   else->error("UNSUPPORTED_STICKER_MIME")
  }
  val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(raw,0,raw.size,bounds)
  require(bounds.outWidth>0&&bounds.outHeight>0&&bounds.outWidth.toLong()*bounds.outHeight<=32000000){"STICKER_LIMIT_32_MP"}
  require(bounds.outMimeType==mime){"STICKER_MIME_MISMATCH"}
 }
}
