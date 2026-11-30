package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.heartdiary.m1.lab.data.*
import org.json.JSONObject

internal data class HomeCoupleMood(val emoji:String="",val label:String,val detail:String="",val confirmed:Boolean=false)

private fun JSONObject.moodText(key:String)=optString(key).takeUnless{it.isBlank()||it=="null"}.orEmpty()

/** A failed/stale read cannot establish that either person's today's slot is empty. */
internal fun homeCoupleMood(view:MoodView,role:String,actor:String,today:String):HomeCoupleMood {
 val confirmed=view.phase=="READY"&&today.isNotBlank()&&view.date==today&&view.today==today
 val row=if(view.phase in listOf("READY","STALE")&&view.date==today)view.rows.singleOrNull{it.moodText("role")==role&&it.moodText("date")==today}else null
 if(row!=null){
  val key=row.moodText("moodKey");val option=view.options.singleOrNull{it.moodText("moodKey")==key}
  return HomeCoupleMood(row.moodText("emoji").ifBlank{option?.moodText("emoji").orEmpty()},option?.moodText("label").orEmpty().ifBlank{"已记录心情"},if(confirmed)""else"暂未更新",confirmed)
 }
 if(confirmed)return HomeCoupleMood(label=if(role==actor)"记录我的心情"else"TA今天还没选心情",confirmed=true)
 return HomeCoupleMood(label=if(view.phase=="LOADING")"加载中…"else"暂时无法确认是否已记录")
}

/** Local input is an extra status line; it never becomes the saved couple summary. */
internal fun homeCoupleLocalMood(view:MoodView,form:MoodForm,drafts:List<JSONObject>,actor:String,today:String):String? {
 if(actor !in listOf("peng","ping")||today.isBlank())return null
 val active=form.role==actor&&form.date==today&&form.moodKey.isNotBlank()&&form.phase !in listOf("SAVED","DELETED")&&
  (form.pending||form.frozen!=null||form.message.isNotBlank())
 val cached=drafts.singleOrNull{it.moodText("role")==actor&&it.moodText("date")==today&&it.moodText("moodKey").isNotBlank()&&it.moodText("phase") !in listOf("SAVED","DELETED")}
 if(!active&&cached==null)return null
 val key=if(active)form.moodKey else checkNotNull(cached).moodText("moodKey")
 val option=view.options.singleOrNull{it.moodText("moodKey")==key}
 val choice=listOfNotNull(option?.moodText("emoji")?.takeIf{it.isNotBlank()},option?.moodText("label")?.takeIf{it.isNotBlank()}?:"已选心情").joinToString(" ")
 val phase=if(active)form.phase else checkNotNull(cached).moodText("phase")
 val frozen=if(active)form.frozen!=null else !checkNotNull(cached).isNull("frozen")
 val status=when(phase){
  "SENDING"->"保存中…"
  "REVIEW_REQUIRED"->"暂时无法确认心情是否保存成功"
  "CONFLICT"->"本机选择与已保存的心情不一致，请核对"
  "AUTH_REQUIRED"->"请重新验证身份"
  "FORBIDDEN"->"无权保存这条心情"
  "IDENTITY_CHANGED"->"设备绑定身份已变化，请核对后再继续"
  else->if(frozen)"暂时无法确认保存结果"else"尚未保存"
 }
 return "草稿：$choice · $status"
}

/** Both roles use the existing dated shared read; only the actor gets a write action. */
@Composable internal fun HomeCoupleMoods(repo:DiaryScreenModel,p:PageStamp,home:JSONObject,act:PageAction){
 val stored by repo.moods.home.collectAsState();val storedForm by repo.moods.state.collectAsState();val storedDrafts by repo.moods.localDrafts.collectAsState()
 val owns=repo.moods.owns(p);val view=if(owns)stored else MoodView();val form=if(owns)storedForm else MoodForm();val drafts=if(owns)storedDrafts else emptyList()
 val today=StoryReadingPolicy.today().toString();val actor=p.scope.accountKey
 val people=home.optJSONObject("couple")?.optJSONArray("profiles")?.let{a->(0 until a.length()).map{a.getJSONObject(it)}}.orEmpty()
 Column(Modifier.fillMaxWidth().testTag("home-moods"),verticalArrangement=Arrangement.spacedBy(6.dp)){
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
   Text("今天的我们",style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
  }
  Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(8.dp)){
   for(role in listOf("peng","ping")){
    val person=people.singleOrNull{it.moodText("role")==role}?:JSONObject().put("role",role)
    val name=person.moodText("name").ifBlank{roleName(role)};val mood=homeCoupleMood(view,role,actor,today);val own=role==actor
    val local=if(own)homeCoupleLocalMood(view,form,drafts,actor,today)else null
    Column(Modifier.weight(1f).testTag("home-mood-person-$role")){
     val content:@Composable ()->Unit={
      Column(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
       Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Text(name,style=MaterialTheme.typography.labelSmall,color=if(role=="peng")DiarySage else DiaryPingInk,maxLines=1,overflow=TextOverflow.Ellipsis)
        if(mood.emoji.isNotBlank())Text(mood.emoji,fontSize=20.sp,lineHeight=24.sp,modifier=Modifier.semantics{contentDescription=mood.label})
        Text(when(mood.label){"记录我的心情"->"选择心情";"TA今天还没选心情"->"TA 今天还没选";else->mood.label},modifier=Modifier.weight(1f).testTag("mood-row-$role"),style=MaterialTheme.typography.labelSmall,color=DiarySecondary,maxLines=1,overflow=TextOverflow.Ellipsis)
        if(own)DiaryIcon("down",size=12.dp,tint=DiaryMeta)
       }
       if(mood.detail.isNotBlank())Text(mood.detail,style=MaterialTheme.typography.labelSmall,color=DiarySecondary)
       if(local!=null)Text(local,style=MaterialTheme.typography.labelSmall,color=DiaryRose,modifier=Modifier.testTag("home-mood-local-$role"))
      }
     }
     if(own)Surface(onClick={act{repo.moods.openHomeSelector(p)}},modifier=Modifier.fillMaxWidth().testTag("home-my-mood").semantics{contentDescription="$name，我的今日心情，${mood.label}，点击记录或修改"},color=Color.Transparent,shape=RoundedCornerShape(12.dp),content=content)
     else Surface(modifier=Modifier.fillMaxWidth(),color=Color.Transparent,content=content)
    }
   }
  }
 }
}
