package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

@Composable internal fun HomeOverview(repo:DiaryScreenModel,p:PageStamp,home:JSONObject,act:PageAction){
 val today=StoryReadingPolicy.today().toString()
 val relationship=HomeOverviewPolicy.relationship(home)
 val currentMeeting by repo.homeLoads.meeting.collectAsState()
 val meeting=currentMeeting.takeIf{it.date==today}?:HomeMeetingRead()
 val next=meeting.meeting
 val meetingToday=meeting.known&&next?.days==0L
 val meetingValue=when{
  meeting.phase=="LOADING"->"读取中…"
  !meeting.known->"暂未获取"
  next==null->"约个见面日"
  next.days==0L->"今天见。"
  else->"还有${next.days}天"
 }
 val meetingDetail="暂未更新".takeIf{meeting.known&&meeting.phase in setOf("CACHED","FAILED")}.orEmpty()
 Surface(Modifier.fillMaxWidth().testTag("home-overview"),color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(24.dp),tonalElevation=0.dp){
  Column(Modifier.padding(horizontal=20.dp,vertical=if(meetingToday)8.dp else 12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(16.dp)){
   HomeOverviewTile("在一起",relationship.value,relationship.detail.takeUnless{relationship.value.matches(Regex("第[0-9]+天"))}.orEmpty(),"home-together",Modifier.weight(1f),numberSize=if(meetingToday)28.sp else 40.sp){act{repo.go(p,Screen.EVENTS)}}
   HomeOverviewTile(if(meetingToday)checkNotNull(next).title else "下次见面",meetingValue,meetingDetail,"home-meeting",Modifier.weight(1f),valueTag="home-meeting-value"){act{repo.go(p,Screen.EVENTS)}}
   IconButton(onClick={act{repo.go(p,Screen.EVENTS)}},modifier=Modifier.size(44.dp)){DiaryIcon("next",description="查看特别日子",size=16.dp,tint=DiaryMeta)}
  }
  if(meeting.known&&!meetingToday)Text(if(next==null)"下一次见面，等我们慢慢决定。"else"不必每天特别，但每天都有你。",style=MaterialTheme.typography.labelSmall,color=DiaryMeta)
  }
 }
}

@Composable private fun HomeOverviewTile(label:String,value:String,detail:String,tag:String,modifier:Modifier=Modifier,valueTag:String="",numberSize:TextUnit=40.sp,onOpen:()->Unit){
 Surface(onClick=onOpen,modifier=modifier.heightIn(min=48.dp).testTag(tag),color=Color.Transparent,shape=RoundedCornerShape(12.dp)){
  Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
   Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
    Text(label,style=MaterialTheme.typography.labelSmall,color=DiarySecondary,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
   }
   val number=Regex("[0-9]+").find(value)
   val styled=buildAnnotatedString{if(number==null)append(value)else{append(value.substring(0,number.range.first)+" ");withStyle(SpanStyle(fontSize=numberSize,fontFamily=FontFamily.Serif,fontWeight=FontWeight.Medium,color=DiarySecondary)){append(number.value)};append(" "+value.substring(number.range.last+1))}}
   Text(styled,modifier=Modifier.testTag(valueTag.ifBlank{"$tag-value"}).semantics{liveRegion=LiveRegionMode.Polite},style=if(number==null)MaterialTheme.typography.bodyMedium else MaterialTheme.typography.labelSmall.copy(lineHeight=if(numberSize==28.sp)39.2.sp else 46.sp),color=DiarySecondary)
   if(detail.isNotBlank())Text(detail,style=MaterialTheme.typography.labelSmall,color=DiarySecondary)
  }
 }
}
