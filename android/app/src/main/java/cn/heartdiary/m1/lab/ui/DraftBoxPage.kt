package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ColumnScope.DraftBoxPage(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage,act:PageAction){
 val scroll=rememberScrollState(s.scroll)
 val summary=draftBoxSummary(s.rows)
 val reading=s.busy||s.phase=="LOADING"
 val syncStatus by repo.engine.privateDraftSync.status.collectAsState()
 val applied by repo.engine.privateDraftSync.applied.collectAsState()
 LaunchedEffect(p.nonce,applied){
  try{repo.draftBox.syncApplied(p,applied)}catch(e:kotlinx.coroutines.CancellationException){throw e}
  catch(e:IllegalStateException){if(repo.current(p))throw e}
 }
 LaunchedEffect(scroll.value){if(repo.current(p))repo.scroll(p,scroll.value)}
 Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal=20.dp).testTag("drafts-list"),verticalArrangement=Arrangement.spacedBy(10.dp)){
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
   Text(if(reading&&s.rows.isEmpty())"正在加载草稿…"else summary.countLabel,style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f).testTag("draft-box-count"))
   if(reading)CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
  }
  if(p.scope.accountKey in setOf("peng","ping")&&syncStatus in setOf(PrivateDraftStatus.RETRY,PrivateDraftStatus.AUTH)){
   Text(when(syncStatus){
    PrivateDraftStatus.RETRY->"暂未同步，草稿仍保存在本机"
    PrivateDraftStatus.AUTH->"暂未同步，请核对登录状态"
    else->""
   },style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("draft-box-private-sync"))
  }
  if(summary.stateLabel.isNotBlank())Text(summary.stateLabel,style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("draft-box-state-counts"))
  if(summary.hasReadFailures){
   Text(summary.readFailureMessage,style=MaterialTheme.typography.bodyMedium,color=DiaryRose,modifier=Modifier.testTag("draft-box-read-failure"))
   TextButton(onClick={act{repo.draftBox.load(p)}},enabled=!s.busy,modifier=Modifier.heightIn(min=48.dp).testTag("draft-box-refresh")){Text("重新加载")}
  }
  if(s.rows.isEmpty()&&!reading&&!summary.hasReadFailures)Column(Modifier.fillMaxWidth().padding(vertical=40.dp).testTag("draft-box-empty"),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)){
   DiaryIcon("pen",size=24.dp,tint=DiaryMeta)
   Text("暂无草稿",style=MaterialTheme.typography.bodyLarge,color=DiarySecondary)
  }
  for((module,label)in draftBoxCategories){val rows=s.rows.filter{it.optString("module")==module};if(rows.isEmpty())continue
   val category=draftBoxSummary(rows)
   Text("$label · ${category.knownCount}",style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(top=8.dp).testTag("draft-box-category-$module"))
   for(row in rows){val id=row.getString("id");val canOpen=row.optBoolean("canOpen");key(module,id){
    val kind=draftBoxItemKind(row)
    Card(Modifier.fillMaxWidth().testTag("draft-box-row-$module-$id"),shape=RoundedCornerShape(16.dp),colors=CardDefaults.cardColors(containerColor=DiaryPaper),border=BorderStroke(1.dp,DiaryLine)){
     Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
      val title=row.optString("title")
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
       if(title.isNotBlank()&&title!=label&&row.optString("phase")!="UNREADABLE")Text(title,style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
       else Spacer(Modifier.weight(1f))
       Text(draftBoxStatus(row),style=MaterialTheme.typography.labelMedium,color=if(kind==DraftBoxItemKind.EDITABLE)DiarySage else DiaryRose)
      }
      Text(row.optString("text").ifBlank{"还没有填写内容"},style=MaterialTheme.typography.bodyLarge,maxLines=3,overflow=TextOverflow.Ellipsis)
      val meta=buildList{
       val date=row.optString("date");if(date.isNotBlank())add(date)
       val photos=row.optInt("photos");if(photos>0)add("$photos 张照片")
      }.joinToString(" · ")
      if(meta.isNotBlank())Text(meta,style=MaterialTheme.typography.bodySmall,color=DiarySecondary,modifier=Modifier.testTag("draft-box-photos-$module-$id"))
      FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
       if(canOpen)FilledTonalButton(onClick={act{repo.openDraftBoxItem(p,module,id)}},enabled=!s.busy,modifier=Modifier.heightIn(min=48.dp).testTag("draft-box-open-$module-$id")){Text(draftBoxPrimaryAction(row))}
       LocalDraftDeleteAction(repo,p,module,id,act,onReview={repo.openDraftBoxItem(p,module,id)},reviewAvailable=canOpen,reviewLabel=draftBoxPrimaryAction(row))
      }
     }
    }
   }}
  }
  Spacer(Modifier.height(24.dp))
 }
}
