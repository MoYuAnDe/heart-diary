package cn.heartdiary.m1.lab.ui
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.launch

@Composable fun RecoveryDialog(engine:LabEngine,stamp:RequestStamp,onClose:()->Unit){
 val scope=rememberCoroutineScope();var remote by remember{mutableStateOf<RecoveryView?>(null)};var feedback by remember{mutableStateOf("正在读取实验服务端")};var busy by remember{mutableStateOf(false)};var pending by remember{mutableStateOf<RecoveryCommand?>(null)};var review by remember{mutableStateOf<DraftReview?>(null)}
 suspend fun reload(){val value=engine.readRecovery(stamp);if(engine.isCurrentMedia(stamp)){remote=value;feedback="已读取实验服务端版本 ${value.revision}；本机草稿独立保留"}}
 suspend fun send(command:RecoveryCommand){busy=true;try{if(engine.executeRemoteChange(command)&&engine.isCurrentMedia(stamp)){pending=null;reload()}}catch(error:kotlinx.coroutines.CancellationException){throw error}catch(_:Exception){if(engine.isCurrentMedia(stamp))feedback="恢复操作未确认；请重试相同操作，或关闭后重新核对"}finally{busy=false}}
 LaunchedEffect(stamp){try{reload()}catch(error:kotlinx.coroutines.CancellationException){throw error}catch(_:Exception){if(engine.isCurrentMedia(stamp))feedback="服务端读取未确认；仍可核对本机草稿"}}
 if(!engine.isCurrentMedia(stamp)){LaunchedEffect(Unit){onClose()};return}
 Dialog(onDismissRequest=onClose){Surface{Column(Modifier.semantics{testTagsAsResourceId=true}.padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
  Text("历史 / 回收站 / 本机核对");Text(feedback,modifier=Modifier.testTag("recovery-state"));remote?.let{value->
   value.remoteText?.let{Text("实验服务端：$it")};Text(if(value.deleted)"此条在实验服务端回收站"else"此条在实验服务端当前列表")
   if(pending==null){
    if(!value.deleted&&value.ownerRole==stamp.accountKey)OutlinedButton(enabled=!busy,onClick={scope.launch{try{val c=engine.prepareRemoteChange(stamp,value,true);pending=c;send(c)}catch(_:Exception){if(engine.isCurrentMedia(stamp))feedback="删除未确认，请重新核对"}}},modifier=Modifier.testTag("delete-entry")){Text("将本条移入回收站")}
    if(value.deleted)OutlinedButton(enabled=!busy,onClick={scope.launch{try{val c=engine.prepareRemoteChange(stamp,value,false);pending=c;send(c)}catch(_:Exception){if(engine.isCurrentMedia(stamp))feedback="恢复未确认，请重新核对"}}},modifier=Modifier.testTag("restore-entry")){Text("恢复本条")}
    for(i in 0 until value.history.length()){val h=value.history.getJSONObject(i);if(!h.getJSONObject("snapshot").getBoolean("deleted"))OutlinedButton(enabled=!busy,onClick={scope.launch{try{val c=engine.prepareRemoteChange(stamp,value,false,h.getString("historyId"));pending=c;send(c)}catch(_:Exception){if(engine.isCurrentMedia(stamp))feedback="历史恢复未确认，请重新核对"}}},modifier=Modifier.testTag(if(i==0)"history-first"else"history-$i")){Text("恢复历史版本 ${h.getLong("fromRevision")}")}}
   }
  }
  pending?.let{command->Button(enabled=!busy,onClick={scope.launch{send(command)}},modifier=Modifier.testTag("recovery-retry")){Text("重试相同恢复操作")}}
  OutlinedButton(enabled=!busy,onClick={scope.launch{try{val value=engine.reviewOldDraft(stamp);if(engine.isCurrentMedia(stamp))review=value}catch(_:Exception){if(engine.isCurrentMedia(stamp))feedback="本机核对未完成，草稿保留"}}},modifier=Modifier.testTag("review-local")){Text("核对本机旧草稿")}
  review?.let{value->Text("本机：${value.text}");value.original?.let{Text("原件 ${it.bytes} 字节；内容 SHA-256 ${it.sha256}")};Text("确认后创建新草稿；旧原件和旧队列保留。随后需另行上传、提交。")
   Row{TextButton(onClick={review=null},modifier=Modifier.testTag("review-cancel")){Text("取消")};Button(enabled=!busy,onClick={scope.launch{busy=true;try{if(engine.confirmOldDraft(value,true)!=null)onClose()}catch(_:Exception){if(engine.isCurrentMedia(stamp))feedback="确认未完成，旧草稿保留"}finally{busy=false}}},modifier=Modifier.testTag("review-confirm")){Text("确认另建草稿")}}
  }
  OutlinedButton(onClick=onClose,modifier=Modifier.testTag("recovery-close")){Text("关闭")}
 }}}
}
