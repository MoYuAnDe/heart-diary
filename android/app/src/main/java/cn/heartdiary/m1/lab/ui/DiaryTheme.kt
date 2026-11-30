package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import cn.heartdiary.m1.lab.*
import java.time.LocalDate

internal val DiaryCanvas=Color(0xFFFAF8F6)
internal val DiaryPaper=Color(0xFFFFFDFC)
internal val DiaryWhite=Color(0xFFFFFFFF)
internal val DiaryRose=Color(0xFFA45F6B)
internal val DiaryRoseSoft=Color(0xFFF3E5E7)
internal val DiarySage=Color(0xFF687763)
internal val DiarySageSoft=Color(0xFFE4EBE1)
internal val DiaryPingSoft=Color(0xFFF1DEDF)
internal val DiaryPingInk=Color(0xFF9C5965)
internal val DiaryRoseSurface=Color(0xFFFBF4F4)
internal val DiaryNoteBorder=Color(0xFFEADADC)
internal val DiaryInputBorder=Color(0xFFDDD5D0)
internal val DiaryMeta=Color(0xFF736C69)
internal val DiaryInk=Color(0xFF302B2A)
internal val DiarySecondary=Color(0xFF6D6561)
internal val DiaryLine=Color(0xFFE7DFDA)
internal val DiaryDivider=Color(0xFFEFE9E5)
internal val DiaryNavBorder=Color(0xFFEDE6E1)
internal val DiaryNavIdle=Color(0xFF79716C)
internal val DiaryHandle=Color(0xFFD8D0CB)
internal val DiaryOverlay=Color(0xFF27211F).copy(alpha=.32f)
internal val DiaryPlaceholder=Color(0xFF7A7370)
internal val DiaryCancel=Color(0xFF7B726D)

@Composable fun DiaryTheme(content:@Composable ()->Unit){
 MaterialTheme(colorScheme=lightColorScheme(primary=DiaryRose,onPrimary=DiaryPaper,primaryContainer=DiaryRoseSoft,onPrimaryContainer=DiaryRose,secondary=DiarySage,onSecondary=DiaryPaper,secondaryContainer=DiarySageSoft,onSecondaryContainer=DiarySage,background=DiaryCanvas,onBackground=DiaryInk,surface=DiaryPaper,onSurface=DiaryInk,surfaceVariant=Color(0xFFF7F2EF),surfaceTint=DiaryRose,surfaceDim=Color(0xFFE5DDD6),surfaceBright=DiaryPaper,surfaceContainerLowest=DiaryPaper,surfaceContainerLow=DiaryCanvas,surfaceContainer=Color(0xFFF7F2EF),surfaceContainerHigh=Color(0xFFF3ECE7),surfaceContainerHighest=Color(0xFFEEE5DE),onSurfaceVariant=DiarySecondary,outline=Color(0xFFC9BDB4),outlineVariant=DiaryLine,error=Color(0xFF994848),errorContainer=Color(0xFFF7E5E5)),
  typography=Typography(headlineLarge=TextStyle(fontFamily=FontFamily.SansSerif,fontWeight=FontWeight.Medium,fontSize=28.sp,lineHeight=36.4.sp),headlineMedium=TextStyle(fontSize=22.sp,lineHeight=31.9.sp,fontWeight=FontWeight.Medium),titleLarge=TextStyle(fontSize=20.sp,lineHeight=28.sp,fontWeight=FontWeight.Medium),titleMedium=TextStyle(fontSize=18.sp,lineHeight=26.1.sp,fontWeight=FontWeight.Medium),bodyLarge=TextStyle(fontSize=16.sp,lineHeight=28.sp),bodyMedium=TextStyle(fontSize=14.sp,lineHeight=22.4.sp),bodySmall=TextStyle(fontSize=13.sp,lineHeight=19.5.sp),labelLarge=TextStyle(fontSize=14.sp,lineHeight=22.4.sp,fontWeight=FontWeight.Medium),labelMedium=TextStyle(fontSize=14.sp,lineHeight=22.4.sp),labelSmall=TextStyle(fontSize=12.sp,lineHeight=18.sp,fontWeight=FontWeight.Normal)),
  shapes=Shapes(extraSmall=RoundedCornerShape(4.dp),small=RoundedCornerShape(12.dp),medium=RoundedCornerShape(16.dp),large=RoundedCornerShape(20.dp),extraLarge=RoundedCornerShape(24.dp)),content=content)
}
internal fun roleName(role:String?,profileName:String?=null)=cn.heartdiary.m1.lab.data.MemberNames.displayName(role,profileName,"未记录作者")
internal fun dateLabel(value:String):String=try{val d=LocalDate.parse(value);"${d.year}年${d.monthValue}月${d.dayOfMonth}日"}catch(_:Exception){value.ifBlank{"日期不详"}}
internal fun catalogLabel(catalogs:JSONObject?,collection:String,id:String):String {
 if(id.isBlank()||id=="null")return ""
 val options=catalogs?.optJSONArray(collection)
 if(options!=null)for(i in 0 until options.length()){val item=options.getJSONObject(i);if(item.optString("id")==id)return item.optString("label").ifBlank{"已选内容"}}
 return if(catalogs==null)"已选内容暂时无法加载，请重试"else"已选内容（历史资料暂缺）"
}
internal fun fieldText(j:JSONObject,key:String)=if(j.isNull(key))"" else j.optString(key)
internal fun draftStatus(d:DraftPresentation,formPending:Boolean=false):String=when{
 formPending->"输入内容尚未保存，请检查格式"
 !d.sourceCurrent->"这份草稿需要确认，原照片和待处理内容仍会保留"
 d.operation?.state=="ACK"&&d.row.lastAckRevision==d.row.localRevision->"已保存"
 d.operation==null&&d.row.remoteRevision!=null&&d.row.lastAckRevision==d.row.localRevision->""
 d.operation==null&&d.row.remoteRevision==null&&!d.hasContent->""
 d.operation!=null&&d.operation.submitRevision<d.row.localRevision->"草稿已保存，只有你能看到"
 else->operationStatus(d.operation?.state)
}
internal fun operationStatus(state:String?)=when(state){
 "PENDING"->"保存结果待确认"
 "CONFLICT"->"内容已发生变化，需要你确认"
 "CATALOG_REJECTED"->"心情词或表情包已不可用，请核对后更换"
 "AUTH_REQUIRED"->"需要重新验证身份，这台设备上的内容仍保留"
 "LOCAL_REVIEW"->"有内容需要你检查，原照片仍保留"
 "REVIEW_REQUIRED"->"这份草稿需要确认，尚未重新同步"
 "REJECTED"->"保存失败，请检查后再试"
 "ACK"->"已保存"
 else->"草稿已保存，只有你能看到"
}
@Composable internal fun Notice(text:String,warning:Boolean=false,modifier:Modifier=Modifier){
 Surface(modifier=modifier.fillMaxWidth(),color=if(warning)DiaryRoseSoft else DiarySageSoft,shape=RoundedCornerShape(12.dp)){Text(text,modifier=Modifier.padding(12.dp),style=MaterialTheme.typography.bodySmall,color=if(warning)DiaryRose else DiarySage)}
}
