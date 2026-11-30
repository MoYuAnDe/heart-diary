package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp

/** Only reading choices and positions; answers and permissions must be fetched again. */
internal data class QuestionHistoryReturn(
    val scope: RequestStamp,
    val childDate: String,
    val filter: String,
    val revealToday: Boolean,
    val draftsExpanded: Boolean,
    val scroll: Int,
    val loadedItems: Int,
    val loadedThroughDate: String?,
    val anchorDate: String?,
    val anchorOffset: Int,
) {
    private fun identity(value: RequestStamp) = value.copy(
        requestId = "", entityId = null, draftRevision = null,
        submitRevision = null, mediaGeneration = null,
    )
    fun sameIdentity(page: PageStamp) = identity(scope) == identity(page.scope)
    fun matchesOrigin(page: DiaryPage) = page.stamp?.let(::sameIdentity) == true &&
        page.screen == Screen.QUESTIONS && page.filter == filter
    fun matchesChild(page: DiaryPage) = page.stamp?.let(::sameIdentity) == true &&
        page.screen == Screen.QUESTION_DAY && page.id == childDate
    fun needsMore(view: QuestionView): Boolean {
        if (view.phase != "READY" || view.nextCursor == null || view.incomplete != (filter == "incomplete")) return false
        if (view.items.size < loadedItems) return true
        val oldest = view.items.map { it.getString("date") }.minOrNull()
        return loadedThroughDate != null && oldest != null && oldest > loadedThroughDate
    }
}

internal class QuestionHistoryReturns {
    private data class Pending(val child: PageStamp, val intent: QuestionHistoryReturn, var returning: Boolean = false)
    private var pending: Pending? = null

    fun bind(page: DiaryPage, intent: QuestionHistoryReturn) {
        check(intent.matchesChild(page)) { "STALE_QUESTION_RETURN" }
        pending = Pending(checkNotNull(page.stamp), intent)
    }

    /** Called at the existing clear boundary, before the next route is published. */
    fun leaving(page: DiaryPage) {
        val saved = pending ?: return
        if (saved.child == page.stamp && saved.intent.matchesChild(page)) saved.returning = true
        else pending = null
    }

    fun take(page: DiaryPage): QuestionHistoryReturn? {
        val saved = pending ?: return null
        pending = null
        return saved.intent.takeIf { saved.returning && it.matchesOrigin(page) }
    }
}
