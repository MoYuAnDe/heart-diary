package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.PageCommand
import cn.heartdiary.m1.lab.OutboxView

/** Counts describe different units. Null means unknown; neither summing nor decrypting here. */
internal data class CorePendingSummary(val operations:Int?,val reviews:Int?,val failed:Boolean=false,val operationKinds:Set<String> = emptySet()){
 val visible get()=operations==null||reviews==null||operations>0||reviews>0
 val hasItems get()=(operations?:0)>0||(reviews?:0)>0
 val title get()=when{
  (operations?:0)>0||(reviews?:0)>0->listOfNotNull(operations?.takeIf{it>0}?.let{"$it 项${operationKinds.singleOrNull()?:"日记"}待确认"},reviews?.takeIf{it>0}?.let{"$it 篇日记需核对"}).joinToString(" · ")
  operations==null||reviews==null->if(failed)"待确认项加载失败"else"正在加载…"
  else->"没有待确认项"
 }
 val description get()="查看待确认项："+listOf(operations?.let{"$it 项操作待确认"}?:if(failed)"操作数量加载失败"else"正在加载",reviews?.let{"$it 篇日记需核对"}?:if(failed)"日记数量加载失败"else"正在加载").joinToString("，")
}
internal fun pendingDiaryIds(operations:List<OutboxView>,reviews:Set<String>):Set<String> = operations.map{it.draftId}.toSet()+reviews

internal fun pendingOperationName(c:PageCommand)=if(c.path.endsWith("/purge"))"彻底删除"else when(c.method){"DELETE"->"移入回收站";"PATCH"->if(org.json.JSONObject(c.envelope).getJSONObject("payload").optBoolean("favorite"))"收藏"else"取消收藏";else->"恢复"}

@Composable internal fun CorePendingButton(summary:CorePendingSummary,tag:String,onClick:()->Unit){
 TextButton(onClick=onClick,modifier=Modifier.heightIn(min=48.dp).testTag(tag).semantics{contentDescription=summary.description}){
  Text(summary.title,style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
 }
}

@Composable internal fun CorePendingDialog(summary:CorePendingSummary,commands:List<PageCommand>,failed:Boolean,onRetry:()->Unit,onReview:()->Unit,onOperation:(PageCommand)->Unit,onDismiss:()->Unit,syncDetails:@Composable ()->Unit={}){
 AlertDialog(modifier=Modifier.semantics{testTagsAsResourceId=true},onDismissRequest=onDismiss,title={Text("待确认与同步")},text={
  Column(Modifier.fillMaxWidth().heightIn(max=320.dp).verticalScroll(rememberScrollState()).testTag("pending-changes-list"),verticalArrangement=Arrangement.spacedBy(12.dp)){
   Text(summary.operations?.let{"$it 项操作待确认"}?:if(failed)"暂时无法加载操作数量"else"正在加载…",style=MaterialTheme.typography.titleMedium)
   Text(summary.reviews?.let{"$it 篇日记需核对"}?:if(failed)"暂时无法加载日记数量"else"正在加载…",style=MaterialTheme.typography.titleMedium)
   if(summary.reviews!=null&&summary.reviews>0)TextButton(onClick=onReview,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("pending-review-open")){Text("去核对日记")}
   HorizontalDivider(color=DiaryLine)
   for(c in commands)TextButton(onClick={onOperation(c)},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){
    Text(if(c.method=="PATCH")"重试${pendingOperationName(c)}"else"查看${pendingOperationName(c)}结果")
   }
   if(failed)TextButton(onClick=onRetry,modifier=Modifier.heightIn(min=48.dp).testTag("pending-counts-retry")){Text("重试")}
   syncDetails()
  }
 },confirmButton={TextButton(onClick=onDismiss,modifier=Modifier.heightIn(min=48.dp)){Text("关闭")}})
}

/** Only exact read explanations already covered by the primary read UI; writes stay visible. */
internal fun coreReadExplanationCovered(phase:String,refreshFailed:Boolean,notice:String):Boolean {
 if(phase !in listOf("NETWORK_ERROR","FAILED")&&!refreshFailed)return false
 return notice in setOf("暂时无法读取，请重试","更新失败，以下仍是上次读取的内容。请重试刷新。","暂时无法更新，以下仍是上次读取的内容。请重试刷新。")
}
