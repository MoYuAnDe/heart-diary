package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject
import java.time.LocalDate

/** Only an explicit, confirmed write of the ordinary today's form closes its surface. */
internal fun todayMoodWriteAcknowledged(actor:String,filter:String,today:String,before:MoodForm,after:MoodForm):Boolean =
 actor in listOf("peng","ping")&&filter.isBlank()&&today.isNotBlank()&&before.date==today&&before.role==actor&&
 before.phase in listOf("EDIT","PENDING")&&before.method=="PUT"&&after.method=="PUT"&&
 after.date==before.date&&after.role==before.role&&after.moodKey==before.moodKey&&
 !after.id.isNullOrBlank()&&(before.id==null||before.id==after.id)&&after.revision==(before.revision?:0L)+1L&&
 after.phase=="SAVED"&&after.frozen==null&&!after.pending&&!after.leaving

private suspend fun submitTodayMoodAndReturn(repo:DiaryScreenModel,p:PageStamp){
 val before=repo.moods.state.value;val today=repo.moods.view.value.today;val filter=repo.state.value.filter
 repo.moods.submit(p)
 if(repo.current(p)&&repo.state.value.screen==Screen.MOODS&&
  todayMoodWriteAcknowledged(p.scope.accountKey,filter,today,before,repo.moods.state.value))repo.back(p)
}

@Composable private fun MoodRoles(v:MoodView,compact:Boolean=true){
 Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
  for(role in listOf("peng","ping")){
   val row=v.rows.singleOrNull{it.optString("role")==role}
   val option=v.options.singleOrNull{it.optString("moodKey")==row?.optString("moodKey")}
   Surface(Modifier.weight(1f),shape=RoundedCornerShape(14.dp),color=if(role=="peng")DiarySageSoft.copy(alpha=.5f)else DiaryRoseSoft.copy(alpha=.5f)){
    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
     Text(sitesFeatureRoleName(role),style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
     Text(if(row!=null)"${row.optString("emoji")} ${option?.optString("label")?.takeIf{it.isNotBlank()}?:"已记录"}"else if(v.phase=="READY")"未记录"else"暂未刷新",style=if(compact)MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("mood-row-$role"))
    }
   }
  }
 }
}
/** A compact read-only couple status; reads are owned by the navigation lifecycle. */
@Composable internal fun HomeDailyMoods(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val stored by repo.moods.home.collectAsState();val v=if(repo.moods.owns(p))stored else MoodView()
 Column(Modifier.fillMaxWidth().testTag("home-moods"),verticalArrangement=Arrangement.spacedBy(4.dp)){
  if(v.phase in listOf("READY","STALE")){
   Text(if(v.phase=="READY")"今日心情 · ${v.date}"else"上次记录 · ${v.date}",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
   MoodRoles(v,compact=true)
  }else Text(if(v.phase=="LOADING")"正在加载今日心情…"else"暂时无法加载心情",modifier=Modifier.testTag(if(v.phase=="LOADING")"home-moods-loading"else"home-moods-failed"),style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
  if(v.phase in listOf("STALE","FAILED"))TextButton(onClick={act{repo.moods.refreshHome(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("home-moods-retry")){Text("重新加载心情")}
 }
}

@Composable internal fun MoodOptions(repo:DiaryScreenModel,p:PageStamp,v:MoodView,f:MoodForm,act:PageAction,tagPrefix:String="mood-option-",enabled:Boolean=true){
 val measurer=rememberTextMeasurer();val density=LocalDensity.current;val labelStyle=MaterialTheme.typography.bodyMedium
 BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()){
  val widestLabel=v.options.maxOfOrNull{measurer.measure(it.getString("label"),labelStyle,softWrap=false).size.width}?:0
  val padding=with(density){24.dp.roundToPx()};val gap=with(density){8.dp.roundToPx()}
  val minimumWidth=maxOf(widestLabel+padding,with(density){48.dp.roundToPx()})
  val columns=moodOptionColumns(constraints.maxWidth,minimumWidth,gap)
  Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
   for(group in v.options.chunked(columns))Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
    for(option in group){val key=option.getString("moodKey");val selected=f.moodKey==key
     Surface(shape=RoundedCornerShape(14.dp),color=if(selected)DiarySageSoft else DiaryPaper,border=BorderStroke(if(selected)2.dp else 1.dp,if(selected)DiarySage else MaterialTheme.colorScheme.outline),modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("$tagPrefix$key").selectable(selected=selected,enabled=enabled,role=Role.RadioButton,onClick={val ticket=repo.moods.editVisible(p,key);if(ticket!=null)act{repo.moods.persistEdit(p,ticket)}})){
      Column(Modifier.padding(horizontal=12.dp,vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(2.dp)){
       Text(option.getString("emoji"),style=MaterialTheme.typography.titleLarge,modifier=Modifier.clearAndSetSemantics{})
       Text(option.getString("label"),style=labelStyle,textAlign=TextAlign.Center)
      }
     }
    }
    repeat(columns-group.size){Spacer(Modifier.weight(1f))}
   }
  }
 }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun DailyMoodPage(repo:DiaryScreenModel,p:PageStamp,act:PageAction){
 val v by repo.moods.view.collectAsState();val f by repo.moods.state.collectAsState();val drafts by repo.moods.localDrafts.collectAsState()
 var deleting by remember(p.nonce){mutableStateOf(false)};var recreating by remember(p.nonce){mutableStateOf(false)};var review by remember(p.nonce){mutableStateOf<JSONObject?>(null)};var expanded by remember(p.nonce){mutableStateOf(repo.state.value.filter=="drafts")}
 val editable=repo.moods.canEdit(p,f);val admin=p.scope.accountKey=="admin";val history=repo.state.value.filter=="history";val dated=admin||history||repo.state.value.filter=="draft"
 val showForm=admin||f.phase!="SAVED"
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp).testTag("moods-screen"),verticalArrangement=Arrangement.spacedBy(10.dp)){
  if(dated){
   ChoiceDateField(v.date,{selected->act{repo.moods.selectDate(p,selected)}},"选择日期","mood-date",emptyLabel="未选择")
   if(admin||repo.state.value.filter=="draft")TextButton(onClick={act{repo.moods.today(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-today")){Text("今天")}
   if(v.date.isNotBlank())Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
    TextButton(onClick={act{repo.moods.selectDate(p,LocalDate.parse(v.date).minusDays(1).toString())}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-previous")){DiaryIcon("back",size=16.dp);Spacer(Modifier.width(4.dp));Text("前一天")}
    TextButton(enabled=v.date<v.today,onClick={act{repo.moods.selectDate(p,LocalDate.parse(v.date).plusDays(1).toString())}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-next")){Text("后一天");Spacer(Modifier.width(4.dp));DiaryIcon("next",size=16.dp)}
   }
  }else if(v.date.isNotBlank())Text(dateLabel(v.date),style=MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("mood-today-date"))
  if(!admin&&!history)TextButton(onClick={act{repo.go(p,Screen.MOODS,filter="history")}},contentPadding=PaddingValues(horizontal=4.dp),modifier=Modifier.heightIn(min=48.dp).testTag("mood-history-open")){DiaryIcon("history",size=18.dp);Spacer(Modifier.width(8.dp));Text("心情回看")}
  when(v.phase){"LOADING"->Text("正在加载心情…",color=DiaryMeta,style=MaterialTheme.typography.bodySmall,modifier=Modifier.testTag("moods-loading"));"FAILED"->Notice("暂时无法加载心情。",true,Modifier.testTag("moods-failed"));else->{if(v.phase=="STALE")Notice("暂未更新，显示上次记录（${dateLabel(v.date)}）",true,Modifier.testTag("moods-stale"));if(history&&moodHistoryEmpty(v))Text("这一天还没有心情记录",style=MaterialTheme.typography.bodyLarge,color=DiarySecondary,modifier=Modifier.testTag("moods-empty"))else MoodRoles(v,compact=true)}}
  if(v.phase in listOf("FAILED","STALE"))TextButton(onClick={act{repo.moods.refresh(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-read-retry")){Text("重新加载") }
  if(!history&&showForm&&(v.phase=="READY"&&f.date==v.date||f.date.isNotBlank()&&(f.frozen!=null||f.phase=="DAY_CHANGED"))){
   HorizontalDivider(color=DiaryDivider)
   if(admin)Row{for(role in listOf("peng","ping"))FilterChip(selected=f.role==role,onClick={act{repo.moods.selectRole(p,role)}},label={Text(sitesFeatureRoleName(role))},modifier=Modifier.padding(end=8.dp).testTag("mood-role-$role"))}
   Text(if(admin)"${sitesFeatureRoleName(f.role)} · ${dateLabel(f.date)}"else if(f.date==v.today)"我的今日心情"else dateLabel(f.date),style=MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("mood-form-date"))
   val selected=v.options.singleOrNull{it.optString("moodKey")==f.moodKey}
   if(editable){
    if(selected==null&&f.moodKey.isNotBlank())Text("已保留之前的心情选择",style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("mood-local-choice"))
    MoodOptions(repo,p,v,f,act)
   }else if(f.phase!="READ_ONLY") {
    val label=if(selected==null)"未选择"else selected.getString("emoji")+" "+selected.getString("label")
    Text("尚未保存的心情："+label,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.testTag("mood-local-choice"))
   }
   if(f.message.isNotBlank()&&f.phase!="SAVED")EditorStatusNotice(moodStatusCopy(f),f.message,f.phase !in listOf("EDIT","DELETED"),Modifier.testTag("mood-status"))
   if(f.phase=="DAY_CHANGED"){Text("这份心情草稿仍保存在这台设备上。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary);TextButton(onClick={act{repo.moods.today(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-today")){Text("记录今天")}}
   if(f.phase=="CONFLICT")OutlinedButton(onClick={act{review=repo.moods.fetchConflict(p)?.let{JSONObject(it.toString())}}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-review")){Text("对比两份心情")}
   if(editable||f.frozen!=null&&f.phase in listOf("PENDING","SENDING"))Button(enabled=!f.pending&&!f.leaving&&f.phase!="SENDING"&&(selected!=null||f.frozen!=null&&f.moodKey.isNotBlank()),onClick={if(f.frozen==null&&admin&&f.remote?.isNull("deletedAt")==false)recreating=true else act{submitTodayMoodAndReturn(repo,p)}},shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("mood-save")){Text(if(f.phase=="SENDING")if(f.method=="DELETE")"删除中…"else"保存中…"else if(f.frozen!=null)if(f.method=="DELETE")"重试删除"else"重试保存"else if(admin&&f.remote?.isNull("deletedAt")==false)"重新记录"else"保存心情")}
   if(admin&&f.phase=="EDIT"&&f.frozen==null&&f.remote?.optBoolean("canDelete")==true)OutlinedButton(onClick={deleting=true},modifier=Modifier.heightIn(min=48.dp).testTag("mood-delete")){Text("删除心情")}
  }
  if(!history&&f.phase in listOf("SAVED","DELETED"))TextButton(onClick={act{repo.moods.refresh(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-edit-again")){Text("继续修改")}
  if(!history&&f.phase=="REVIEW_REQUIRED"&&f.frozen!=null)OutlinedButton(onClick={act{repo.moods.reopenRefused(p,checkNotNull(f.frozen))}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-rejected-review")){Text("查看上次结果")}
  if(!history&&drafts.isNotEmpty()){
   val urgent=drafts.count{!it.isNull("frozen")||it.optString("phase")!="EDIT"}
   TextButton(onClick={expanded=!expanded},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("moods-drafts-summary")){Text("未保存的心情 · ${drafts.size} 项"+if(urgent>0)"（$urgent 项需确认）"else""+" · ${if(expanded)"收起"else"展开"}")}
   if(expanded)for(d in drafts){val date=d.getString("date");val role=d.getString("role")
    val label=v.options.singleOrNull{it.optString("moodKey")==d.optString("moodKey")}?.optString("label")?.takeIf{it.isNotBlank()}?:"已选心情"
    Column{TextButton(onClick={act{repo.openMoodDraft(p,date,role)}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("mood-draft-${date}_$role")){Text("${dateLabel(date)} · ${sitesFeatureRoleName(role)} · $label · ${if(!d.isNull("frozen"))"需确认"else"未保存"}")};if(!history)LocalDraftDeleteAction(repo,p,"moods","${date}_$role",act){repo.openMoodDraft(p,date,role)}}}
  }
 }
 if(recreating)AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),onDismissRequest={recreating=false},title={Text("重新记录这一天的心情？")},text={Text("${dateLabel(f.date)} · ${sitesFeatureRoleName(f.role)}\n原记录已删除，确认后将重新保存。")},confirmButton={TextButton(onClick={recreating=false;act{repo.moods.submit(p)}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-recreate-confirm")){Text("确认保存")}},dismissButton={TextButton(onClick={recreating=false}){Text("取消")}})
 if(deleting){
  val deletingLabel=v.options.singleOrNull{it.optString("moodKey")==f.moodKey}?.let{"${it.optString("emoji")} ${it.optString("label")}"}?:""
  AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),onDismissRequest={deleting=false},title={Text("删除这份心情？")},text={Text("${dateLabel(f.date)} · ${sitesFeatureRoleName(f.role)}"+if(deletingLabel.isNotBlank())"\n$deletingLabel"else""+"\n删除后无法撤销。")},confirmButton={TextButton(onClick={deleting=false;act{repo.moods.submit(p,true)}},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error),modifier=Modifier.heightIn(min=48.dp).testTag("mood-delete-confirm")){Text("确认删除")}},dismissButton={TextButton(onClick={deleting=false}){Text("取消")}})
 }
 review?.let{shown->val row=shown.optJSONObject("row");val slot=shown.getJSONObject("slot");val mayReview=if(admin)f.date<=shown.getString("today")||(f.method=="DELETE"&&row?.optBoolean("canDelete")==true)else f.date==shown.getString("today")&&slot.isNull("deletedAt")
  AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),onDismissRequest={review=null},title={Text("核对这一天的心情")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){Text("已保存记录\n日期：${dateLabel(slot.getString("date"))}\n记录人：${sitesFeatureRoleName(slot.getString("role"))}\n心情：${if(!slot.isNull("deletedAt"))"已删除"else row?.let{r->v.options.singleOrNull{it.optString("moodKey")==r.optString("moodKey")}?.optString("label")?:"已记录"}?:"未记录"}",Modifier.testTag("mood-review-synced"));Text("我的草稿\n日期：${dateLabel(f.date)}\n记录人：${sitesFeatureRoleName(f.role)}\n心情：${v.options.singleOrNull{it.optString("moodKey")==f.moodKey}?.optString("label")?:"已选择"}",Modifier.testTag("mood-review-local"))}},confirmButton={if(mayReview)TextButton(onClick={act{repo.moods.review(p,shown);review=null}},modifier=Modifier.heightIn(min=48.dp).testTag("mood-review-confirm")){Text("已核对，继续保存")}},dismissButton={TextButton(onClick={review=null}){Text("取消")}})
 }
}
