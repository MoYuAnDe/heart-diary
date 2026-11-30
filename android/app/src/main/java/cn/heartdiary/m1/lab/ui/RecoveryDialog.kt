package cn.heartdiary.m1.lab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*
import org.json.*

@Composable private fun ReviewedFields(repo:DiaryScreenModel,page:PageStamp,review:DraftReview){
 val f=review.fields?.let{JSONObject(it)}
 val time=if(f?.isNull("time")==false)f.optString("time").trim()else ""
 val dateHeader=listOf(dateLabel(review.date),time).filter{it.isNotBlank()}.joinToString(" · ")
 if(dateHeader.isNotBlank())Text(dateHeader,style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
 if(review.text.isNotBlank())Text(review.text,style=MaterialTheme.typography.bodyLarge)
 if(f!=null){
  val why=f.optString("why").trim()
  if(why.isNotBlank())Text("想记住的理由：$why",style=MaterialTheme.typography.bodyMedium,color=DiarySecondary)
  val moodOption=if(f.isNull("moodOptionId"))""else catalogLabel(repo.state.value.catalogs,"moods",f.optString("moodOptionId"))
  val moodNote=if(f.isNull("mood"))""else f.optString("mood").trim()
  val moodLine=listOf(moodOption,moodNote).filter{it.isNotBlank()}.joinToString(" · ")
  if(moodLine.isNotBlank())Text("心情：$moodLine",style=MaterialTheme.typography.bodySmall,color=DiarySage)
  if(fieldText(f,"stickerId").isNotBlank())CatalogStickerReference(repo,page,fieldText(f,"stickerId"))
  val badges=buildList{if(f.optBoolean("favorite"))add("已收藏");if(f.optBoolean("memorial"))add("值得记住的一天")}
  if(badges.isNotEmpty())Text(badges.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=DiarySecondary)
 }
}

@Composable fun RecoveryDialog(repo:DiaryScreenModel,page:PageStamp,review:DraftReview,onClose:()->Unit,onAdopt:(DraftReviewReceipt)->Unit){
 var busy by remember{mutableStateOf(false)}
 var progress by remember{mutableStateOf("")}
 var error by remember{mutableStateOf("")}
 val jobs=rememberCoroutineScope()
 Dialog(onDismissRequest={if(!busy)onClose()}){
  Surface(shape=RoundedCornerShape(24.dp),color=DiaryPaper,border=BorderStroke(1.dp,DiaryLine)){
   Column(Modifier.semantics{testTagsAsResourceId=true}.padding(20.dp).verticalScroll(rememberScrollState()).testTag("review-dialog"),verticalArrangement=Arrangement.spacedBy(12.dp)){
    Text("核对这份草稿",style=MaterialTheme.typography.titleLarge)
    ReviewedFields(repo,page,review)
    if(review.originals.isNotEmpty()){
     Text("照片（${review.originals.size} 张）",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
     for(first in review.originals.indices step 3)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
      for(i in first until minOf(first+3,review.originals.size)){
       val photo=review.originals[i]
       EntryThumbnail(repo,page,photo.local.assetId,photo.local,modifier=Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)),contentScale=ContentScale.Crop)
      }
      repeat(3-minOf(3,review.originals.size-first)){Spacer(Modifier.weight(1f))}
     }
    }
    Text("将文字和照片另存为一份新草稿，原草稿仍会保留。",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
    if(progress.isNotBlank())Text(progress,style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
    if(error.isNotBlank())Text(error,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp,androidx.compose.ui.Alignment.End)){
     TextButton(enabled=!busy,onClick=onClose,modifier=Modifier.heightIn(min=48.dp).testTag("review-cancel")){Text("取消")}
     Button(enabled=!busy,onClick={jobs.launch{busy=true;error="";try{val receipt=repo.engine.confirmOldDraftDetailed(review,true,onCopy={i,_->progress="正在复制照片（${i+1}/${review.originals.size}）"},current={repo.current(page)});if(receipt!=null&&!receipt.reconciled&&receipt.stamp?.let{repo.engine.isCurrentMedia(it)}==true)onAdopt(receipt)else if(receipt?.reconciled==true){error="已另存为新草稿，可在草稿箱查看。"}}catch(_:Exception){error="暂时无法确认是否已另存，请先到草稿箱查看。"}finally{busy=false}}},modifier=Modifier.heightIn(min=48.dp).testTag("review-confirm")){Text("另存为新草稿")}
    }
   }
  }
 }
}
