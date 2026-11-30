package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.RequestStamp

/** A navigation intention, never a saved photo, permission, or media session. */
internal data class AlbumViewerReturn(
    val scope: RequestStamp,
    val photoId: String,
    val date: String,
    val precision: String,
    val originScreen: Screen,
    val originId: String?,
    val originFilter: String,
) {
    private fun identity(value: RequestStamp) = value.copy(
        requestId = "", entityId = null, draftRevision = null,
        submitRevision = null, mediaGeneration = null,
    )

    fun sameIdentity(page: PageStamp) = identity(scope) == identity(page.scope)
    fun matchesOrigin(page: DiaryPage) = page.stamp?.let(::sameIdentity) == true &&
        page.screen == originScreen && page.id == originId && page.filter == originFilter
    fun matchesChild(page: DiaryPage) = page.stamp?.let(::sameIdentity) == true &&
        page.screen in setOf(Screen.ALBUM_EDITOR, Screen.ALBUM_DETAIL) && page.id == photoId
}

/** Bind only after navigation has created the child nonce; consume once before going back. */
internal class AlbumViewerReturns {
    private data class Pending(val child: PageStamp, val intent: AlbumViewerReturn, var reopen: Boolean = true)
    private var pending: Pending? = null

    fun bind(page: DiaryPage, intent: AlbumViewerReturn) {
        check(intent.matchesChild(page)) { "STALE_ALBUM_RETURN" }
        pending = Pending(checkNotNull(page.stamp), intent)
    }

    /** Only a validated receipt from this child may change the return destination. */
    fun acknowledged(page: DiaryPage, form: AlbumForm) {
        val saved = pending ?: return
        if (saved.child != page.stamp || !saved.intent.matchesChild(page) || form.id != saved.intent.photoId) return
        saved.reopen = form.method != "DELETE" && form.date == saved.intent.date && form.precision == saved.intent.precision
    }

    fun take(page: DiaryPage): AlbumViewerReturn? {
        val (child, intent, reopen) = pending ?: return null
        if (child != page.stamp) return null
        pending = null
        return intent.takeIf { reopen && it.matchesChild(page) }
    }
}
