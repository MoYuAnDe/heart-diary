package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.R
import cn.heartdiary.m1.lab.auth.DeviceSessions
import cn.heartdiary.m1.lab.auth.DeviceAccessState
import cn.heartdiary.m1.lab.auth.DeviceAuthController
import cn.heartdiary.m1.lab.data.securityRoleName
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val pairingClock=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
private fun pollsBinding(state:DeviceAccessState)=state.phase in listOf("PENDING","UNBOUND")||state.phase=="REVOKED"&&state.pairing!=null

/** No role chooser. The administrator's server binding is the identity authority. */
@Composable internal fun DeviceAccessPage(sessions:DeviceSessions,controller:DeviceAuthController,onLegacyFallback:(()->Unit)?=null){
 val state by controller.state.collectAsState()
 val jobs=rememberCoroutineScope()
 var replace by remember{mutableStateOf(false)}
 val context=LocalContext.current
 val lifecycle=(context as? androidx.lifecycle.LifecycleOwner)?.lifecycle
 var foreground by remember(lifecycle){mutableStateOf(lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)==true)}
 val expiresAt=state.pairing?.expiresAt
 var pairingExpired by remember(expiresAt){mutableStateOf(expiresAt!=null&&expiresAt<=System.currentTimeMillis())}
 LaunchedEffect(expiresAt){
  if(expiresAt==null)return@LaunchedEffect
  delay((expiresAt-System.currentTimeMillis()).coerceAtLeast(0))
  pairingExpired=true
 }
 var pollingAttempts by remember(controller,expiresAt){mutableIntStateOf(0)}
 DisposableEffect(lifecycle){
  val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_START)foreground=true else if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP)foreground=false}
  lifecycle?.addObserver(observer);onDispose{lifecycle?.removeObserver(observer)}
 }
 // This page is mounted only without an active account. If an expired bearer
 // cleared the scope, prove the still-bound installation again without a password.
 LaunchedEffect(controller,sessions,foreground){
  if(!foreground)return@LaunchedEffect
  // MainActivity owns the first startup check. A bearer may expire during that
  // check; await its fenced completion, then make at most one automatic recovery.
  val settled=controller.state.first{it.phase !in listOf("IDLE","CHECKING")&&!it.busy}
  if(settled.phase in listOf("BOUND","STALE","OFFLINE"))controller.refresh(sessions)
 }
 LaunchedEffect(controller,sessions,foreground,expiresAt){
  if(!foreground)return@LaunchedEffect
  fun canPoll()=pollingAttempts<12||expiresAt!=null&&expiresAt>System.currentTimeMillis()
  controller.state.first{it.phase !in listOf("IDLE","CHECKING")}
  if(!pollsBinding(controller.state.value))return@LaunchedEffect
  while(canPoll()){
   delay(5000)
   if(!canPoll()||!pollsBinding(controller.state.value))return@LaunchedEffect
   pollingAttempts++
   controller.refresh(sessions)
  }
 }
 val clipboard=LocalClipboardManager.current
 var copied by remember{mutableStateOf(false)}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp).testTag("device-access-screen"),verticalArrangement=Arrangement.spacedBy(16.dp),horizontalAlignment=Alignment.CenterHorizontally){
  Spacer(Modifier.height(16.dp))
  Image(painterResource(R.drawable.diary_logo),"心动日记",Modifier.size(72.dp))
  Text("心动日记",style=MaterialTheme.typography.headlineMedium)
  Text(when(state.phase){
   "IDLE","CHECKING"->"正在确认设备身份…"
   "PENDING"->"等待管理员绑定"
   "UNBOUND"->"这台设备已解绑"
   "REVOKED"->"这台设备的授权已撤销"
   "BOUND"->state.role?.let{"已绑定：${securityRoleName(it)}"}?:"设备已绑定"
   "KEY_LOST"->"这台设备需要重新登记"
   "UNSUPPORTED"->"当前服务暂不支持设备绑定"
   else->"暂时无法确认设备身份"
  },style=MaterialTheme.typography.titleLarge,textAlign=TextAlign.Center,modifier=Modifier.testTag("device-access-title"))
  val pairing=state.pairing
  val waiting=state.phase in listOf("PENDING","UNBOUND","REVOKED")
  if(waiting&&pairing!=null&&!pairingExpired){
   Text("把设备编号和配对码发给管理员",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary,textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth().testTag("device-access-status"))
  }
  val hasPairingCode=(waiting||state.phase=="CHECKING")&&pairing!=null
  if(state.registrationNumber.isNotBlank()||hasPairingCode){
   Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),color=DiaryPaper,border=BorderStroke(1.dp,DiaryLine)){
    Column(Modifier.fillMaxWidth().padding(20.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)){
     if(state.registrationNumber.isNotBlank()){
      Text(if(state.phase=="KEY_LOST")"原设备编号"else"设备编号",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
      SelectionContainer{Text(state.registrationNumber,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.titleLarge,modifier=Modifier.testTag("device-registration-number"))}
     }
     if(hasPairingCode&&pairing!=null){
      if(state.registrationNumber.isNotBlank())HorizontalDivider(color=DiaryDivider)
      if(pairingExpired)Text("配对码已过期",color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("device-pairing-expired"))
      else {
       Text("配对码",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
       SelectionContainer{Text(pairing.value,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.titleLarge,modifier=Modifier.testTag("device-pairing-code"))}
       Text("有效至 ${pairingClock.format(Instant.ofEpochMilli(pairing.expiresAt))}",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
      }
     }
     val copyPayload=buildList{
      if(state.registrationNumber.isNotBlank())add("设备编号：${state.registrationNumber}")
      if(hasPairingCode&&pairing!=null&&!pairingExpired)add("配对码：${pairing.value}")
     }.joinToString("\n")
     if(copyPayload.isNotBlank()){
      TextButton(onClick={clipboard.setText(AnnotatedString(copyPayload));copied=true},modifier=Modifier.heightIn(min=44.dp)){
       Text(if(copied)"已复制"else"复制信息")
      }
     }
    }
   }
  }else if(state.busy)CircularProgressIndicator(Modifier.size(32.dp))
  val hint=when(state.phase){
   "PENDING","UNBOUND"->if(pairing==null)"暂未取得配对码。"else""
   "REVOKED"->if(pairing==null)"请联系管理员。"else""
   "UNSUPPORTED"->"请联系管理员处理。"
   "ERROR","STALE","OFFLINE","KEY_LOST"->state.message
   else->""
  }
  if(hint.isNotBlank())Text(hint,style=MaterialTheme.typography.bodyMedium,color=DiarySecondary,textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth().testTag("device-access-status"))
  if(waiting||state.phase=="CHECKING"){
   if(waiting&&(pairing==null||pairingExpired))Button(enabled=!state.busy,onClick={copied=false;jobs.launch{controller.refresh(sessions,refreshPairing=true)}},
    shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("device-pairing-refresh")){Text(if(pairing==null)"获取配对码"else"获取新配对码")}
   TextButton(enabled=!state.busy,onClick={jobs.launch{controller.refresh(sessions)}},
    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("device-access-check")){Text("检查绑定状态")}
  }else if(state.phase=="KEY_LOST")Button(onClick={replace=true},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("device-replace-key")){Text("重新登记这台设备")}
  else Button(enabled=!state.busy,onClick={jobs.launch{controller.refresh(sessions)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("device-access-check")){Text("检查绑定状态")}
  if(state.phase=="UNSUPPORTED"&&onLegacyFallback!=null)OutlinedButton(enabled=!state.busy,onClick=onLegacyFallback,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("device-access-legacy")){Text("使用账号密码登录")}
 }
 if(replace&&state.phase=="KEY_LOST")AlertDialog(onDismissRequest={replace=false},title={Text("重新登记这台设备？")},
  text={Text("重新登记会生成新的设备编号。请让管理员先撤销旧授权，再绑定新编号。此操作不会删除这台设备上的记录，也不会关闭应用锁。")},
  confirmButton={TextButton(onClick={replace=false;jobs.launch{controller.replaceMissingKey(sessions)}}){Text("重新登记")}},
  dismissButton={TextButton(onClick={replace=false}){Text("取消")}})
}
