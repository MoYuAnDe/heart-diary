package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.R
import kotlinx.coroutines.*

@Composable internal fun LoginPage(engine:LabEngine,jobs:CoroutineScope){
 val ui by engine.state.collectAsState();val context=androidx.compose.ui.platform.LocalContext.current
 val imeOpen=WindowInsets.ime.getBottom(LocalDensity.current)>0;val keyboard=LocalSoftwareKeyboardController.current;val focus=LocalFocusManager.current
 var role by remember{mutableStateOf("peng")};var password by remember(role){mutableStateOf("")};var visible by remember(role){mutableStateOf(false)}
 var approvedDevice by remember(role){mutableStateOf(false)};var busy by remember{mutableStateOf(false)};var help by remember{mutableStateOf(false)};var confirmDevice by remember{mutableStateOf(false)};var status by remember(role){mutableStateOf("")}
 DisposableEffect(context,role){val lifecycle=(context as? androidx.lifecycle.LifecycleOwner)?.lifecycle;val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP){password="";visible=false}};lifecycle?.addObserver(observer);onDispose{lifecycle?.removeObserver(observer);password="";visible=false}}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=28.dp),horizontalAlignment=Alignment.CenterHorizontally){
  if(imeOpen){Row(Modifier.fillMaxWidth().heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){Image(painterResource(R.drawable.diary_logo),"双页心动",Modifier.size(40.dp));Text("心动日记",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge);IconButton(onClick={focus.clearFocus();keyboard?.hide()},modifier=Modifier.size(48.dp).testTag("hide-keyboard")){DiaryIcon("keyboard","收起键盘")}}}else{
   Spacer(Modifier.height(28.dp));Image(painterResource(R.drawable.diary_logo),"心动日记 · 双页心动",Modifier.size(100.dp));Text("心动日记",style=MaterialTheme.typography.headlineLarge);Text("BETWEEN US",style=MaterialTheme.typography.labelSmall,color=DiarySecondary);Spacer(Modifier.height(12.dp));Text("留下一点关于彼此的记忆。",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
  }
  Spacer(Modifier.height(if(imeOpen)12.dp else 30.dp));Text("选择账号",Modifier.fillMaxWidth().testTag("login-kind"),style=MaterialTheme.typography.bodySmall)
  Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=20.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
   for(id in listOf("peng","ping"))OutlinedButton(enabled=!busy,onClick={role=id},shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),modifier=Modifier.weight(1f).heightIn(min=52.dp).testTag("role-$id"),colors=ButtonDefaults.outlinedButtonColors(containerColor=if(role==id)DiarySageSoft else DiaryPaper,contentColor=if(role==id)DiarySage else DiarySecondary),contentPadding=PaddingValues(horizontal=8.dp,vertical=12.dp)){Text(roleName(id),maxLines=2)}
  }
  val passwordLabel="账号密码"
  fun submitLogin(){
   if(busy||password.isEmpty())return
   val chosen=role;val secret=password;val register=approvedDevice;busy=true;status="";focus.clearFocus();keyboard?.hide()
   jobs.launch{
    try{
     if(!register&&!engine.hasLocalAccount(chosen)){confirmDevice=true;return@launch}
     val accepted=if(register)engine.registerDevice(chosen,secret)else engine.login(chosen,secret)
     if(accepted){password="";visible=false}
     else status="登录失败，请检查密码是否正确。"
    }catch(e:CancellationException){throw e}catch(_:Exception){status="暂时无法完成登录，请重试。"}finally{approvedDevice=false;busy=false}
   }
  }
  OutlinedTextField(password,{password=it},singleLine=true,maxLines=1,enabled=!busy,shape=androidx.compose.foundation.shape.RoundedCornerShape(12.dp),label={Text(passwordLabel)},visualTransformation=if(visible)VisualTransformation.None else PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false,imeAction=ImeAction.Done),keyboardActions=KeyboardActions(onDone={submitLogin()}),trailingIcon={IconButton(enabled=!busy,onClick={visible=!visible},modifier=Modifier.size(48.dp).testTag("password-visibility")){DiaryIcon("eye",if(visible)"隐藏$passwordLabel"else"显示$passwordLabel")}},modifier=Modifier.fillMaxWidth().testTag("password"))
  if(!busy&&status.isBlank()&&ui.message !in listOf("未登录","正在登录")&&ui.message.isNotBlank())Text(ui.message,modifier=Modifier.fillMaxWidth().padding(top=12.dp).testTag("login-session-message"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
  if(!busy&&status.isNotBlank())Text(status,modifier=Modifier.fillMaxWidth().padding(top=12.dp).testTag("login-feedback"),style=MaterialTheme.typography.bodySmall,color=if(approvedDevice)DiarySecondary else MaterialTheme.colorScheme.error)
  Button(enabled=!busy&&password.isNotEmpty(),shape=androidx.compose.foundation.shape.RoundedCornerShape(14.dp),onClick={submitLogin()},modifier=Modifier.fillMaxWidth().padding(top=20.dp).heightIn(min=52.dp).testTag("login")){Text(if(busy)"正在登录…"else if(approvedDevice)"确认并登录"else"登录")}
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){TextButton(enabled=!busy,onClick={help=true},modifier=Modifier.heightIn(min=48.dp).testTag("login-help")){Text("登录帮助",style=MaterialTheme.typography.bodySmall)}}
  Spacer(Modifier.height(30.dp));Text("把平常的日子，慢慢记下来。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary);Spacer(Modifier.height(24.dp))
 }
 if(help)AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true},onDismissRequest={help=false},title={Text("登录帮助")},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){Text("请核对账号、密码和网络连接。");Text("首次使用或需要重新确认设备时，可选择下方入口。")}},confirmButton={TextButton(onClick={help=false;confirmDevice=true},modifier=Modifier.heightIn(min=48.dp).testTag("device-reconfirm")){Text("重新确认设备")}},dismissButton={TextButton(onClick={help=false},modifier=Modifier.heightIn(min=48.dp)){Text("关闭")}})
 if(confirmDevice)AlertDialog(onDismissRequest={confirmDevice=false;approvedDevice=false},modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("device-confirm-dialog"),title={Text("确认这台设备？")},text={Text("确认后即可使用密码登录，本机已有的草稿和照片不会被删除。")},confirmButton={TextButton(onClick={confirmDevice=false;approvedDevice=true;status="请点击“确认并登录”继续。"},modifier=Modifier.heightIn(min=48.dp).testTag("device-confirm")){Text("确认设备")}},dismissButton={TextButton(onClick={confirmDevice=false;approvedDevice=false},modifier=Modifier.heightIn(min=48.dp).testTag("device-confirm-cancel")){Text("取消")}})
}
