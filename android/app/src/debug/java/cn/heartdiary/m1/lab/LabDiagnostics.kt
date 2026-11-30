package cn.heartdiary.m1.lab
import cn.heartdiary.m1.lab.ui.EntryDetail
import cn.heartdiary.m1.lab.ui.RecoveryDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.launch

@Composable
fun LabDiagnostics(engine:LabEngine){
 val ui by engine.state.collectAsState();val scope=rememberCoroutineScope()
 var feedback by remember(ui.accountKey,ui.stamp?.scopeNonce){mutableStateOf("")}
 Column(Modifier.fillMaxWidth().semantics{testTagsAsResourceId=true},verticalArrangement=Arrangement.spacedBy(12.dp)){
  if(ui.accountKey==null){
   var role by remember{mutableStateOf("peng")};var password by remember{mutableStateOf("")};var newDevice by remember{mutableStateOf(false)}
   Text("合成账号登录")
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){for(value in listOf("peng","ping","admin"))OutlinedButton(onClick={role=value},modifier=Modifier.testTag("role-$value")){Text(if(role==value)"✓ $value" else value)}}
   OutlinedTextField(value=password,onValueChange={password=it},label={Text("实验账号密码")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth().testTag("password"))
   Row{Checkbox(checked=newDevice,onCheckedChange={newDevice=it},modifier=Modifier.testTag("register-device"));Text("恢复或撤销后，明确登记新设备（保留本机内容）")}
   Button(onClick={val chosen=role;val secret=password;val register=newDevice;password="";scope.launch{try{if(!(if(register)engine.registerDevice(chosen,secret)else engine.login(chosen,secret)))feedback="登录未完成，本机内容保留"}catch(_:Exception){if(engine.state.value.accountKey==null)feedback="无法确认登录，请重试"}}},modifier=Modifier.testTag("login")){Text("登录")}
   Text(ui.message)
  }else{
   val stamp=ui.stamp
   Text("当前合成账号：${ui.accountKey}")
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
    OutlinedButton(onClick={val captured=stamp?:return@OutlinedButton;scope.launch{try{engine.createDraftStamped("",captured)}catch(_:Exception){if(engine.state.value.stamp?.scopeNonce==captured.scopeNonce)feedback="无法创建草稿，本机记录保留"}}},modifier=Modifier.testTag("new-draft")){Text("新建草稿")}
    OutlinedButton(onClick={val captured=stamp?:return@OutlinedButton;scope.launch{try{engine.logout(captured)}catch(_:Exception){/* same scope check protects the next UI */}}},modifier=Modifier.testTag("logout")){Text("退出")}
   }
   var showDrafts by remember(ui.accountKey,stamp?.scopeNonce){mutableStateOf(false)}
   var recovery by remember(ui.accountKey,stamp?.scopeNonce,ui.draftId,stamp?.mediaGeneration){mutableStateOf(false)}
   if(recovery&&stamp!=null)RecoveryDialog(engine,stamp){recovery=false}
   if(ui.draftId!=null)OutlinedButton(onClick={recovery=true},modifier=Modifier.testTag("recovery")){Text("历史 / 恢复 / 本机核对")}
   Box {
    OutlinedButton(onClick={showDrafts=true},modifier=Modifier.testTag("local-drafts")){Text("取回本机草稿（${ui.draftIds.size}）")}
    DropdownMenu(expanded=showDrafts,onDismissRequest={showDrafts=false}){
     ui.draftIds.forEachIndexed{index,id->DropdownMenuItem(text={Text("草稿 ${index+1}"+(if(id==ui.draftId)"（当前）" else ""))},onClick={showDrafts=false;val captured=stamp;if(captured!=null)scope.launch{engine.selectDraftStamped(captured,id)}},modifier=Modifier.testTag("draft-$id"))}
    }
   }
   if(ui.draftId!=null){
    if(stamp!=null){cn.heartdiary.m1.lab.ui.PhotoPicker(engine,stamp);EntryDetail(engine,stamp)}
    var text by remember(ui.accountKey,ui.draftId,stamp?.scopeNonce){mutableStateOf(ui.text)}
    var revision by remember(ui.accountKey,ui.draftId,stamp?.scopeNonce){mutableStateOf(ui.localRevision)}
    LaunchedEffect(ui.localRevision,ui.text){if(ui.localRevision>=revision){text=ui.text;revision=ui.localRevision}}
    OutlinedTextField(value=text,onValueChange={value->text=value;revision++;val captured=stamp?.copy(entityId=ui.draftId,draftRevision=revision);val rev=revision;if(captured!=null)scope.launch{try{engine.persistDraftStamped(captured,value,rev)}catch(_:Exception){if(engine.state.value.stamp?.scopeNonce==captured.scopeNonce)feedback="本次暂存未确认，请保留输入并重试"}}},label={Text("日记文字")},minLines=4,maxLines=8,modifier=Modifier.fillMaxWidth().testTag("editor-text"))
    Text(if(revision>ui.localRevision)"正在暂存本机" else ui.message,modifier=Modifier.testTag("save-state"))
    Button(enabled=revision==ui.localRevision&&stamp!=null,onClick={val captured=stamp?:return@Button;val id=ui.draftId?:return@Button;val rev=ui.localRevision;scope.launch{try{val op=engine.enqueueSnapshot(id,rev,captured);engine.enqueueWorker(op);if(!engine.reconcile(op)&&engine.state.value.stamp?.scopeNonce==captured.scopeNonce)feedback="实验服务端未确认，本机草稿保留"}catch(_:Exception){if(engine.state.value.stamp?.scopeNonce==captured.scopeNonce)feedback="提交未确认，可用原操作重试"}}},modifier=Modifier.testTag("submit")){Text("提交 / 重试原操作")}
   }
  }
  if(feedback.isNotEmpty())Text(feedback)
 }
}
