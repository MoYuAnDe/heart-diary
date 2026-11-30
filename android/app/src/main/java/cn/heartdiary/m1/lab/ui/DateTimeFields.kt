@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

private fun choiceDay(value:String):LocalDate?=runCatching{
 value.takeIf{it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))}?.let(LocalDate::parse)?.takeIf{it.year in 1..9999}
}.getOrNull()
private fun choiceMonth(value:String):YearMonth?=runCatching{
 value.take(7).takeIf{it.matches(Regex("[0-9]{4}-[0-9]{2}"))}?.let(YearMonth::parse)?.takeIf{it.year in 1..9999}
}.getOrNull()
private fun choiceYear(value:String):Int?=value.toIntOrNull()?.takeIf{value.matches(Regex("[0-9]{1,4}"))&&it in 1..9999}
// Material3 dates are UTC midnight, independent of the device/business timezone.
private fun LocalDate.choiceMillis():Long=atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private fun choiceFromMillis(value:Long):LocalDate=Instant.ofEpochMilli(value).atOffset(ZoneOffset.UTC).toLocalDate()

@Composable private fun ChoiceField(value:String,label:String,tag:String,enabled:Boolean,emptyLabel:String,time:Boolean=false,onClick:()->Unit){
 val color=if(enabled)MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface.copy(alpha=0.38f)
 Surface(onClick=onClick,enabled=enabled,color=androidx.compose.ui.graphics.Color.Transparent,shape=MaterialTheme.shapes.small,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag(tag)){
  Row(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
   Text(label,style=MaterialTheme.typography.bodyMedium,color=color,maxLines=1)
   Spacer(Modifier.width(8.dp))
   Text(value.ifBlank{emptyLabel},modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,textAlign=TextAlign.End,maxLines=1,overflow=TextOverflow.Ellipsis,color=if(enabled&&value.isNotBlank())MaterialTheme.colorScheme.onSurface else color)
   Spacer(Modifier.width(8.dp))
   DiaryIcon(if(time)"clock-field"else"calendar-field",tint=color,size=18.dp)
  }
 }
}

private enum class DateStage { YEAR, MONTH, DAY }
internal data class CalendarMarkers(val dates:Set<LocalDate>,val loading:Boolean=false,val failed:Boolean=false,val retry:(()->Unit)?=null)

/** The year browser is content in the date dialog, never a second modal window. */
@Composable private fun YearChoices(tag:String,anchor:Int,selected:Int?,page:Int,onPage:(Int)->Unit,onChoose:(Int)->Unit){
 val current=LocalDate.now(ZoneId.of("Asia/Shanghai")).year.coerceIn(1,9999)
 var century by remember{mutableIntStateOf(((anchor-1)/100)*100+1)}
 var decade by remember{mutableIntStateOf(((anchor-1)/10)*10+1)}
 val years=rememberLazyGridState(initialFirstVisibleItemIndex=(anchor-1).coerceAtLeast(0))
 val ranges=rememberLazyGridState(initialFirstVisibleItemIndex=((anchor-1)/100).coerceAtLeast(0))
 Column(Modifier.testTag("$tag-stage-${when(page){1->"century";2->"decade";else->"year"}}"),verticalArrangement=Arrangement.spacedBy(4.dp)){
   Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
    TextButton(onClick={onChoose(current)},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-year-current")){Text("今年 $current")}
    if(selected!=null)TextButton(onClick={onChoose(selected)},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-year-selected")){Text("已选 $selected")}
   }
   Row{
    TextButton(onClick={onPage(1)},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-year-ranges")){Text("按年代选择")}
    if(page!=0)TextButton(onClick={onPage(when(page){3->2;2->1;else->0})},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-year-back")){Text("返回年份")}
   }
   when(page){
    0->LazyVerticalGrid(columns=GridCells.Fixed(4),state=years,modifier=Modifier.fillMaxWidth().height(280.dp).testTag("$tag-year-list")){
     items(9999){i->val y=i+1;TextButton(onClick={onChoose(y)},contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=48.dp).testTag("$tag-year-$y")){Text("$y")}}
    }
    1->LazyVerticalGrid(columns=GridCells.Fixed(2),state=ranges,modifier=Modifier.fillMaxWidth().height(280.dp).testTag("$tag-year-list")){
     items(100){i->val start=i*100+1;val end=minOf(start+99,9999);TextButton(onClick={century=start;onPage(2)},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-century-$start")){Text("$start–$end")}}
    }
    2->LazyVerticalGrid(columns=GridCells.Fixed(2),modifier=Modifier.fillMaxWidth().height(280.dp).testTag("$tag-year-list")){
     items(10){i->val start=century+i*10;val end=minOf(start+9,9999);TextButton(onClick={decade=start;onPage(3)},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-decade-$start")){Text("$start–$end")}}
    }
    else->LazyVerticalGrid(columns=GridCells.Fixed(4),modifier=Modifier.fillMaxWidth().height(280.dp).testTag("$tag-year-list")){
     items(minOf(10,10000-decade)){i->val y=decade+i;TextButton(onClick={onChoose(y)},contentPadding=PaddingValues(0.dp),modifier=Modifier.heightIn(min=48.dp).testTag("$tag-year-$y")){Text("$y")}}
    }
   }
  }
}

/** Calendar values stay at UTC midnight; only the empty calendar anchor uses the business zone. */
@Composable private fun ChoiceCalendar(tag:String,month:YearMonth,selected:LocalDate?,markedDates:Set<LocalDate>,onMonth:(YearMonth)->Unit,onPickMonth:()->Unit,onDay:(LocalDate)->Unit){
 BoxWithConstraints(Modifier.fillMaxWidth().testTag("$tag-calendar")){
  val calendarWidth=maxOf(maxWidth,336.dp)
  Column(Modifier.horizontalScroll(rememberScrollState())){
   Column(Modifier.width(calendarWidth)){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
     TextButton(enabled=month!=YearMonth.of(1,1),onClick={onMonth(month.minusMonths(1))},contentPadding=PaddingValues(0.dp),modifier=Modifier.size(48.dp).testTag("$tag-prev-month").semantics{contentDescription="上个月"}){DiaryIcon("back")}
     TextButton(onClick=onPickMonth,modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("$tag-pick-month")){Text("${month.year}年${month.monthValue}月",style=MaterialTheme.typography.titleMedium)}
     TextButton(enabled=month!=YearMonth.of(9999,12),onClick={onMonth(month.plusMonths(1))},contentPadding=PaddingValues(0.dp),modifier=Modifier.size(48.dp).testTag("$tag-next-month").semantics{contentDescription="下个月"}){DiaryIcon("next")}
    }
    Row(Modifier.fillMaxWidth().heightIn(min=32.dp),verticalAlignment=Alignment.CenterVertically){
     for(name in listOf("日","一","二","三","四","五","六"))Text(name,modifier=Modifier.weight(1f),textAlign=TextAlign.Center,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val offset=month.atDay(1).dayOfWeek.value%7
    for(row in 0..5)Row(Modifier.fillMaxWidth()){
     for(column in 0..6){
      val number=row*7+column-offset+1
      Box(Modifier.weight(1f).height(48.dp),contentAlignment=Alignment.Center){
       if(number in 1..month.lengthOfMonth()){
        val date=month.atDay(number);val chosen=date==selected;val marked=date in markedDates
        TextButton(onClick={onDay(date)},shape=MaterialTheme.shapes.small,contentPadding=PaddingValues(0.dp),colors=ButtonDefaults.textButtonColors(containerColor=if(chosen)MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,contentColor=if(chosen)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface),modifier=Modifier.fillMaxSize().testTag("$tag-day-$number").semantics{this.selected=chosen;contentDescription="${date.year}年${date.monthValue}月${date.dayOfMonth}日"+if(marked)"，有日记"else ""}){
         // Overlay the indicator below the centered number without changing the cell hit area.
         Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
          Text(number.toString())
          if(marked)Box(Modifier.align(Alignment.BottomCenter).padding(bottom=5.dp).size(4.dp).background(if(chosen)MaterialTheme.colorScheme.onPrimary else DiaryRose,CircleShape))
         }
        }
       }
      }
     }
    }
   }
  }
 }
}

/** All navigation edits a local draft. Only the one final confirmation calls onChange. */
@Composable internal fun ChoiceDateField(value:String,onChange:(String)->Unit,label:String,tag:String,enabled:Boolean=true,precision:String="day",nullable:Boolean=false,emptyLabel:String="未填写",markedDates:Set<LocalDate> = emptySet(),monthMarkers:(@Composable (YearMonth)->CalendarMarkers)?=null,fieldContent:(@Composable (() -> Unit)->Unit)?=null){
 val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
 var open by remember(tag,value,precision,enabled){mutableStateOf(false)}
 val openDate:()->Unit={if(enabled&&precision in listOf("day","month","year")){focus.clearFocus();keyboard?.hide();open=true}}
 if(fieldContent==null)ChoiceField(value,label,tag,enabled&&precision in listOf("day","month","year"),emptyLabel,onClick=openDate)else fieldContent(openDate)
 if(!open)return
 val initialDay=remember{choiceDay(value)}
 val initialMonth=remember{choiceMonth(value)}
 val initialYear=remember{choiceYear(value.take(4))}
 val anchor=remember{initialMonth?:YearMonth.of(initialYear?:LocalDate.now(ZoneId.of("Asia/Shanghai")).year,LocalDate.now(ZoneId.of("Asia/Shanghai")).monthValue)}
 var displayedMillis by remember{mutableLongStateOf(anchor.atDay(1).choiceMillis())}
 var selectedMillis by remember{mutableStateOf(initialDay?.choiceMillis())}
 var selectedYear by remember{mutableStateOf(initialYear)}
 var selectedMonth by remember{mutableStateOf(initialMonth)}
 var stage by remember{mutableStateOf(when(precision){"year"->DateStage.YEAR;"month"->DateStage.MONTH;else->DateStage.DAY})}
 var history by remember{mutableStateOf(emptyList<DateStage>())}
 var yearPage by remember{mutableIntStateOf(0)}
 var clearing by remember{mutableStateOf(false)}
 val month=YearMonth.from(choiceFromMillis(displayedMillis))
 val selectedDay=selectedMillis?.let(::choiceFromMillis)
 val go:(DateStage)->Unit={next->if(stage!=next){history=history+stage;stage=next}}
 val back:()->Unit={
  when{
   clearing->clearing=false
   stage==DateStage.YEAR&&yearPage!=0->yearPage=when(yearPage){3->2;2->1;else->0}
   history.isNotEmpty()->{stage=history.last();history=history.dropLast(1);yearPage=0}
   else->open=false
  }
 }
 val selectedValue=when(precision){
  "year"->selectedYear?.takeIf{stage==DateStage.YEAR&&yearPage==0}?.toString()?.padStart(4,'0')
  "month"->selectedMonth?.takeIf{stage==DateStage.MONTH&&it.year==selectedYear}?.toString()
  else->selectedDay?.takeIf{stage==DateStage.DAY&&YearMonth.from(it)==month}?.toString()
 }
 val cleanLabel=label.replace("（选填）","").replace("（可选）","")
 Dialog(onDismissRequest=back,properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnClickOutside=false)){
  Surface(shape=MaterialTheme.shapes.extraLarge,color=DiaryPaper,tonalElevation=4.dp,modifier=Modifier.padding(horizontal=8.dp).widthIn(max=420.dp).fillMaxWidth().heightIn(max=640.dp).imePadding().semantics{testTagsAsResourceId=true}.testTag("$tag-dialog")){
   Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
     Text(if(clearing)"清除${cleanLabel}？"else cleanLabel,modifier=Modifier.weight(1f).padding(start=8.dp),style=MaterialTheme.typography.titleLarge)
     if(!clearing)TextButton(onClick={yearPage=0;go(DateStage.YEAR)},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-pick-year")){Text("${month.year} 年")}
    }
    Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
     if(clearing)Text("清除后${cleanLabel}将留空。",modifier=Modifier.fillMaxWidth().padding(8.dp).testTag("$tag-stage-clear"))
     else when(stage){
      DateStage.YEAR->YearChoices(tag,month.year,selectedYear,yearPage,{yearPage=it}){target->
       selectedYear=target;displayedMillis=YearMonth.of(target,month.monthValue).atDay(1).choiceMillis();yearPage=0
       // Do not clamp 29/30/31 into a different date after changing the year or month.
       if(precision!="year"){selectedMonth=null;selectedMillis=null;go(DateStage.MONTH)}
      }
      DateStage.MONTH->Column(Modifier.fillMaxWidth().testTag("$tag-stage-month")){
       Text("选择月份",modifier=Modifier.padding(8.dp),style=MaterialTheme.typography.labelLarge)
       if(selectedYear==null)Text("请先选择年份",modifier=Modifier.padding(horizontal=8.dp),style=MaterialTheme.typography.bodySmall)
       for(row in 0..3)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        for(number in row*3+1..row*3+3){
         val chosen=selectedMonth==YearMonth.of(month.year,number)
         FilterChip(enabled=selectedYear!=null,selected=chosen,onClick={
          displayedMillis=YearMonth.of(month.year,number).atDay(1).choiceMillis();selectedMonth=YearMonth.of(month.year,number);selectedMillis=null
          if(precision=="day")go(DateStage.DAY)
         },label={Text("${number}月")},modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("$tag-month-$number"))
        }
       }
      }
      DateStage.DAY->Column(Modifier.fillMaxWidth().testTag("$tag-stage-day")){
       val marker=monthMarkers?.invoke(month)
       ChoiceCalendar(tag,month,selectedDay,marker?.dates?:markedDates,onMonth={next->
        displayedMillis=next.atDay(1).choiceMillis();selectedYear=next.year;selectedMonth=next;selectedMillis=null
       },onPickMonth={selectedYear=month.year;go(DateStage.MONTH)},onDay={date->selectedMillis=date.choiceMillis()})
       if(marker?.loading==true)Text("正在更新日记日期标记…",Modifier.padding(horizontal=8.dp),style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
       if(marker?.failed==true)TextButton(onClick={marker.retry?.invoke()},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-markers-retry")){Text("日记日期标记暂时无法更新 · 重试",style=MaterialTheme.typography.bodySmall)}
       Text(selectedDay?.takeIf{YearMonth.from(it)==month}?.let{"已选 ${it.year}年${it.monthValue}月${it.dayOfMonth}日"}?:"请选择日期",modifier=Modifier.padding(horizontal=8.dp,vertical=4.dp),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
      }
     }
     if(!clearing&&nullable&&value.isNotBlank())TextButton(onClick={keyboard?.hide();clearing=true},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-clear")){Text("清除日期")}
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
     if(clearing||history.isNotEmpty()||(stage==DateStage.YEAR&&yearPage!=0))TextButton(onClick=back,modifier=Modifier.heightIn(min=48.dp).testTag("$tag-back")){Text("返回")}
     Spacer(Modifier.weight(1f))
     TextButton(onClick={open=false},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-cancel")){Text("取消")}
     TextButton(enabled=enabled&&(clearing||selectedValue!=null),onClick={
      val next=if(clearing)""else selectedValue
      if(enabled&&next!=null){keyboard?.hide();open=false;onChange(next)}
     },modifier=Modifier.heightIn(min=48.dp).testTag("$tag-confirm")){Text(if(clearing)"确认清除"else when(precision){"year"->"确认年份";"month"->"确认月份";else->"确认日期"})}
    }
   }
  }
 }
}

@Composable internal fun ChoiceTimeField(value:String,onChange:(String)->Unit,label:String,tag:String,enabled:Boolean=true,nullable:Boolean=true){
 val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
 var open by remember(tag,value,enabled){mutableStateOf(false)}
 ChoiceField(value,label,tag,enabled,"未填写",time=true){focus.clearFocus();keyboard?.hide();open=true}
 if(!open)return
 val cleanLabel=label.replace("（选填）","").replace("（可选）","")
 val initial=remember{runCatching{value.takeIf{it.matches(Regex("[0-9]{2}:[0-9]{2}"))}?.let(LocalTime::parse)}.getOrNull()?:LocalTime.now(ZoneId.of("Asia/Shanghai"))}
 val state=rememberTimePickerState(initialHour=initial.hour,initialMinute=initial.minute,is24Hour=true)
 var clearing by remember{mutableStateOf(false)}
 AlertDialog(onDismissRequest={open=false},containerColor=DiaryPaper,modifier=Modifier.semantics{testTagsAsResourceId=true}.testTag("$tag-dialog"),title={Text(if(clearing)"清除${cleanLabel}？"else cleanLabel)},
  text={if(clearing)Text("清除后${cleanLabel}将留空。")else Column(Modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)){
   TimePicker(state=state)
   if(nullable&&value.isNotBlank())TextButton(onClick={clearing=true},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-clear")){Text("清除时间")}
  }},confirmButton={TextButton(enabled=enabled,onClick={if(enabled){open=false;onChange(if(clearing)""else "${state.hour.toString().padStart(2,'0')}:${state.minute.toString().padStart(2,'0')}")}},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-confirm")){Text(if(clearing)"确认清除"else"确认")}},dismissButton={TextButton(onClick={open=false},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-cancel")){Text("取消")}})
}
