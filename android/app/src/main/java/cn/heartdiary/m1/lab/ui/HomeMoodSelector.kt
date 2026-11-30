package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*

/** The shared home region can host the trigger while this composable keeps the existing dialog. */
@Composable internal fun HomeMoodSelector(repo:DiaryScreenModel,p:PageStamp,act:PageAction,showTrigger:Boolean=true){
 val stored by repo.moods.home.collectAsState();val form by repo.moods.state.collectAsState()
 val visible by repo.moods.homeSelector.collectAsState();val drafts by repo.moods.localDrafts.collectAsState()
 val options by repo.moods.selectorOptions.collectAsState()
 val v=if(repo.moods.owns(p))stored else MoodView()
 val admin=p.scope.accountKey=="admin"
 val saved=if(v.phase=="READY"&&v.date==v.today)v.rows.singleOrNull{it.optString("role")==p.scope.accountKey}else null
 val savedLabel=v.options.singleOrNull{it.optString("moodKey")==saved?.optString("moodKey")}?.optString("label")
 val description=if(admin)"每日心情管理"else "我的心情："+when{saved!=null->"今天${savedLabel?:"已记录"}";v.phase=="READY"&&v.date==v.today->"今天未记录";v.phase=="LOADING"->"加载中";else->"暂时无法确认记录状态"}
 if(showTrigger)TextButton(onClick={if(admin)act{repo.go(p,Screen.MOODS,filter="maintenance")}else act{repo.moods.openHomeSelector(p)}},contentPadding=PaddingValues(horizontal=4.dp,vertical=2.dp),modifier=Modifier.widthIn(min=48.dp).heightIn(min=48.dp).semantics{contentDescription=description}.testTag("home-my-mood")){
  Column(horizontalAlignment=Alignment.CenterHorizontally){
   if(saved!=null)Text(saved.optString("emoji"),style=MaterialTheme.typography.titleLarge,modifier=Modifier.clearAndSetSemantics{})else DiaryIcon("mood",tint=DiaryRose)
   Text("心情",style=MaterialTheme.typography.labelSmall)
  }
 }
 if(visible&&repo.moods.owns(p)&&!admin){
  val editable=repo.moods.canEdit(p,form)
  val original=form.frozen!=null
  val retryOriginal=original&&form.phase in listOf("PENDING","SENDING")
  val selectionKnown=options.any{it.optString("moodKey")==form.moodKey}
  val unresolved=original||form.phase in listOf("CONFLICT","DAY_CHANGED","REVIEW_REQUIRED","FORBIDDEN","IDENTITY_CHANGED","AUTH_REQUIRED")
  val close = { act { repo.moods.closeHomeSelector(p) } }
  AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("home-mood-dialog"),onDismissRequest=close,
   title = {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
     Text("选择心情", modifier = Modifier.testTag("home-mood-title"))
     IconButton(onClick = close, modifier = Modifier.size(48.dp).testTag("home-mood-close")) {
      DiaryIcon("close", "关闭心情选择", tint = DiarySecondary)
     }
    }
   },
   text={Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("home-mood-panel"),verticalArrangement=Arrangement.spacedBy(8.dp)){
    Text(v.today.ifBlank{"正在确认今天的日期…"},style=MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("home-mood-date"))
    if(unresolved&&form.date.isNotBlank()&&form.date!=v.today)Text("原记录日期：${form.date}",modifier=Modifier.testTag("home-mood-original-date"))
    if(!unresolved&&v.phase=="LOADING")Text("正在核对今日记录…")
    else if(!unresolved&&v.phase!="READY")Text("暂时无法确认今日记录。",color=DiaryRose)
    if(form.moodKey.isNotBlank()&&!selectionKnown)Text("已保留之前的心情选择",style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("home-mood-original-choice"))
    if(options.isNotEmpty())MoodOptions(repo,p,v.copy(options=options),form,act,"home-mood-option-",enabled=editable)
    if(form.message.isNotBlank()&&form.phase!="SAVED")EditorStatusNotice(moodStatusCopy(form),form.message,unresolved,Modifier.testTag("home-mood-status"))
    if(v.phase in listOf("FAILED","STALE"))TextButton(onClick={act{repo.moods.openHomeSelector(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-mood-retry")){Text("重新加载")}
    if(unresolved&&form.date.isNotBlank())TextButton(onClick={act{repo.openMoodDraft(p,form.date,form.role)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-mood-open-original")){Text(if(original)"核对这次保存"else"查看草稿")}
    if(form.date.isNotBlank()&&form.date!=v.today&&v.phase=="READY")TextButton(onClick={act{repo.moods.openTodayHomeSelector(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-mood-open-today")){Text("记录今天")}
    val outstanding=drafts.count{!it.isNull("frozen")||it.getString("date")!=v.today||it.optString("phase")!="EDIT"}
    if(outstanding>0)TextButton(onClick={act{repo.go(p,Screen.MOODS,filter="drafts")}},modifier=Modifier.heightIn(min=48.dp).testTag("home-mood-drafts")){Text("待核对的心情 · $outstanding 项")}
   }},
   confirmButton = {
    if (!unresolved || retryOriginal) Button(
     enabled = !form.pending && !form.leaving && form.phase != "SENDING" && form.moodKey.isNotBlank() &&
      (retryOriginal || editable && selectionKnown),
     onClick = { act { repo.moods.submit(p) } },
     modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home-mood-save"),
    ) {
     Text(if (form.phase == "SENDING") "保存中…" else if (original) "重试保存心情" else "保存心情")
    }
   },
  )
 }
}
