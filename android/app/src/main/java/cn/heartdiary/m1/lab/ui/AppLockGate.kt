package cn.heartdiary.m1.lab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.auth.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Host only after a server-confirmed device binding. No account selection or account password. */
@Composable internal fun AppLockGate(store:AppLockStore,onAdminRecovery:suspend()->Boolean,onUnlocked:()->Unit,verifyingSettings:Boolean=false,onCancelSettings:(()->Unit)?=null){
 val state by store.state.collectAsState();val scope=rememberCoroutineScope()
 var pin by remember(store,state.generation,state.method){mutableStateOf("")}
 var reset by remember(store,state.generation){mutableIntStateOf(0)}
 var shortPattern by remember(store,state.generation){mutableStateOf(false)}
 var actionPending by remember(store){mutableStateOf(false)}
 var settingUpAfterReset by remember(store){mutableStateOf(false)}
 val ready by rememberUpdatedState(onUnlocked)
 LaunchedEffect(store){store.refresh()}
 LaunchedEffect(state.phase,state.generation){if(!verifyingSettings&&state.allowsContent&&!state.working&&store.state.value.allowsContent&&store.state.value.generation==state.generation)ready()}
 LaunchedEffect(store,state.retryAfterMillis>0,state.generation){while(store.state.value.retryAfterMillis>0){delay(1000);store.refresh()}}
 BackHandler(enabled=!state.allowsContent||verifyingSettings){
  if(verifyingSettings&&onCancelSettings!=null&&!actionPending&&!state.working)onCancelSettings()
 }
 DisposableEffect(store,state.generation){onDispose{pin=""}}
 val activePhase=if(verifyingSettings&&state.phase==AppLockPhase.UNLOCKED)AppLockPhase.LOCKED else state.phase
 fun canVerify():Boolean {
  val current=store.state.value
  val phaseOk=if(verifyingSettings)current.phase==AppLockPhase.UNLOCKED||current.phase==AppLockPhase.LOCKED else current.phase==AppLockPhase.LOCKED
  return !actionPending&&!current.working&&phaseOk&&current.generation==state.generation&&current.retryAfterMillis==0L
 }
 fun verify(secret:String){
  if(!canVerify())return
  // Claim the input synchronously, before another pointer or IME event can
  // submit it. Enter the store now so it captures this lock generation.
  actionPending=true;pin="";reset++;shortPattern=false
  scope.launch(start=CoroutineStart.UNDISPATCHED){
   try{
    val ok=if(verifyingSettings&&store.state.value.phase==AppLockPhase.UNLOCKED)store.verifyCurrent(secret.toCharArray())
    else store.unlock(secret.toCharArray())
    if(ok&&verifyingSettings)ready()
   }finally{actionPending=false}
  }
 }
 if(state.phase==AppLockPhase.FIRST_SETUP){AppLockSettings(store,firstSetup=true,settingUpAfterReset=settingUpAfterReset,onDone={});return}
 Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=28.dp,vertical=32.dp).testTag("app-lock-gate"),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(16.dp,Alignment.CenterVertically)){
  Surface(color=DiaryRoseSoft,shape=CircleShape,modifier=Modifier.size(56.dp)){
   Box(contentAlignment=Alignment.Center){DiaryIcon("lock",tint=DiaryRose,size=24.dp)}
  }
  Text(if(verifyingSettings)"验证当前应用锁"else"解锁心动日记",style=MaterialTheme.typography.headlineSmall,modifier=Modifier.testTag("app-lock-title"))
  when(activePhase){
   AppLockPhase.LOADING->{CircularProgressIndicator(color=DiaryRose);Text("正在准备应用锁…",color=DiarySecondary)}
   AppLockPhase.RECOVERY_REQUIRED->Unit
   AppLockPhase.LOCKED->{
    val enabled=!actionPending&&!state.working&&state.retryAfterMillis==0L
    if(state.method==AppLockMethod.PIN){
     PinDotsIndicator(pin.length)
     AppLockPinField(pin,{if(canVerify()){pin=it;if(it.length==6)verify(it)}},"六位数字密码","app-lock-pin",enabled,imeAction=ImeAction.Done)
    }else {
     Text("请绘制解锁图案（至少 4 个点）",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
     AppLockPatternPad(reset,enabled,verifyOnRelease=true){path->
      if(canVerify()){
       if(path.size>=4)verify(path.joinToString(""))
       else if(path.isNotEmpty()){shortPattern=true;reset++}
      }
     }
    }
    if(actionPending||state.working)LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=4.dp))
    if(state.retryAfterMillis>0)Text("请在 ${(state.retryAfterMillis+999)/1000} 秒后再试",color=MaterialTheme.colorScheme.error,modifier=Modifier.testTag("app-lock-cooldown").semantics{liveRegion=LiveRegionMode.Polite})
   }
   else->Text("正在进入…",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
  }
  val message=if(shortPattern)"请连接至少 4 个不同的点"else state.message
  if(message.isNotBlank())Text(message,color=if(shortPattern||state.failures>0||state.phase==AppLockPhase.RECOVERY_REQUIRED)MaterialTheme.colorScheme.error else DiarySecondary,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.testTag("app-lock-status").semantics{liveRegion=LiveRegionMode.Polite})
  if(verifyingSettings&&onCancelSettings!=null){
   TextButton(onClick=onCancelSettings,enabled=!actionPending&&!state.working,modifier=Modifier.heightIn(min=48.dp).testTag("app-lock-cancel")){Text("取消")}
  }
  if(activePhase in listOf(AppLockPhase.LOCKED,AppLockPhase.RECOVERY_REQUIRED)){
   Spacer(Modifier.height(8.dp))
   Text("忘记密码或图案？可通过设备绑定重置。",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
   TextButton(onClick={
    val current=store.state.value
    if(!actionPending&&!current.working&&current.generation==state.generation&&activePhase in listOf(AppLockPhase.LOCKED,AppLockPhase.RECOVERY_REQUIRED)){
     actionPending=true;pin="";reset++;shortPattern=false
     scope.launch(start=CoroutineStart.UNDISPATCHED){try{if(store.recover(onAdminRecovery))settingUpAfterReset=true}finally{actionPending=false}}
    }
   },enabled=!actionPending&&!state.working,modifier=Modifier.heightIn(min=48.dp).testTag("app-lock-recovery")){Text("重置应用锁")}
  }
 }
}

@Composable private fun PinDotsIndicator(filled:Int){
 Row(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
  repeat(6){index->
   val active=index<filled
   Box(Modifier.size(12.dp).background(if(active)DiaryRose else DiaryWhite,CircleShape).border(1.5.dp,if(active)DiaryRose else DiaryInputBorder,CircleShape))
  }
 }
}

/** Later settings reuse the same encrypted installation policy; changing a configured lock needs an open gate. */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun AppLockSettings(store:AppLockStore,firstSetup:Boolean=false,settingUpAfterReset:Boolean=false,onDone:()->Unit){
 val state by store.state.collectAsState();val scope=rememberCoroutineScope()
 var method by remember(store,state.generation,state.method){mutableStateOf(state.method?:AppLockMethod.PIN)}
 var pin by remember(store,state.generation,method){mutableStateOf("")}
 var confirmation by remember(store,state.generation,method){mutableStateOf("")}
 var firstPattern by remember(store,state.generation,method){mutableStateOf<List<Int>?>(null)}
 var currentPattern by remember(store,state.generation,method){mutableStateOf(emptyList<Int>())}
 var reset by remember(store,state.generation,method){mutableIntStateOf(0)}
 var message by remember(store,state.generation,method){mutableStateOf("")}
 var confirmDisable by remember(store,state.generation){mutableStateOf(false)}
 var setupDelay by remember(store,state.generation){mutableStateOf(AppLockDelay.FIVE_MINUTES)}
 LaunchedEffect(store){store.refresh()}
 DisposableEffect(store,state.generation,method){onDispose{pin="";confirmation="";firstPattern=null;currentPattern=emptyList()}}
 val initial=firstSetup||state.phase==AppLockPhase.FIRST_SETUP
 val editable=!state.working&&state.phase in listOf(AppLockPhase.FIRST_SETUP,AppLockPhase.SKIPPED,AppLockPhase.UNLOCKED)
 Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=16.dp).semantics{testTagsAsResourceId=true}.testTag("app-lock-settings"),verticalArrangement=Arrangement.spacedBy(14.dp)){
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
   if(!initial)IconButton(onClick=onDone,enabled=!state.working,modifier=Modifier.size(48.dp).testTag("app-lock-settings-back")){DiaryIcon("back","返回")}
   Column(Modifier.weight(1f)){
    Text(when{state.method!=null->"修改应用锁";settingUpAfterReset->"重新设置应用锁";else->"设置应用锁"},style=MaterialTheme.typography.headlineSmall,modifier=Modifier.testTag("app-lock-settings-title"))
    Text("仅在这台手机上保护应用内容",style=MaterialTheme.typography.bodySmall,color=DiaryMeta)
   }
  }
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
   for(choice in AppLockMethod.values())FilterChip(selected=method==choice,onClick={method=choice},enabled=editable,label={Text(if(choice==AppLockMethod.PIN)"六位数字密码"else"图案解锁")},modifier=Modifier.heightIn(min=48.dp).testTag("app-lock-method-${choice.name.lowercase()}"))
  }
  val delay=if(state.method==null)setupDelay else state.autoLockDelay
  Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
   Text("离开后自动锁定",style=MaterialTheme.typography.bodyMedium)
   FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
     AppLockDelay.entries.forEach{choice->
      FilterChip(selected=delay==choice,enabled=editable,label={Text(choice.label())},
       modifier=Modifier.heightIn(min=48.dp).testTag("app-lock-delay-${choice.name.lowercase()}"),onClick={
       if(state.method==null)setupDelay=choice else scope.launch{store.setAutoLockDelay(choice)}
      })
     }
   }
  }
  if(method==AppLockMethod.PIN){
   AppLockPinField(pin,{pin=it;message=""},"六位数字密码","app-lock-setup-pin",editable,imeAction=ImeAction.Next)
   AppLockPinField(confirmation,{confirmation=it;message=""},"再次输入密码","app-lock-confirm-pin",editable,imeAction=ImeAction.Done)
  }else{
   Text(if(firstPattern==null)"连接至少 4 个不同的点"else"请再次绘制相同图案",style=MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("app-lock-pattern-step"))
   AppLockPatternPad(reset,editable){currentPattern=it;message=""}
   if(firstPattern!=null||currentPattern.isNotEmpty())TextButton(onClick={firstPattern=null;currentPattern=emptyList();reset++;message=""},enabled=editable,modifier=Modifier.heightIn(min=48.dp).testTag("app-lock-pattern-restart")){Text("重新绘制图案")}
  }
  if(message.isNotBlank())Text(message,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall,modifier=Modifier.testTag("app-lock-setup-error").semantics{liveRegion=LiveRegionMode.Polite})
  if(state.message.isNotBlank())Text(state.message,color=DiarySecondary,style=MaterialTheme.typography.bodySmall,modifier=Modifier.testTag("app-lock-setup-status"))
  if(state.phase==AppLockPhase.LOCKED)Text("请先解锁，再修改应用锁。",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
  Button(onClick={
   if(method==AppLockMethod.PATTERN&&firstPattern==null){firstPattern=currentPattern;currentPattern=emptyList();reset++;return@Button}
   val matches=if(method==AppLockMethod.PIN)pin==confirmation else firstPattern==currentPattern
   if(!matches){message=if(method==AppLockMethod.PIN)"两次输入的密码不一致，请重新输入。"else"两次图案不一致，请重新绘制。";confirmation="";currentPattern=emptyList();reset++;return@Button}
   val selected=method;val secret=if(selected==AppLockMethod.PIN)pin else currentPattern.joinToString("")
   pin="";confirmation="";firstPattern=null;currentPattern=emptyList();reset++
   scope.launch{if(store.configure(selected,secret.toCharArray(),setupDelay.takeIf{state.method==null}))onDone()}
  },enabled=editable&&if(method==AppLockMethod.PIN)pin.length==6&&confirmation.length==6 else currentPattern.size>=4,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("app-lock-enable")){Text(if(state.working)"保存中…"else if(method==AppLockMethod.PATTERN&&firstPattern==null)"下一步"else if(state.method!=null)"保存设置"else"启用应用锁")}
  if(initial)OutlinedButton(onClick={scope.launch{if(store.skipInitialSetup())onDone()}},enabled=editable,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("app-lock-skip")){Text("暂不设置")}
  else if(state.phase==AppLockPhase.UNLOCKED){
   TextButton(onClick={confirmDisable=true},enabled=!state.working,colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("app-lock-disable")){Text("关闭应用锁")}
  }
 }
 if(confirmDisable)AlertDialog(
  onDismissRequest={confirmDisable=false},
  title={Text("关闭应用锁？")},
  text={Text("关闭后，打开应用将不再需要验证密码或图案。")},
  confirmButton={TextButton(onClick={confirmDisable=false;scope.launch{if(store.disable())onDone()}},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),modifier=Modifier.heightIn(min=48.dp).testTag("app-lock-disable-confirm")){Text("确认关闭")}},
  dismissButton={TextButton(onClick={confirmDisable=false},modifier=Modifier.heightIn(min=48.dp)){Text("取消")}},
 )
}

private fun AppLockDelay.label()=when(this){
 AppLockDelay.IMMEDIATE->"立即"
 AppLockDelay.ONE_MINUTE->"1 分钟"
 AppLockDelay.FIVE_MINUTES->"5 分钟"
 AppLockDelay.FIFTEEN_MINUTES->"15 分钟"
}

@Composable private fun AppLockPinField(value:String,onChange:(String)->Unit,label:String,tag:String,enabled:Boolean,imeAction:ImeAction=ImeAction.Done){
 OutlinedTextField(value,{input->onChange(input.filter{it in '0'..'9'}.take(6))},enabled=enabled,label={Text(label)},singleLine=true,shape=RoundedCornerShape(12.dp),visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword,imeAction=imeAction),keyboardActions=KeyboardActions(),modifier=Modifier.fillMaxWidth().testTag(tag))
}

/** Both touch-drag and individually accessible point actions feed the same canonical path. */
@Composable private fun AppLockPatternPad(reset:Int,enabled:Boolean,verifyOnRelease:Boolean=false,onChanged:(List<Int>)->Unit){
 var size by remember{mutableStateOf(IntSize.Zero)}
 var nodes by remember(reset,enabled){mutableStateOf(emptyList<Int>())}
 var pointer by remember(reset,enabled){mutableStateOf<Offset?>(null)}
 val callback by rememberUpdatedState(onChanged)
 val line=DiarySage;val dot=DiarySecondary
 fun center(node:Int)=Offset(size.width*(node%3+.5f)/3f,size.height*(node/3+.5f)/3f)
 Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
 Box(Modifier.widthIn(max=300.dp).fillMaxWidth().aspectRatio(1f).onSizeChanged{size=it}.testTag("app-lock-pattern").pointerInput(reset,enabled,size){
  if(!enabled)return@pointerInput
  awaitEachGesture{
   val down=awaitFirstDown(requireUnconsumed=false);var path=emptyList<Int>();var canceled=false
   fun hit(position:Offset){
    val radius=minOf(size.width,size.height)/9f
    val nearest=(0..8).firstOrNull{(position-center(it)).getDistance()<=radius}
    if(nearest!=null){path=appLockPatternAppend(path,nearest);nodes=path}
   }
   nodes=emptyList();pointer=down.position;hit(down.position);down.consume()
   while(true){
    val event=awaitPointerEvent();val change=event.changes.firstOrNull{it.id==down.id}
    // Compose delivers Android ACTION_CANCEL as an already-consumed up.
    // Never treat it, another pointer, or a stolen gesture as completion.
    if(change==null||change.isConsumed||event.changes.any{it.id!=down.id&&it.pressed}){canceled=true;break}
    pointer=change.position;hit(change.position);change.consume()
    if(!change.pressed)break
   }
   pointer=null
   if(canceled){nodes=emptyList();if(!verifyOnRelease)callback(emptyList())}else callback(path)
  }
 }){
  Canvas(Modifier.matchParentSize()){
   for(pair in nodes.zipWithNext())drawLine(line,center(pair.first),center(pair.second),strokeWidth=3.dp.toPx())
   if(nodes.isNotEmpty()&&pointer!=null)drawLine(line,center(nodes.last()),checkNotNull(pointer),strokeWidth=3.dp.toPx())
   for(node in 0..8){
    if(node in nodes)drawCircle(DiarySageSoft,radius=20.dp.toPx(),center=center(node))
    drawCircle(if(node in nodes)line else dot.copy(alpha=.35f),radius=10.dp.toPx(),center=center(node))
    if(node in nodes)drawCircle(DiaryPaper,radius=4.dp.toPx(),center=center(node))
   }
  }
  Column(Modifier.fillMaxSize()){
   for(row in 0..2)Row(Modifier.weight(1f).fillMaxWidth()){
    for(col in 0..2){val node=row*3+col
     Box(Modifier.weight(1f).fillMaxHeight().testTag("app-lock-pattern-node-$node").semantics{
      contentDescription="图案第 ${node+1} 个点";selected=node in nodes;role=Role.Button
      if(!enabled)disabled()else{
       onClick(label="选择这个点"){nodes=appLockPatternAppend(nodes,node);if(!verifyOnRelease)callback(nodes);true}
       // Accessibility point actions have no touch-release boundary.
       if(verifyOnRelease&&nodes.isNotEmpty())customActions=buildList{
        if(nodes.size>=4)add(CustomAccessibilityAction("完成图案"){callback(nodes);true})
        add(CustomAccessibilityAction("清除图案"){nodes=emptyList();true})
       }
      }
     })
    }
   }
  }
 }
 }
}
