package cn.heartdiary.m1.lab.ui
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.CancellationException

/** Confirmation is advisory; the repository checks eligibility again atomically on deletion. */
@Composable internal fun LocalDraftDeleteAction(repo:DiaryScreenModel,p:PageStamp,module:String,id:String,act:PageAction,reviewAvailable:Boolean=true,deleteLabel:String="删除草稿",reviewLabel:String="查看草稿",pendingTarget:String?=null,pendingBlockedReason:String?=null,onReview:suspend()->Unit){
 var review by remember(p.nonce,id){mutableStateOf<LocalDraftDeletion?>(null)}
 val requestDeletion:()->Unit={act{val decision=if(repo.state.value.screen==Screen.DRAFTS)repo.draftBox.localDraftDeletion(p,module,id)else when(module){"diary"->repo.localDraftDeletion(p,id);"notes"->repo.notes.localDraftDeletion(p,id);"events"->repo.events.localDraftDeletion(p,id);"wishes"->repo.wishes.localDraftDeletion(p,id);"album"->repo.album.localDraftDeletion(p,id);"suggestions"->repo.suggestions.localDraftDeletion(p,id);"comments"->repo.comments.localDraftDeletion(p,id);"moods"->repo.moods.localDraftDeletion(p,id);"questions"->repo.questions.localDraftDeletion(p,id);"couple"->repo.couple.localDraftDeletion(p,id);"catalogs"->repo.catalogs.localDraftDeletion(p,id);else->error("UNKNOWN_DRAFT_MODULE")};if(repo.current(p))review=decision}}
 val button=Modifier.heightIn(min=48.dp).testTag("delete-local-$module-$id")
 if(pendingTarget==null){
  TextButton(onClick=requestDeletion,modifier=button){Text(deleteLabel,color=DiarySecondary)}
 }else{
  OutlinedButton(onClick=requestDeletion,enabled=pendingBlockedReason==null,modifier=button.fillMaxWidth()){
   DiaryIcon("trash",size=18.dp)
   Spacer(Modifier.width(8.dp))
   Text(deleteLabel)
  }
  pendingBlockedReason?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=DiarySecondary)}
 }
 review?.let{eligibility->val canDelete=eligibility.status=="DELETABLE"
  val canOpenReview=!canDelete&&eligibility.status=="REVIEW_REQUIRED"&&reviewAvailable&&(module!="diary"||eligibility.canCheckSave)
  val explanation=if(!canDelete)eligibility.message.ifBlank{"保存结果尚未确认，请先查看后再决定是否删除。"}
   else if(pendingTarget==null)"删除后仅移除这份未发布草稿，已发布的内容不受影响。"
   else "将删除${pendingTarget}的未发布草稿，并取消尚未完成的保存。已发布的日记不受影响。"
  AlertDialog(onDismissRequest={review=null},title={Text(if(canDelete)"$deleteLabel？"else if(eligibility.status=="ABSENT")"这份草稿已不存在"else"暂时不能删除")},text={Text(explanation)},confirmButton={
   if(canDelete)TextButton(onClick={act{
    val fromDraftBox=repo.state.value.screen==Screen.DRAFTS
    val deleted=try{
     if(fromDraftBox)repo.draftBox.deleteLocalDraft(p,module,id)else when(module){"diary"->repo.deleteLocalDraft(p,id);"notes"->repo.notes.deleteLocalDraft(p,id);"events"->repo.events.deleteLocalDraft(p,id);"wishes"->repo.wishes.deleteLocalDraft(p,id);"album"->repo.album.deleteLocalDraft(p,id);"suggestions"->repo.suggestions.deleteLocalDraft(p,id);"comments"->repo.comments.deleteLocalDraft(p,id);"moods"->repo.moods.deleteLocalDraft(p,id);"questions"->repo.questions.deleteLocalDraft(p,id);"couple"->repo.couple.deleteLocalDraft(p,id);"catalogs"->repo.catalogs.deleteLocalDraft(p,id);else->false}
    }catch(e:CancellationException){throw e}catch(e:Exception){
     if(pendingTarget==null)throw e
     review=LocalDraftDeletion("FAILED","暂时无法确认这份草稿已删除，请重试。")
     return@act
    }
    if(deleted){review=null;val latest=repo.state.value;val next=latest.stamp?:return@act
     if(fromDraftBox)return@act
     val target=if(module=="couple")Screen.OURS else if(module=="album"&&latest.screen==Screen.ALBUM_EDITOR&&repo.album.state.value.forms.isEmpty())Screen.ALBUM else latest.screen
     repo.go(next,target,if(target!=latest.screen)null else latest.id,latest.filter,latest.scroll,push=false,reading=latest.reading,storyFolds=latest.storyFolds)
    }else review=LocalDraftDeletion("REVIEW_REQUIRED","这份内容已有变化，请先查看最新内容。")
   }},modifier=Modifier.heightIn(min=48.dp).testTag("delete-local-confirm")){Text(deleteLabel,color=MaterialTheme.colorScheme.error)}
   else if(canOpenReview)TextButton(onClick={review=null;act{onReview()}},modifier=Modifier.heightIn(min=48.dp).testTag("delete-local-review")){
    Text(if(eligibility.canCheckSave)"检查保存结果"else reviewLabel)
   }
   else TextButton(onClick={review=null},modifier=Modifier.heightIn(min=48.dp).testTag("delete-local-cancel")){Text("知道了")}
  },dismissButton=if(canDelete||canOpenReview){{TextButton(onClick={review=null},modifier=Modifier.heightIn(min=48.dp).testTag("delete-local-cancel")){Text("取消")}}}else null,modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("delete-local-dialog"))
 }
}
