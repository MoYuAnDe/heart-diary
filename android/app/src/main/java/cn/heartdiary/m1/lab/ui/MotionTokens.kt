package cn.heartdiary.m1.lab.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

internal const val useLayeredMotion = true

internal object MotionTokens {
    const val ButtonMillis = 120
    const val IconMillis = 180
    const val ExpandMillis = 250
    const val PageMillis = 280
    const val PhotoMillis = 360
    const val EmotionMillis = 380
    const val MaxPageSnapshotPixels = 5_000_000L
    const val MaxSnapshotProgressChange = .12f
    private val settle = CubicBezierEasing(.22f, .72f, .16f, 1f)

    fun <T> button() = tween<T>(ButtonMillis, easing = LinearOutSlowInEasing)
    fun <T> icon() = tween<T>(IconMillis, easing = LinearOutSlowInEasing)
    fun <T> page() = tween<T>(PageMillis, easing = FastOutSlowInEasing)
    fun <T> ordinaryPage() = tween<T>(340, easing = settle)
    fun <T> editor() = tween<T>(380, easing = settle)
    fun <T> editorExit() = tween<T>(260, easing = FastOutSlowInEasing)
    fun <T> photo() = tween<T>(PhotoMillis, easing = FastOutSlowInEasing)
    fun <T> emotion() = tween<T>(EmotionMillis, easing = FastOutSlowInEasing)
    fun <T> footprintArrival() = tween<T>(780, easing = LinearEasing)
}

@Composable
internal fun Modifier.sitesPressFeedback(interactions: InteractionSource, pressedScale: Float = .97f): Modifier {
    val pressed by interactions.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) pressedScale else 1f, MotionTokens.button(), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
