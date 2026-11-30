package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** A destination keeps a full touch target without a filled, full-width button. */
@Composable internal fun DestinationRow(label:String,icon:String,tag:String,onClick:()->Unit){
 Surface(onClick=onClick,color=DiaryPaper,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag(tag)){
  Row(Modifier.padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
   DiaryIcon(icon,duotone=true);Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium);DiaryIcon("next",tint=DiarySecondary)
  }
 }
}
@Composable internal fun GroupHeading(label:String){Text(label,Modifier.padding(top=8.dp,bottom=2.dp),style=MaterialTheme.typography.titleMedium,color=DiarySecondary)}
