package cn.heartdiary.m1.lab.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.PageStamp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first

/** An action failure is an occurrence, not just its visible text. */
internal data class PageFeedback(val sequence: Long = 0, val message: String = "") {
    fun next(message: String): PageFeedback = copy(sequence = sequence + 1, message = message)
}

internal class PageSuccess(val page: PageStamp, val message: String)

@Composable internal fun PageSuccessFeedback(
    successes: Flow<PageSuccess>, page: PageStamp?, allowed: Boolean,
    accepts: (PageStamp) -> Boolean, modifier: Modifier = Modifier,
) {
    val acceptsNow by rememberUpdatedState(accepts)
    var latest by remember(successes, allowed) { mutableStateOf<PageSuccess?>(null) }
    LaunchedEffect(successes, allowed) {
        if (allowed) successes.collect { if (acceptsNow(it.page)) latest = it }
    }
    LaunchedEffect(page?.nonce, latest) {
        if (latest?.let { !acceptsNow(it.page) } == true) latest = null
    }
    val shown = latest?.takeIf { allowed && page != null && it.page.nonce == page.nonce && it.page.scope.scopeNonce == page.scope.scopeNonce }
        ?: return
    val visibility = remember(shown) { MutableTransitionState(true) }
    LaunchedEffect(shown) {
        delay(1_650)
        visibility.targetState = false
        snapshotFlow { visibility.isIdle && !visibility.currentState }.first { it }
        if (latest === shown) latest = null
    }
    key(shown) {
        AnimatedVisibility(visibility, modifier, enter = EnterTransition.None, exit = fadeOut(MotionTokens.icon())) {
            SitesPageNotice(shown.message, Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp).testTag("page-success-feedback"))
        }
    }
}

@Composable internal fun rememberPageNoticeDismissal(
    pageNonce: String?, feedback: PageFeedback, notice: String, refreshFailed: Boolean, busy: Boolean,
): MutableState<Boolean> = remember(pageNonce, feedback, notice, refreshFailed, busy) { mutableStateOf(false) }
