package cn.heartdiary.m1.lab.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import cn.heartdiary.m1.lab.data.PageMotion
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.PageTransition
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

internal data class EditorMotionOrigin(val pageNonce: String, val button: Rect) {
    fun matches(transition: PageTransition?) =
        transition?.motion == PageMotion.FORWARD && transition.fromNonce == pageNonce
}

internal data class EditorMotionFrame(val page: PageStamp, val panel: Rect, val button: Rect)

private fun GraphicsLayerScope.placeEditor(fraction: Float, panel: Rect, button: Rect) {
    if (useLayeredMotion && !panel.isEmpty && size.width > 0f && size.height > 0f) {
        val uniformScale = lerp(.88f, 1f, fraction)
        scaleX = uniformScale
        scaleY = uniformScale
        translationX = (button.center.x - panel.center.x) * (1f - fraction) * .25f
        translationY = size.height * .22f * (1f - fraction)
    } else {
        translationY = size.height * .55f * (1f - fraction)
    }
}

@Composable
internal fun SitesMotionEditorSurface(
    button: Rect,
    height: Dp,
    ready: Boolean,
    interactive: Boolean,
    onClose: () -> Unit,
    onPanelBounds: (Rect?) -> Unit,
    record: Modifier,
    backdrop: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val animations = ValueAnimator.areAnimatorsEnabled()
    val reveal = remember { Animatable(if (animations) 0f else 1f) }
    var panel by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(ready, animations) {
        if (!animations) reveal.snapTo(1f)
        else if (ready) reveal.animateTo(1f, MotionTokens.editor())
    }
    // Only capture a fully open sheet. An immediate back can return without a stale raster.
    val onBounds by rememberUpdatedState(onPanelBounds)
    LaunchedEffect(panel, reveal) {
        snapshotFlow { panel.takeUnless { it.isEmpty || reveal.value < .995f } }.collect { onBounds(it) }
    }
    DisposableEffect(Unit) { onDispose { onBounds(null) } }
    Box(Modifier.fillMaxSize()) {
        backdrop()
        val scrimInteraction = remember { MutableInteractionSource() }
        Box(Modifier.fillMaxSize().drawBehind { drawRect(DiaryOverlay.copy(alpha = DiaryOverlay.alpha * reveal.value)) }
            .clickable(interactionSource = scrimInteraction, indication = null, enabled = interactive, onClick = onClose).semantics {
                contentDescription = "关闭编辑，保留草稿"
            })
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(height)
            .onGloballyPositioned { panel = it.boundsInRoot() }) {
            Surface(Modifier.fillMaxSize().graphicsLayer {
                val fraction = reveal.value
                placeEditor(fraction, panel, button)
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = (fraction * 4f).coerceIn(0f, 1f)
            }.then(record), color = DiaryPaper, contentColor = DiaryInk, shadowElevation = 4.dp,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
                Column {
                    SitesSheetHandle(interactive, "editor-drag-handle", onClose)
                    Box(Modifier.weight(1f).graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = ((reveal.value - .24f) / .62f).coerceIn(0f, 1f)
                    }) { content() }
                }
            }
        }
    }
}

@Composable
internal fun SitesEditorExitLayer(
    frame: EditorMotionFrame,
    source: SitesBackdropController,
    ready: Boolean,
    visible: () -> Boolean,
    modifier: Modifier,
) {
    val leave = remember(frame.page) { Animatable(1f) }
    val canAnimate by rememberUpdatedState(ready)
    var root by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(frame.page) {
        try {
            // The accepted route is already live. The decision dialog may still be dismissing.
            if (withTimeoutOrNull(1500) { snapshotFlow { canAnimate }.first { it } } == true && visible()) {
                leave.animateTo(0f, MotionTokens.editorExit())
            }
        }
        finally { source.releaseFrame(frame.page.nonce) }
    }
    val density = LocalDensity.current
    Box(modifier.onGloballyPositioned { root = it.positionInRoot() }) {
        Box(Modifier.offset {
            IntOffset((frame.panel.left - root.x).roundToInt(), (frame.panel.top - root.y).roundToInt())
        }.size(with(density) { frame.panel.width.toDp() }, with(density) { frame.panel.height.toDp() })
            .graphicsLayer {
                val fraction = if (visible()) leave.value else 0f
                placeEditor(fraction, frame.panel, frame.button)
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = (fraction * 2f).coerceIn(0f, 1f)
            }) {
            source.Draw(paintCanvas = false)
        }
    }
}
