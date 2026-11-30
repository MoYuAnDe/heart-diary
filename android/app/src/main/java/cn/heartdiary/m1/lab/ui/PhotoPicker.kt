package cn.heartdiary.m1.lab.ui
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import cn.heartdiary.m1.lab.*
@Composable fun PhotoPicker(engine:LabEngine,stamp:RequestStamp,enabled:Boolean=true,onBegin:()->Unit={},tile:Boolean=false,modifier:Modifier=Modifier,onChanged:()->Unit={}){
 val scope=rememberCoroutineScope();val media=engine.media
 var pending by remember{mutableStateOf<RequestStamp?>(null)}
 var selection by remember{mutableStateOf<String?>(null)}
 var message by remember(stamp.accountKey,stamp.scopeNonce,stamp.entityId){mutableStateOf("")}
 val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->val captured=pending;val ticket=selection;pending=null;selection=null;if(captured!=null&&ticket!=null)scope.launch{try{if(uri==null){engine.discardPhotoSelection(captured,ticket);onChanged()}else if(media.pick(uri,captured,selectionId=ticket)){message="";onChanged()}}catch(_:Exception){if(engine.isCurrentMedia(captured)){message="照片读取失败，请重试。";onChanged()}}}}
 val open:()->Unit={onBegin();message="";val captured=stamp;scope.launch{try{val ticket=engine.beginPhotoSelection(captured);pending=captured;selection=ticket;onChanged();picker.launch(arrayOf("image/jpeg","image/png"))}catch(_:Exception){if(engine.isCurrentMedia(captured))message="最多可添加 9 张照片。"}}}
 Column(modifier){
  if(tile)OutlinedButton(enabled=enabled,onClick=open,shape=RoundedCornerShape(16.dp),border=null,contentPadding=PaddingValues(8.dp),modifier=Modifier.fillMaxWidth().aspectRatio(1f).drawBehind{
   val stroke=1.dp.toPx();val inset=stroke/2
   drawRoundRect(DiaryDivider,Offset(inset,inset),Size(size.width-stroke,size.height-stroke),CornerRadius(16.dp.toPx()),style=Stroke(stroke,pathEffect=PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(),3.dp.toPx()))))
  }.testTag("choose-image")){
   Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)){DiaryIcon("image-plus",size=22.dp,tint=DiarySecondary);Text("添加照片",style=MaterialTheme.typography.labelSmall,color=DiarySecondary)}
  }else OutlinedButton(enabled=enabled,onClick=open,modifier=Modifier.testTag("choose-image")){Text(if(enabled)"添加照片（最多 9 张）"else"已达到 9 张上限")}
  if(message.isNotEmpty())Text(message,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(top=4.dp).testTag("image-local-state"))
 }
}
