package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*

@Composable internal fun AccountSecurityPage(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val s by repo.security.state.collectAsState()
 val screen=repo.state.value.screen
 val showOwnPassword=ownPasswordRouteAvailable(p.scope.accountKey)&&s.targetRole==p.scope.accountKey&&s.ownPasswordAvailable
 val passwordPage=screen==Screen.PASSWORD_CHANGE&&showOwnPassword
 val displayScreen=if(screen==Screen.PASSWORD_CHANGE&&!passwordPage)Screen.ACCOUNT_SECURITY else screen
 val context=LocalContext.current
 val focus=LocalFocusManager.current
 val keyboard=LocalSoftwareKeyboardController.current
 var current by remember(p.nonce,s.targetRole){mutableStateOf("")}
 var fresh by remember(p.nonce,s.targetRole){mutableStateOf("")}
 var confirmation by remember(p.nonce,s.targetRole){mutableStateOf("")}
 var formEpoch by remember(p.nonce,s.targetRole){mutableIntStateOf(0)}
 var deviceAction by remember(p.nonce,s.targetRole){mutableStateOf<Pair<SecurityDevice,Boolean>?>(null)}
 val showPasswordForm=passwordPage
 fun clearSecrets(){current="";fresh="";confirmation="";formEpoch++}
 DisposableEffect(p.nonce,s.targetRole,context){
  val lifecycle=(context as? androidx.lifecycle.LifecycleOwner)?.lifecycle
  val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP){clearSecrets();deviceAction=null}}
  lifecycle?.addObserver(observer)
  onDispose{lifecycle?.removeObserver(observer);clearSecrets()}
 }
 LaunchedEffect(s.phase){if(s.phase in listOf("AUTH_REQUIRED","SUCCESS"))clearSecrets()}
 fun submitPassword(){
  if(s.busy||s.phase=="UNCERTAIN")return
  val proof=current;val newPassword=fresh;val confirmed=confirmation
  focus.clearFocus();keyboard?.hide()
  act{repo.security.changePassword(p,proof,newPassword,confirmed)}
 }
 Column(Modifier.fillMaxSize().imePadding().testTag("security-screen")){
  Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
   if(s.message.isNotBlank()&&(!showPasswordForm||s.errors.isEmpty()&&s.phase!="SENDING"))Text(s.message,color=if(s.phase in listOf("SUCCESS","SENDING"))DiarySecondary else MaterialTheme.colorScheme.error,modifier=Modifier.fillMaxWidth().testTag("security-message"),style=MaterialTheme.typography.bodyMedium)
   if(s.phase=="UNCERTAIN"){
    OutlinedButton(onClick={clearSecrets();act{repo.security.loginToCheck(p)}},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("security-login-check")){Text("重新登录")}
   }
   when(displayScreen){
    Screen.ACCOUNT_SECURITY->{
     Text("当前身份：${sitesFeatureRoleName(p.scope.accountKey)}",style=MaterialTheme.typography.bodyMedium)
     if(showOwnPassword){
      Text("修改密码后，所有设备需重新登录。",color=DiarySecondary,style=MaterialTheme.typography.bodySmall)
      Button(onClick={act{repo.go(p,Screen.PASSWORD_CHANGE)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("security-change-password")){Text("修改登录密码")}
     }
     OutlinedButton(onClick={act{repo.go(p,Screen.ACCOUNT_DEVICES,p.scope.accountKey)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("security-devices")){Text("查看登录设备")}
    }
    Screen.ACCOUNT_DEVICES->{
     SecurityDevices(repo,p,s,act){row,keep->deviceAction=row to keep}
    }
    else->Unit
   }
   if(showPasswordForm){
    Text("新密码为 8–256 个字符，区分大小写。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
    key(p.nonce,s.targetRole,formEpoch){
     PasswordEntry(current,{current=it},"当前登录密码","current",s.errors["currentPassword"],!s.busy&&s.phase!="UNCERTAIN",ImeAction.Next,{focus.moveFocus(FocusDirection.Down)})
     PasswordEntry(fresh,{fresh=it},"新密码","new",s.errors["newPassword"],!s.busy&&s.phase!="UNCERTAIN",ImeAction.Next,{focus.moveFocus(FocusDirection.Down)})
     PasswordEntry(confirmation,{confirmation=it},"再次输入新密码","confirm",s.errors["confirmPassword"],!s.busy&&s.phase!="UNCERTAIN",ImeAction.Done,{submitPassword()})
    }
    Button(enabled=!s.busy&&s.phase !in listOf("UNCERTAIN","SUCCESS"),onClick={submitPassword()},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("security-password-submit")){Text(if(s.busy)"正在保存…"else"保存新密码")}
   }
   Spacer(Modifier.height(16.dp))
  }
 }
 deviceAction?.let{(device,keep)->
  val role=checkNotNull(s.targetRole)
  val title=if(keep)"保留这台设备，并退出其他设备？"else"退出这台设备上的登录？"
  val resume=if(role==p.scope.accountKey&&s.ownPasswordAvailable)"仍可使用登录密码重新登录。"else"这不会解绑设备。绑定有效时，设备可重新验证身份。"
  val detail="账号：${sitesFeatureRoleName(role)}。设备：${securityDeviceLabel(device)}。"+(if(keep)"其他设备上的登录会失效。"else if(device.current)"这台设备会退出登录。"else"该设备上这个账号的登录会失效。")+"这不会删除草稿或照片。"+resume
  SecurityConfirmation(title,detail,if(keep)"退出其他设备"else"退出登录",onDismiss={deviceAction=null},onConfirm={deviceAction=null;act{if(keep)repo.security.revokeOthers(p,device.deviceId)else repo.security.revokeDevice(p,device.deviceId)}})
 }
}

@Composable private fun PasswordEntry(value:String,onValue:(String)->Unit,label:String,kind:String,error:String?,enabled:Boolean,imeAction:ImeAction=ImeAction.Default,onImeAction:()->Unit={}){
 var visible by remember{mutableStateOf(false)}
 val field=when(kind){"current"->"currentPassword";"new"->"newPassword";else->"confirmPassword"}
 OutlinedTextField(value,onValue,label={Text(label)},singleLine=true,enabled=enabled,isError=error!=null,shape=RoundedCornerShape(12.dp),
  visualTransformation=if(visible)VisualTransformation.None else PasswordVisualTransformation(),
  keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false,imeAction=imeAction),
  keyboardActions=KeyboardActions(onNext={onImeAction()},onDone={onImeAction()}),
  trailingIcon={IconButton(enabled=enabled,onClick={visible=!visible},modifier=Modifier.size(48.dp).testTag("security-toggle-$kind-password")){DiaryIcon("eye",if(visible)"隐藏$label"else"显示$label")}},
  supportingText=if(error!=null){{Text(error,modifier=Modifier.testTag("security-field-error-$field"))}}else null,
  modifier=Modifier.fillMaxWidth().testTag("security-$kind-password"))
}

@Composable private fun SecurityDevices(repo:DiaryScreenModel,p:PageStamp,s:SecurityState,act:PageAction,onAction:(SecurityDevice,Boolean)->Unit){
 val target=s.targetRole
 if(target==null){Text("正在加载设备列表…",modifier=Modifier.testTag("security-devices-loading"));return}
 if(target==p.scope.accountKey)Text("账号：${sitesFeatureRoleName(target)}",style=MaterialTheme.typography.bodyMedium,modifier=Modifier.testTag("security-device-target"))
 if(s.phase=="ERROR")OutlinedButton(enabled=!s.busy,onClick={act{repo.security.refresh(p)}},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("security-refresh")){Text("重新加载设备列表")}
 if(s.phase=="LOADING"){LinearProgressIndicator(Modifier.fillMaxWidth());Text("正在加载设备列表…",modifier=Modifier.testTag("security-devices-loading"))}
 if(s.phase=="ERROR"&&s.devices.isNotEmpty())Text("以下是上次加载的设备记录，仅供查看。",modifier=Modifier.testTag("security-devices-error"),color=DiarySecondary)
 if(s.phase=="READY"&&s.devices.isEmpty())Text("还没有已登录的设备",modifier=Modifier.testTag("security-devices-empty"))
 if(s.phase in listOf("READY","LOADING","ERROR")&&s.devices.isNotEmpty()){
  val own=target==p.scope.accountKey
  val current=s.devices.firstOrNull{it.current&&it.deviceId==s.currentDeviceId}
  if(own&&current!=null)Button(enabled=!s.busy&&s.phase=="READY",onClick={onAction(current,true)},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("security-revoke-others")){Text("保留这台设备，退出其他设备")}
  for(device in s.devices)Surface(color=DiaryPaper,shape=RoundedCornerShape(18.dp),border=BorderStroke(1.dp,DiarySageSoft),modifier=Modifier.fillMaxWidth().testTag("security-device-${device.deviceId}")){
   Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
    Text(securityDeviceLabel(device)+(if(device.current)" · 当前设备"else""),style=MaterialTheme.typography.titleMedium)
    Text("设备编号末 8 位：${device.deviceId.takeLast(8)}",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
    Text(when(device.status){"active"->"登录状态有效";"expired"->"登录已过期";else->"已退出登录"},modifier=Modifier.testTag("security-device-status-${device.deviceId}"))
    Text("有效登录会话：${device.activeSessionCount} 个",style=MaterialTheme.typography.bodySmall)
    Text("登记时间：${securityTime(device.registeredAt)}\n最近登录：${securityTime(device.loginAt)}\n最近活动：${securityTime(device.lastActiveAt)}",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
    if(device.activeSessionCount>0)OutlinedButton(enabled=!s.busy&&s.phase=="READY",onClick={onAction(device,false)},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("security-revoke-${device.deviceId}")){Text(if(device.current)"退出这台设备"else"退出此设备登录")}
    if(!own)OutlinedButton(enabled=!s.busy&&s.phase=="READY",onClick={onAction(device,true)},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("security-keep-${device.deviceId}")){Text("保留这台，退出其他设备")}
   }
  }
 }
}
private fun securityDeviceLabel(device:SecurityDevice)=device.name?:"名称未知的设备"
private fun securityTime(raw:String?):String=raw?.let{runCatching{java.time.Instant.parse(it).atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}.getOrNull()}?:"未知"
@Composable private fun SecurityConfirmation(title:String,detail:String,confirmLabel:String,onDismiss:()->Unit,onConfirm:()->Unit){
 AlertDialog(onDismissRequest=onDismiss,modifier=Modifier.imePadding().semantics{testTagsAsResourceId=true}.testTag("security-confirm-dialog"),title={Text(title)},text={Column(Modifier.verticalScroll(rememberScrollState())){Text(detail)}},confirmButton={TextButton(onClick=onConfirm,modifier=Modifier.heightIn(min=48.dp).testTag("security-confirm")){Text(confirmLabel)}},dismissButton={TextButton(onClick=onDismiss,modifier=Modifier.heightIn(min=48.dp).testTag("security-cancel")){Text("取消")}})
}
