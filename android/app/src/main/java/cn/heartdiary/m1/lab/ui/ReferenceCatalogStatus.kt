package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

/** A missing reference asks the account catalog to check once, without changing the saved ID. */
@Composable internal fun CatalogReferenceOption(repo:DiaryScreenModel,p:PageStamp,catalog:JSONObject?,kind:String,id:String):JSONObject? {
 if(id.isBlank()||id=="null")return null
 val row=if(catalog==null)null else repo.catalogOption(p,kind,id)
 val missing=catalog!=null&&row==null
 LaunchedEffect(p.nonce,kind,id,missing){if(missing)repo.missingCatalogId(p,kind,id)}
 return row
}

@Composable internal fun MoodReferenceLabel(repo:DiaryScreenModel,p:PageStamp,catalog:JSONObject?,id:String):String {
 val row=CatalogReferenceOption(repo,p,catalog,"mood",id)
 return when {
  id.isBlank()||id=="null"->""
  row!=null->row.optString("label").ifBlank{"已选内容"}
  catalog==null->"已选内容暂时无法加载，请重试"
  else->"已选内容（历史资料暂缺）"
 }
}

/** Only comments/notes: a loaded catalog and a failed refresh are separate states. */
@Composable internal fun ReferenceCatalogStatus(repo:DiaryScreenModel,p:PageStamp,page:DiaryPage,act:PageAction,tag:String,moods:Boolean){
 if(page.stamp?.nonce!=p.nonce)return
 val name=if(moods)"表情包与心情"else"表情包"
 if(page.catalogPhase=="LOADING"||page.catalogs==null&&page.catalogPhase=="IDLE")Text("正在加载${name}…",modifier=Modifier.testTag("$tag-loading"),color=DiarySecondary)
 else if(page.catalogPhase !in listOf("READY","IDLE")||page.catalogs==null){
  TextButton(onClick={act{repo.retryCatalogs(p)}},modifier=Modifier.heightIn(min=48.dp).testTag(tag)){Text("${name}加载失败 · 重试")}
 }
}
