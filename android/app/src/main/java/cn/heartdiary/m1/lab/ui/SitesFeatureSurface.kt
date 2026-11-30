package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable internal fun sitesFeatureRoleName(role:String):String {
    val people=LocalSitesProfiles.current
    val person=people?.let{array->(0 until array.length()).mapNotNull{array.optJSONObject(it)}
        .firstOrNull{it.optString("role")==role}}
    return cn.heartdiary.m1.lab.data.MemberNames.displayName(role,person?.optString("name"),"未记载")
}

/** Same-window feature overlay: the owning route decides when a successful flush may close it.
 * Content stays composed under MainActivity's opaque privacy gate; callers own scrolling.
 */
@Composable internal fun SitesFeatureSurface(
    title: String,
    description: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    sheet: Boolean = true,
    interactive: Boolean = true,
    tag: String = "sites-feature-surface",
    footer: (@Composable () -> Unit)? = null,
    headerActions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val visibleNow = LocalPrivateUiVisibleNow.current
    val enabled = interactive && LocalPrivateUiVisible.current
    val dismiss = { if (enabled && visibleNow()) onClose() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        LocalSitesBackdrop.current()
        Box(Modifier.fillMaxSize().background(DiaryOverlay)
            .clickable(onClick = dismiss)
            .semantics { contentDescription = "关闭$title，保留未提交内容" })
        Surface(
            Modifier.align(if (sheet) Alignment.BottomCenter else Alignment.Center)
                .widthIn(max = 560.dp).fillMaxWidth(if (sheet) 1f else .92f)
                .heightIn(max = maxHeight * if (sheet) .92f else .88f)
                .testTag(tag).semantics { paneTitle = title },
            color = DiaryPaper, tonalElevation = 0.dp, shadowElevation = 6.dp,
            shape = if (sheet) RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp) else RoundedCornerShape(24.dp),
        ) {
            Column(Modifier.fillMaxWidth()) {
                if (sheet) SitesSheetHandle(enabled, "$tag-handle", dismiss)
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, style = MaterialTheme.typography.titleLarge)
                        if (description.isNotBlank()) Text(description, style = MaterialTheme.typography.bodyMedium, color = DiaryMeta)
                    }
                    if (headerActions != null) headerActions()
                    IconButton(onClick = dismiss, enabled = enabled,
                        modifier = Modifier.size(48.dp).testTag("$tag-close")) {
                        DiaryIcon("close", "关闭$title", tint = DiarySecondary)
                    }
                }
                content()
                footer?.let { Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 16.dp)) { it() } }
            }
        }
    }
}

/** V58 drawers drag from the handle; scrolling form content must not dismiss a form. */
@Composable internal fun SitesSheetHandle(enabled:Boolean,tag:String,onClose:()->Unit) {
    val close by rememberUpdatedState(onClose)
    val visibleNow by rememberUpdatedState(LocalPrivateUiVisibleNow.current)
    Box(Modifier.fillMaxWidth().height(20.dp).testTag(tag).pointerInput(enabled) {
        var distance=0f
        detectVerticalDragGestures(onDragStart={distance=0f},onDragCancel={distance=0f},
            onDragEnd={if(enabled&&visibleNow()&&distance>48.dp.toPx())close();distance=0f}) {change,delta->
            if(enabled&&visibleNow()){change.consume();distance+=delta}
        }
    },contentAlignment=Alignment.TopCenter) {
        Box(Modifier.padding(top=8.dp).size(38.dp,4.dp).background(DiaryHandle,RoundedCornerShape(2.dp)))
    }
}
