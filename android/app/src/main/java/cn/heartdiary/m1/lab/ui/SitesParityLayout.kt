package cn.heartdiary.m1.lab.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import cn.heartdiary.m1.lab.data.PageMotion
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.PageTransition

/** Sites V58 mobile gutters. Insets are consumed once by MainActivity, not here. */
internal fun sitesGutter(width: Dp): Dp = if (width < 414.dp) 20.dp else 24.dp

/** Only the current page's content can receive input or run effects. */
@Composable internal fun SitesPageMotion(
    modifier: Modifier,
    page: PageStamp?,
    transition: PageTransition?,
    backdrop: SitesBackdropController,
    enabled: Boolean,
    visibleNow: () -> Boolean,
    content: @Composable () -> Unit,
) {
    val motion = transition?.motion
    val animate = enabled && motion != null && ValueAnimator.areAnimatorsEnabled() && visibleNow()
    val layoutSign = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val back = motion == PageMotion.BACK
    val tab = motion == PageMotion.TAB
    val progress = remember(page?.nonce) { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(page?.nonce, enabled, animate) {
        if (!enabled) backdrop.clear()
        val capturedNonce = backdrop.metadata?.source?.nonce
        if (capturedNonce != transition?.fromNonce) backdrop.releaseFrame(capturedNonce)
        if (animate) progress.animateTo(1f, if (tab) MotionTokens.page() else MotionTokens.ordinaryPage())
        else progress.snapTo(1f)
        backdrop.releaseFrame(transition?.fromNonce)
    }
    val outgoing = animate && backdrop.metadata?.source?.nonce == transition?.fromNonce
    val layered = useLayeredMotion && outgoing && !tab
    Box(modifier.clipToBounds().background(DiaryCanvas)
        .then(if (enabled && ValueAnimator.areAnimatorsEnabled()) backdrop.recordFor(page) { progress.value } else Modifier)) {
        if (outgoing) backdrop.Draw(Modifier.zIndex(if (layered && back) 1f else 0f).graphicsLayer {
            val fraction = progress.value
            val travel = when {
                tab -> 0f
                layered && back -> .94f
                layered -> -.14f
                back -> .1f
                else -> -.1f
            }
            translationX = size.width * travel * layoutSign * fraction
        }.drawWithContent {
            drawContent()
            if (layered && !back) drawRect(DiaryInk.copy(alpha = .16f * progress.value))
        })
        Box(Modifier.fillMaxSize().graphicsLayer {
            val fraction = if (animate && visibleNow()) progress.value else 1f
            val travel = when {
                tab -> 0f
                layered && back -> -.14f
                layered -> .94f
                outgoing -> if (back) -.24f else .24f
                else -> if (back) -.085f else .085f
            }
            alpha = when {
                layered -> 1f
                tab && outgoing -> fraction
                !outgoing -> .86f + .14f * fraction
                else -> .16f + .84f * fraction
            }
            translationX = size.width * travel * layoutSign * (1f - fraction)
        }.background(DiaryCanvas).drawWithContent {
            drawContent()
            if (layered && back) drawRect(DiaryInk.copy(alpha = .16f * (1f - progress.value)))
        }) {
            content()
        }
    }
}

/** Status is painted over the page; appearing/disappearing never remeasures its body. */
@Composable internal fun SitesPageFrame(
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    refreshing: Boolean = false,
    notice: String = "",
    warning: Boolean = false,
    onDismissNotice: (() -> Unit)? = null,
    onRetryNotice: (() -> Unit)? = null,
    noticeBottomInset: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier) {
        Column(Modifier.fillMaxSize(), content = content)
        if (loading || refreshing) {
            LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .height(2.dp).testTag(if (loading) "page-loading" else "page-refreshing"))
        }
        if (notice.isNotBlank()) {
            SitesPageNotice(notice,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + noticeBottomInset)
                    .widthIn(max = 520.dp).fillMaxWidth().testTag("page-feedback"),
                warning = warning, onDismiss = onDismissNotice, onRetry = onRetryNotice)
        } else if (onRetryNotice != null) {
            // A dismissed explanation must not strand a failed refresh without an action.
            Surface(Modifier.align(Alignment.BottomEnd)
                .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + noticeBottomInset), color = DiaryWhite,
                shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, DiaryNoteBorder)) {
                TextButton(onClick = onRetryNotice, modifier = Modifier.heightIn(min = 48.dp)
                    .testTag("page-refresh-retry")) { Text("内容未更新 · 重试") }
            }
        }
    }
}

@Composable internal fun SitesPageNotice(
    message: String, modifier: Modifier = Modifier, warning: Boolean = false,
    onDismiss: (() -> Unit)? = null, onRetry: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(modifier.shadow(4.dp, shape).background(DiaryWhite, shape)
        .border(1.dp, if (warning) DiaryNoteBorder else DiaryLine, shape)
        .semantics { liveRegion = LiveRegionMode.Polite }
        .padding(start = 16.dp, end = if (onDismiss == null && onRetry == null) 16.dp else 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val textModifier = if (onDismiss == null && onRetry == null) Modifier else Modifier.weight(1f)
        Text(message, textModifier, style = MaterialTheme.typography.bodySmall,
            color = if (warning) MaterialTheme.colorScheme.error else DiaryInk)
        onRetry?.let { action ->
            TextButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp)
                .testTag("page-refresh-retry")) { Text("重试") }
        }
        onDismiss?.let { action ->
            IconButton(onClick = action, modifier = Modifier.size(48.dp)) {
                DiaryIcon("close", "关闭提示", tint = DiarySecondary)
            }
        }
    }
}

/** MainActivity owns safe area / IME insets. Its resized bounds pin this footer above the keyboard. */
@Composable internal fun SitesEditorLayout(
    scroll: ScrollState,
    modifier: Modifier = Modifier,
    footer: @Composable () -> Unit,
    onFooterHeightChanged: (Int) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier.background(DiaryPaper)) {
        // V58's sheet uses 20px at every mobile width; page gutters change at 414px.
        val gutter = if (maxWidth <= 820.dp) 20.dp else 24.dp
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).testTag("entry-editor")
                .padding(horizontal = gutter).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
            Surface(Modifier.fillMaxWidth().onSizeChanged { onFooterHeightChanged(it.height) }
                .testTag("editor-footer"), color = DiaryPaper) {
                Box(Modifier.padding(start = gutter, end = gutter, top = 8.dp,
                    bottom = if (LocalSitesSheetCompact.current) 8.dp else 16.dp)) { footer() }
            }
        }
    }
}

@Composable internal fun SitesSaveButton(enabled: Boolean, label: String, onSave: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Button(onClick = onSave, enabled = enabled, shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        interactionSource = interactions,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("submit")) {
        Row(Modifier.sitesPressFeedback(interactions), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(8.dp))
            DiaryIcon("pen", size = 17.dp)
        }
    }
}

/** Only layout/selection presentation; the caller filters active catalog IDs and owns persistence. */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SitesMoodChoices(
    options: List<Pair<String, String>>,
    selectedId: String,
    enabled: Boolean,
    tagPrefix: String,
    onSelect: (String) -> Unit,
) {
    // A 44dp visible chip retains a 48dp touch area; 4dp layout gaps become 8dp visual gaps.
    FlowRow(Modifier.fillMaxWidth().padding(vertical=2.dp).selectableGroup(),
        horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        options.forEach { (id,label) ->
            val chosen=id==selectedId
            Surface(color=if(chosen)DiaryRoseSoft else DiaryPaper,
                shape=RoundedCornerShape(50),border=BorderStroke(1.dp,if(chosen)DiaryRose else DiaryLine),
                modifier=Modifier.testTag("$tagPrefix-$id").selectable(chosen,enabled,Role.RadioButton){onSelect(if(chosen)""else id)}
                    .minimumInteractiveComponentSize().heightIn(min=44.dp).widthIn(min=48.dp)) {
                Box(Modifier.padding(horizontal=13.dp,vertical=9.dp),contentAlignment=Alignment.Center){
                    Text(label,style=MaterialTheme.typography.bodySmall,
                        color=if(chosen)DiaryRose else DiarySecondary)
                }
            }
        }
    }
}

/** The same hierarchy as DailyHome; data loading/ownership remains in the caller. */
@Composable internal fun SitesHomeLayout(
    scroll: ScrollState,
    modifier: Modifier = Modifier,
    greeting: @Composable () -> Unit,
    fromPartner: @Composable () -> Unit,
    composer: @Composable () -> Unit,
    write: @Composable () -> Unit,
    overview: @Composable () -> Unit,
    question: @Composable () -> Unit,
    recent: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier) {
        val gutter = sitesGutter(maxWidth)
        Column(Modifier.fillMaxSize().verticalScroll(scroll).testTag("home-screen")) {
            LocalSitesBrandHeader.current(gutter)
            Column(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(top = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                greeting()
                fromPartner()
                composer()
                write()
                overview()
                question()
                recent()
            }
        }
    }
}

@Composable internal fun SitesNotePrompt(onOpen: () -> Unit) {
    TextButton(onClick = onOpen, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .testTag("home-note-expand"), contentPadding = PaddingValues(vertical = 12.dp)) {
        Text("今天有什么话，想偷偷留给 TA？", Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium, color = DiarySecondary)
        Spacer(Modifier.width(8.dp))
        DiaryIcon("pen", tint = DiaryRose, size = 18.dp)
    }
}

/** Real diary card presentation, shared by home and story browsing. */
@Composable internal fun SitesStoryCardFrame(
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)?,
    header: @Composable RowScope.() -> Unit,
    body: String,
    bodyTag: String,
    maxLines: Int,
    bodyModifier: Modifier = Modifier,
    onBodyLayout: (androidx.compose.ui.text.TextLayoutResult) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier = modifier.fillMaxWidth().then(if(onOpen!=null)Modifier.clickable(onClick=onOpen)else Modifier), color = DiaryWhite,
        shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, DiaryLine), shadowElevation = 0.dp, tonalElevation = 0.dp) {
        Column(Modifier.padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically, content = header)
            if (body.isNotBlank()) Text(body, Modifier.padding(vertical = 20.dp).testTag(bodyTag).then(bodyModifier),
                style = MaterialTheme.typography.bodyLarge, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                onTextLayout = onBodyLayout)
            else Spacer(Modifier.height(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}
