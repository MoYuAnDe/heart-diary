package cn.heartdiary.m1.lab.ui
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.CapturedResponse
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*

/** Borrows the mounted thumbnail until the authorized viewer takes its own copy. */
internal class ViewerThumbnail(private val page:PageStamp,private val assetId:String){
 var bitmap:Bitmap?=null
 fun pixelsFor(page:PageStamp,assetId:String?)=bitmap.takeIf{this.page==page&&this.assetId==assetId}
}

/** Lab-only observation: receives no credentials and never supplies a bitmap or save result. */
internal object ThumbnailRuntimeProbe {
 @Volatile var beforePublish:(suspend(PageStamp,String)->Unit)?=null
 suspend fun publishing(p:PageStamp,asset:String){if(cn.heartdiary.m1.lab.BuildConfig.DEBUG)beforePublish?.invoke(p,asset)}
 @Volatile var observer:((ThumbnailIdentity?,String,String,String?,String?,Long)->Unit)?=null
 fun note(i:ThumbnailIdentity?,asset:String,phase:String,mime:String?=null,etag:String?=null,bytes:Long=0){if(cn.heartdiary.m1.lab.BuildConfig.DEBUG)observer?.invoke(i,asset,phase,mime,etag,bytes)}
}

/** Remote rows fetch bounded derivatives; local editor thumbnails share the original lane. */
@Composable internal fun EntryThumbnail(repo:DiaryScreenModel,p:PageStamp,asset:String,local:LocalOriginal?,identity:ThumbnailIdentity?=null,modifier:Modifier=Modifier.size(96.dp),description:String?="日记照片缩略图",localStamp:cn.heartdiary.m1.lab.RequestStamp?=null,onDisplayed:((Boolean)->Unit)?=null,sticker:Boolean=false,contentScale:ContentScale=if(sticker)ContentScale.Fit else ContentScale.Crop,bitmapModifier:Modifier=Modifier,compactStatus:Boolean=false,allowCompactRetry:Boolean=true,failureLabel:String?=null,onPreview:((android.graphics.Bitmap?)->Unit)?=null,coverPlaceholder:(@Composable ()->Unit)?=null){
 val catalog=if(sticker&&local==null)repo.engine.referenceCatalogs else null
 val reference=catalog?.let{remember(it,p.scope){it.observe(p.scope)}.collectAsState().value}
 val snapshot=reference?.snapshot
 val variant=reference?.descriptorForAsset(asset)?.thumb
 // Wait for disk hydration before considering the legacy network path.
 val rich=snapshot?.manifest==true
 val waiting=catalog!=null&&snapshot==null&&reference?.status==null
 val denied=reference?.denied==true
 var bitmap by remember(p,asset,identity,variant,rich,waiting,denied){mutableStateOf<android.graphics.Bitmap?>(null)}
 var status by remember(p,asset,identity){mutableStateOf("正在读取缩略图")}
 var retry by remember(p,asset,identity){mutableStateOf(0)}
 var failed by remember(p,asset,identity){mutableStateOf(false)}
 val retries=rememberCoroutineScope()
 fun retryThumbnail(){
  if(catalog!=null&&((rich&&variant==null)||denied))retries.launch{
   catalog.retryMedia(p.scope,asset);if(repo.current(p))retry++
  }else retry++
 }
 val displayedCallback by rememberUpdatedState(onDisplayed)
 val previewCallback by rememberUpdatedState(onPreview)
 val cancel=remember(p,asset,identity,retry,variant,rich,waiting,denied){android.os.CancellationSignal()}
 fun current(attempt:Int)=repo.current(p)&&attempt==retry&&(identity==null||repo.currentThumbnail(p,identity,attempt,retry))&&
  (catalog==null||!catalog.mediaDenied(p.scope)&&catalog.manifestAvailable(p.scope)==rich&&catalog.descriptorForAsset(p.scope,asset)?.thumb==variant)
 DisposableEffect(cancel){displayedCallback?.invoke(false);onDispose{displayedCallback?.invoke(false);previewCallback?.invoke(null);cancel.cancel();bitmap?.recycle();bitmap=null}}
 LaunchedEffect(cancel){
  val attempt=retry;var owned:android.graphics.Bitmap?=null
  try{
   displayedCallback?.invoke(false);failed=false;status="正在读取缩略图"
   if(waiting){catalog?.ensure(p.scope,ReferenceCatalogReason.OPEN);return@LaunchedEffect}
   if(denied){failed=true;return@LaunchedEffect}
   if(local!=null)withContext(Dispatchers.IO){
    owned=repo.thumbnails.local(p,local,{
     localStamp?:p.scope.copy(entityId=repo.state.value.id,draftRevision=repo.state.value.editor!!.row.localRevision)
    },{repo.current(p)}){file->
     val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
     BitmapFactory.decodeFile(file.path,bounds);check(bounds.outWidth>0&&bounds.outHeight>0)
     var sample=1
     while(maxOf(bounds.outWidth,bounds.outHeight)/sample>512||bounds.outWidth.toLong()*bounds.outHeight/sample/sample>400000)sample*=2
     BitmapFactory.decodeFile(file.path,BitmapFactory.Options().apply{inSampleSize=sample})
    }
   }else if(rich){
    checkNotNull(catalog)
    if(variant==null){
     catalog.ensure(p.scope,ReferenceCatalogReason.MEDIA_MISMATCH,asset)
     throw java.io.IOException("STICKER_VARIANT_UNAVAILABLE")
    }
    val stamp=p.scope.copy(entityId=asset,draftRevision=0,submitRevision=null,mediaGeneration=null)
    val data=repo.engine.pageData
    val credentials=data.pageSession(p.scope)
    try{
     repo.engine.mediaFiles.stickerAssets.draw(stamp,credentials,"thumb",variant.sha256,variant.bytes,variant.width,variant.height,
      scopeValid={repo.engine.isCurrentOperation(stamp)&&catalog.descriptorForAsset(stamp,asset)?.thumb==variant},callerValid={current(attempt)}){file->
      owned=checkNotNull(BitmapFactory.decodeFile(file.path))
     }
    }catch(e:MediaHttpException){
     if(e.status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,org.json.JSONObject()),current={current(attempt)})
     else if(e.status in missingPrivateRead){
      catalog.rejectMedia(p.scope,asset,variant.sha256)
      repo.engine.mediaFiles.stickerAssets.discard(stamp,"thumb",variant.sha256)
      catalog.ensure(p.scope,ReferenceCatalogReason.MEDIA_MISMATCH,asset)
     }
     throw e
    }catch(e:StickerDescriptorChanged){
     catalog.rejectMedia(p.scope,asset,variant.sha256)
     repo.engine.mediaFiles.stickerAssets.discard(stamp,"thumb",variant.sha256)
     catalog.ensure(p.scope,ReferenceCatalogReason.MEDIA_MISMATCH,asset)
     throw e
    }
    ThumbnailRuntimeProbe.publishing(p,asset)
    currentCoroutineContext().ensureActive()
    if(current(attempt)){bitmap=checkNotNull(owned);owned=null;ThumbnailRuntimeProbe.note(identity,asset,"published")}
   }else{
    val store=repo.thumbnails.openStore{current(attempt)}
    val mediaStamp=p.scope.copy(entityId=asset,draftRevision=0)
    var displayedHash:String?=null
    suspend fun draw(value:LocalOriginal){
     if(displayedHash==value.sha256||!current(attempt))return
     repo.thumbnails.verified(p,store,value,mediaStamp){file->
      val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
      BitmapFactory.decodeFile(file.path,opts)
      check(opts.outWidth.toLong()*opts.outHeight in 1..400000){"THUMBNAIL_PIXELS_LIMIT"}
      owned=checkNotNull(BitmapFactory.decodeFile(file.path))
     }
     ThumbnailRuntimeProbe.publishing(p,asset)
     currentCoroutineContext().ensureActive()
     if(current(attempt)){bitmap=owned;owned=null;displayedHash=value.sha256;ThumbnailRuntimeProbe.note(identity,asset,"published")}
    }
    val value=repo.persistentPictures.load(p,mediaStamp,asset,"thumb",store,{current(attempt)},cancel,sticker,
     showCached={cached->try{draw(cached)}catch(e:CancellationException){throw e}catch(_:Exception){}},
     onHeaders={mime,etag,bytes->ThumbnailRuntimeProbe.note(identity,asset,"headers",mime,etag,bytes)})
    draw(value)
   }
   if(local!=null){
    ThumbnailRuntimeProbe.publishing(p,asset)
    currentCoroutineContext().ensureActive();checkNotNull(owned){"THUMBNAIL_DECODE_FAILED"}
    if(current(attempt)){bitmap=owned;owned=null;ThumbnailRuntimeProbe.note(identity,asset,"published")}
   }
  }catch(e:CancellationException){throw e}catch(e:Exception){if(current(attempt)){
   if(coverPlaceholder!=null){
    val reason=when(e){
     is MediaHttpException->"HTTP_${e.status}"
     is java.io.IOException->"NETWORK_OR_CACHE_IO"
     else->if(e.message in setOf("THUMBNAIL_PIXELS_LIMIT","THUMBNAIL_LIMIT","BINARY_LENGTH_MISMATCH"))e.message else "DECODE_OR_VALIDATION"
    }
    android.util.Log.w("FootprintCover","thumbnail_failed reason=$reason attempt=$attempt")
   }
   if(e is MediaHttpException&&e.status in missingPrivateRead){bitmap?.recycle();bitmap=null}
   if(bitmap==null){displayedCallback?.invoke(false);status="缩略图读取失败";failed=true}
  }}finally{owned?.recycle();ThumbnailRuntimeProbe.note(identity,asset,"finished")}
 }
 val displayed=bitmap!=null&&!bitmap!!.isRecycled&&current(retry)
 if(onDisplayed!=null||onPreview!=null)SideEffect{
  displayedCallback?.invoke(displayed)
  previewCallback?.invoke(bitmap.takeIf{displayed})
 }
 if(coverPlaceholder!=null){
  Box(modifier){
   coverPlaceholder()
   if(displayed){
    val ready=bitmap!!
    val entering=remember(p,asset){MutableTransitionState(false).apply{targetState=true}}
    AnimatedVisibility(entering,Modifier.matchParentSize(),enter=fadeIn(MotionTokens.icon()),exit=ExitTransition.None){
     Image(ready.asImageBitmap(),contentDescription=description,contentScale=contentScale,
      modifier=Modifier.fillMaxSize().then(bitmapModifier).testTag("thumbnail-ready-${identity?.entryId?:asset}"))
    }
   }
  }
  return
 }
 if(compactStatus){
  CompactThumbnailView(if(displayed)bitmap else null,failed,modifier,description,identity?.entryId?:asset,bitmapModifier,allowCompactRetry,::retryThumbnail)
  return
 }
 if(displayed){
  val ready=bitmap!!
  if(contentScale==ContentScale.Fit&&!sticker)BoxWithConstraints(modifier,contentAlignment=Alignment.Center){
   // Observe bitmap pixels, not the empty bands around a fitted photo.
   val ratio=ready.width.toFloat()/ready.height.toFloat();val width=minOf(maxWidth,maxHeight*ratio)
   Image(ready.asImageBitmap(),contentDescription=description,contentScale=ContentScale.Fit,modifier=Modifier.size(width,width/ratio).then(bitmapModifier).testTag("thumbnail-ready-${identity?.entryId?:asset}"))
  }else Image(ready.asImageBitmap(),contentDescription=description,contentScale=contentScale,modifier=modifier.then(bitmapModifier).testTag("thumbnail-ready-${identity?.entryId?:asset}"))
 }
 else Box(modifier.background(if(sticker)DiaryCanvas.copy(alpha=.5f)else DiaryCanvas),contentAlignment=Alignment.Center){
  if(failed)Column(horizontalAlignment=Alignment.CenterHorizontally){
   if(failureLabel!=null)Text(failureLabel,style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
   TextButton(onClick=::retryThumbnail,modifier=Modifier.heightIn(min=48.dp).testTag("thumbnail-retry-${identity?.entryId?:asset}")){Text("重试",style=MaterialTheme.typography.bodySmall)}
  }else CircularProgressIndicator(modifier=Modifier.size(18.dp).semantics{contentDescription=if(sticker)"表情加载中"else"照片加载中"},strokeWidth=1.8.dp,color=DiaryMeta)
 }
}

/** Display-only extraction; loading and ownership remain in EntryThumbnail. */
@Composable internal fun CompactThumbnailView(
 bitmap:android.graphics.Bitmap?,failed:Boolean,modifier:Modifier,description:String?,key:String,
 bitmapModifier:Modifier=Modifier,allowRetry:Boolean=true,onRetry:()->Unit,
){
 Box(modifier,contentAlignment=Alignment.Center){
  if(bitmap!=null)Image(bitmap.asImageBitmap(),contentDescription=description,contentScale=ContentScale.Crop,modifier=Modifier.fillMaxSize().padding(4.dp).clip(CircleShape).then(bitmapModifier).testTag("thumbnail-ready-$key"))
  else if(failed&&allowRetry)IconButton(onClick=onRetry,modifier=Modifier.fillMaxSize().testTag("thumbnail-retry-$key").semantics{contentDescription="${description?:"头像"}加载失败，点击重试"}){DiaryIcon("refresh",tint=DiarySecondary)}
  else if(failed)DiaryIcon("people",description="${description?:"头像"}暂未显示",tint=DiarySecondary)
  else CircularProgressIndicator(modifier=Modifier.size(16.dp).semantics{contentDescription="${description?:"头像"}读取中"},strokeWidth=1.5.dp,color=DiarySecondary)
 }
}
