package cn.heartdiary.m1.lab.ui
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.launch
import android.graphics.Rect
import cn.heartdiary.m1.lab.*
@Composable fun EntryDetail(engine:LabEngine,stamp:RequestStamp){
 val media=engine.media;val scope=rememberCoroutineScope();var photo by remember(stamp.accountKey,stamp.scopeNonce,stamp.entityId,stamp.draftRevision,stamp.mediaGeneration){mutableStateOf<PhotoDraft?>(null)};var feedback by remember(stamp.accountKey,stamp.scopeNonce,stamp.entityId){mutableStateOf("")};var opened by remember(stamp.accountKey,stamp.scopeNonce,stamp.entityId,stamp.draftRevision,stamp.mediaGeneration){mutableStateOf(false)}
 LaunchedEffect(stamp){try{val selected=media.photo(stamp);if(engine.isCurrentMedia(stamp))photo=selected}catch(error:kotlinx.coroutines.CancellationException){throw error}catch(_:Exception){if(engine.isCurrentMedia(stamp)){photo=null;feedback="本机图片引用无法打开，草稿已保留"}}}
 if(photo!=null){
  Button(onClick={val captured=stamp;scope.launch{try{val uploaded=media.upload(captured);if(engine.isCurrentMedia(captured)){photo=uploaded;feedback="原件已由实验服务端校验，可提交关联"}}catch(_:Exception){if(engine.isCurrentMedia(captured))feedback="上传未确认，本机原件保留；可重试"}}},modifier=Modifier.testTag("upload-image")){Text("上传 / 重试原件")}
  if(photo?.verified==true)OutlinedButton(onClick={opened=true},modifier=Modifier.testTag("view-image")){Text("预览 / 自动获取原件")}
  Text(if(photo?.verified==true)"实验服务端原件已校验"else"原件仅在本机，尚未确认上传")
 }
 if(feedback.isNotEmpty())Text(feedback)
 if(opened&&photo!=null){val captured=stamp;val selected=photo!!;var viewer by remember{mutableStateOf<OriginalViewer?>(null)};var zoom by remember{mutableStateOf<Rect?>(null)};var phase by remember{mutableStateOf("正在获取预览")};var original by remember{mutableStateOf<MediaCandidate?>(null)};val cancellation=remember{android.os.CancellationSignal()};val size=with(LocalDensity.current){512.toDp()}
  Dialog(onDismissRequest={opened=false},properties=DialogProperties(usePlatformDefaultWidth=false)){
   Surface{Column{Text(phase,modifier=Modifier.testTag("viewer-phase"));AndroidView(factory={c->OriginalViewer(c){engine.isCurrentMedia(it)}.also{it.onZoom={area->zoom=area};viewer=it}},modifier=Modifier.size(size).testTag("original-viewer"));if(original==null)OutlinedButton(onClick={cancellation.cancel()}){Text("取消原件下载")};OutlinedButton(onClick={opened=false}){Text("关闭")}}}
  }
  DisposableEffect(Unit){onDispose{cancellation.cancel();viewer?.clear()}}
  LaunchedEffect(viewer,zoom){val target=viewer?:return@LaunchedEffect;try{
   if(zoom==null)original=MediaDownloader(engine.media,engine::isCurrentMedia).load(captured,selected,target,cancellation,onPhase={phase=it})
   else{val held=original?:return@LaunchedEffect;val decoded=OriginalDecoder(media).decode(held,zoom);if(target.bind(decoded))phase="正在绘制原件细节"}
  }catch(error:kotlinx.coroutines.CancellationException){throw error}catch(_:Exception){if(engine.isCurrentMedia(captured))phase="原件获取未确认，可关闭后重试；本机草稿保留"}}
 }
}
