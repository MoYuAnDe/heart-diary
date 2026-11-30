package cn.heartdiary.m1.lab.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.scale
import androidx.lifecycle.ViewModel
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.PageMotion
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.QuestionForm
import cn.heartdiary.m1.lab.data.QuestionView
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReadingPolicy
import cn.heartdiary.m1.lab.data.WishForm
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.sin

internal data class FeedbackReceipt(val id: String, val revision: Long) {
    fun matchesCompletedWish(row: JSONObject): Boolean =
        row.optString("id") == id && row.optLong("revision") == revision &&
            row.isNull("deletedAt") && wishIsCompleted(row)
}

internal fun WishForm.confirmedCompletion(result: WishForm): FeedbackReceipt? {
    val savedRevision = result.revision ?: return null
    if (id.isBlank() || result.id != id || result.phase != "SAVED" || !result.done ||
        result.frozen != null || savedRevision != (revision ?: 0) + 1
    ) return null
    if (revision != null) {
        val previous = remote ?: return null
        if (previous.optString("id") != id || previous.optLong("revision") != revision ||
            !previous.isNull("deletedAt") || wishIsCompleted(previous)
        ) return null
    }
    return FeedbackReceipt(id, savedRevision)
}

internal fun QuestionForm.confirmedAnswer(result: QuestionForm, view: QuestionView): FeedbackReceipt? {
    val id = result.answerId ?: return null
    val revision = result.revision ?: return null
    val day = view.day ?: return null
    if (result.phase != "SAVED" || result.frozen != null || id.isBlank() ||
        revision != (this.revision ?: 0) + 1 || result.assignmentId != assignmentId || result.date != date ||
        view.phase != "READY" || day.optString("id") != assignmentId || day.optString("date") != date ||
        day.optLong("ownRevision") != revision
    ) return null
    return FeedbackReceipt(id, revision)
}

/** In-memory account-session ledger retained across Activity configuration changes. */
internal class ImportantDateFeedback : ViewModel() {
    private var session: String? = null
    private var lastEntry: String? = null
    private val shown = mutableSetOf<Pair<LocalDate, String>>()

    fun updateSession(scopeNonce: String?) {
        if (session == scopeNonce) return
        session = scopeNonce
        lastEntry = null
        shown.clear()
    }

    fun takeForEntry(page: DiaryPage, today: LocalDate, allowed: Boolean): Set<String> {
        val stamp = page.stamp ?: return emptySet()
        if (stamp.scope.scopeNonce != session || page.screen != Screen.EVENTS ||
            page.phase != "READY" || stamp.nonce == lastEntry
        ) return emptySet()
        lastEntry = stamp.nonce
        if (!allowed || page.transition?.motion != PageMotion.FORWARD || page.notice.isNotBlank()) return emptySet()

        val date = today.toString()
        return buildSet {
            for (row in page.rows) {
                val id = row.optString("id")
                val display = row.optJSONObject("display")
                if (id.isNotBlank() && StoryReadingPolicy.date(row.opt("date") as? String) != null &&
                    row.isNull("deletedAt") && display?.optString("phase") == "today" &&
                    display.optString("targetDate") == date && shown.add(today to id)
                ) add(id)
            }
        }
    }
}

// Each uninterrupted foreground window can accept only its own action receipts.
internal val LocalEmotionFeedbackWindow = compositionLocalOf<Any?> { Unit }

@Composable
internal fun rememberEmotionFeedbackWindow(repo: DiaryScreenModel, page: PageStamp): () -> Any? {
    val window by rememberUpdatedState(LocalEmotionFeedbackWindow.current)
    val privateVisible by rememberUpdatedState(LocalPrivateUiVisible.current)
    val visibleNow by rememberUpdatedState(LocalPrivateUiVisibleNow.current)
    return remember(repo, page) {
        { window?.takeIf { privateVisible && visibleNow() && repo.current(page) } }
    }
}

/** Call from the page so hiding or moving the target cannot restart a consumed pulse. */
@Composable
internal fun rememberEmotionPulse(trigger: Any?, current: () -> Boolean): Modifier {
    if (trigger == null) return Modifier
    val visible = LocalPrivateUiVisible.current
    val window = LocalEmotionFeedbackWindow.current
    val startedIn = remember(trigger) { window }
    val sameWindow = window != null && window === startedIn
    val visibleNow by rememberUpdatedState(LocalPrivateUiVisibleNow.current)
    val isCurrent by rememberUpdatedState(current)
    val progress = remember(trigger) { Animatable(0f) }
    LaunchedEffect(trigger, visible, window) {
        if (sameWindow && visible && visibleNow() && isCurrent() && ValueAnimator.areAnimatorsEnabled() && progress.value == 0f) {
            progress.animateTo(1f, MotionTokens.emotion())
        } else {
            progress.snapTo(1f)
        }
    }
    return Modifier.drawWithContent {
        val fraction = progress.value
        if (fraction > 0f && fraction < 1f && sameWindow && visible && visibleNow() && isCurrent()) {
            scale(1f + .06f * sin(PI * fraction).toFloat()) { this@drawWithContent.drawContent() }
        } else drawContent()
    }
}
