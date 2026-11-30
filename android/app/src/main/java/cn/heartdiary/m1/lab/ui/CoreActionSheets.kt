package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun CoreActionSheet(title:String,onClose:()->Unit,content:@Composable ColumnScope.()->Unit){
 if(!LocalPrivateUiVisible.current)return
 ModalBottomSheet(onDismissRequest=onClose,containerColor=DiaryPaper,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)){
  Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp).semantics{testTagsAsResourceId=true},verticalArrangement=Arrangement.spacedBy(4.dp)){
   Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
    Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,color=DiaryInk)
    IconButton(onClick=onClose,modifier=Modifier.size(48.dp)){DiaryIcon("close","关闭",tint=DiarySecondary,size=20.dp)}
   }
   content();Spacer(Modifier.height(16.dp))
  }
 }
}
@Composable internal fun SheetAction(label:String,icon:String,tag:String,note:String?=null,destructive:Boolean=false,onClick:()->Unit){
 val tint=if(destructive)MaterialTheme.colorScheme.error else DiaryInk
 val iconTint=if(destructive)MaterialTheme.colorScheme.error else DiarySecondary
 Surface(onClick=onClick,color=Color.Transparent,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag(tag)){
  Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
   DiaryIcon(icon,tint=iconTint,size=20.dp)
   Spacer(Modifier.width(12.dp))
   Column(Modifier.weight(1f)){
    Text(label,style=MaterialTheme.typography.bodyLarge,color=tint)
    if(note!=null)Text(note,style=MaterialTheme.typography.bodySmall,color=DiarySecondary)
   }
   DiaryIcon("next",tint=DiaryMeta,size=18.dp)
  }
 }
}
