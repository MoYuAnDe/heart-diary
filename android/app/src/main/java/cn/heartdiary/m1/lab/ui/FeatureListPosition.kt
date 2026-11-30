package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

/** Keeps the selected row in the same viewport position even if saving changes its group. */
internal class FeatureListPosition(
 val scroll:ScrollState,
 private val repo:DiaryScreenModel,
 private val page:PageStamp,
 private val initial:DiaryPage
){
 var draftsOpen by mutableStateOf(initial.featureListReturn.draftsOpen)
 var restored by mutableStateOf(false)
 var laidOut by mutableStateOf(false)
 private var viewportTop=0f
 private var navigating=false
 private val rowTops=mutableMapOf<String,Int>()
 val viewport:Modifier get()=Modifier.onGloballyPositioned {viewportTop=it.positionInRoot().y;laidOut=true}
 fun row(id:String)=Modifier.onGloballyPositioned {rowTops[id]=(it.positionInRoot().y-viewportTop+scroll.value).roundToInt()}
 suspend fun restore(){
  // A READY page may still contain cached rows or only drafts. Wait for this
  // read to settle so a wish moved to another group is located in the new list.
  repo.state.first{it.stamp==page&&!it.busy}
  snapshotFlow{laidOut&&scroll.maxValue!=Int.MAX_VALUE}.first{it}
  withFrameNanos{}
  withFrameNanos{} // The settled rows have completed composition and layout.
  if(restored||navigating||!repo.current(page))return
  scroll.scrollTo(featureListRestoredScroll(initial.scroll,rowTops[initial.featureListReturn.anchor],initial.featureListReturn.anchorOffset,scroll.maxValue))
  restored=true
 }
 suspend fun save(anchor:String?=null){
  if(!repo.current(page)||anchor==null&&(!restored||navigating))return
  if(anchor!=null)navigating=true // Pause automatic bookmarks until this page is left.
  val chosen=anchor?.takeIf{rowTops.containsKey(it)}?:rowTops.entries.filter{it.value<=scroll.value}.maxByOrNull{it.value}?.key
   ?:rowTops.minByOrNull{it.value}?.key
  try{repo.featureListPosition(page,scroll.value,chosen,chosen?.let{rowTops.getValue(it)-scroll.value}?:0,draftsOpen)}
  catch(e:Exception){if(anchor!=null){navigating=false;restored=true};throw e}
 }
}

@Composable internal fun rememberFeatureListPosition(repo:DiaryScreenModel,p:PageStamp,s:DiaryPage):FeatureListPosition {
 val scroll=rememberScrollState(s.scroll)
 val position=remember(p.nonce){FeatureListPosition(scroll,repo,p,s)}
 LaunchedEffect(position){position.restore()}
 LaunchedEffect(position){
  snapshotFlow{Triple(position.restored,scroll.value,position.draftsOpen)}.distinctUntilChanged().collect {
   if(it.first)try{position.save()}catch(e:CancellationException){throw e}catch(_:Exception){/* A scroll bookmark must not crash the editor navigation. */}
  }
 }
 return position
}
