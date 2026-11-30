package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.ReadingRow
import cn.heartdiary.m1.lab.data.StoryReading
import cn.heartdiary.m1.lab.data.StoryReadingPolicy
import org.json.JSONObject

@Composable internal fun WishEntryPicker(entries:List<JSONObject>,linkedId:String,onClose:()->Unit,onChoose:(String)->Unit){
 val rows=remember(entries){entries.map{e->ReadingRow(e.getString("id"),e.optString("date"),false,e.opt("text") as? String?:"")}}
 var date by remember{mutableStateOf("")}
 val selected=remember(rows,date){StoryReadingPolicy.select(rows,StoryReading(calendar=date.isNotBlank(),day=date.takeIf{it.isNotBlank()}))}
 AlertDialog(
  modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("review-dialog"),
  onDismissRequest=onClose,title={Text("选择关联日记")},
  text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
   ChoiceDateField(date,{date=it},"按日期查找","wish-entry-date",emptyLabel="全部日期")
   if(date.isNotBlank())TextButton(onClick={date=""},modifier=Modifier.heightIn(min=48.dp).testTag("wish-entry-clear-date")){Text("清除日期")}
   if(selected.isEmpty())Text(if(date.isBlank())"没有可关联的日记"else"当天没有可关联的日记",modifier=Modifier.testTag("wish-entry-empty"))
   else key(date){LazyColumn(Modifier.fillMaxWidth().heightIn(max=300.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
    items(selected,key={it.id}){row->
     val checked=row.id==linkedId
     val body=row.text.trim()
     val firstLine=body.lineSequence().firstOrNull().orEmpty()
     // Diaries have no stored title. Use the first line and show the rest as the excerpt.
     val split=firstLine.offsetByCodePoints(0,minOf(28,firstLine.codePointCount(0,firstLine.length)))
     val title=firstLine.take(split).let{if(firstLine.length>split)"$it…"else it}.ifBlank{"日记"}
     val remainder=body.drop(split).trimStart()
     val summary=remainder.take(remainder.offsetByCodePoints(0,minOf(160,remainder.codePointCount(0,remainder.length))))
     Surface(onClick={onChoose(row.id)},color=if(checked)MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
      shape=MaterialTheme.shapes.small,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)
       .testTag("wish-entry-${row.id}").semantics{this.selected=checked}){
      Column(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
       val shownDate=StoryReadingPolicy.date(row.date)?.toString()?:"日期未记载"
       Text(if(checked)"$shownDate · 已关联日记"else shownDate,style=MaterialTheme.typography.labelMedium)
       Text(title,style=MaterialTheme.typography.titleSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
       if(summary.isNotBlank())Text(summary,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
      }
     }
    }
   }}
  }},
  confirmButton={TextButton(onClick=onClose,modifier=Modifier.heightIn(min=48.dp).testTag("wish-entry-cancel")){Text("取消")}}
 )
}
