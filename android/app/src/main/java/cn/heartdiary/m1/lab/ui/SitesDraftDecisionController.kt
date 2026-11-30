package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Only the state needed to decide whether to leave; this projection contains no diary body. */
internal data class SitesDraftDecisionPage(
    val stamp: PageStamp,
    val screen: Screen,
    val phase: String,
    val busy: Boolean,
    val id: String?,
    val hasEditor: Boolean,
    val newDraft: Boolean,
    val pendingSelection: Boolean,
)

internal data class SitesDraftDeleteCheck(val allowed: Boolean, val message: String = "", val canCheckSave: Boolean = false)
internal enum class SitesDraftDecisionKind { CLOSE, RESUME }
internal data class SitesDraftDecisionPrompt(
    val kind: SitesDraftDecisionKind,
    val owner: SitesDraftDecisionPage,
    val draftId: String,
    val requestedDate: String? = null,
    val canDelete: Boolean = false,
    val message: String = "",
    val canCheckSave: Boolean = false,
)
internal data class SitesDraftDecisionState(val prompt: SitesDraftDecisionPrompt? = null, val busy: Boolean = false)

/** The repository remains the authority for persistence, permissions and atomic deletion.
 * A prompt is advisory and is bound to the page that opened it. No operation is published here.
 */
internal class SitesDraftDecisionController(
    private val dispatch: (suspend () -> Unit) -> Unit,
    private val visible: () -> Boolean,
    private val page: () -> SitesDraftDecisionPage?,
    private val current: (PageStamp) -> Boolean,
    private val isDirty: () -> Boolean,
    private val prepare: suspend (PageStamp) -> Unit,
    private val candidates: suspend (PageStamp) -> List<String>,
    private val deletion: suspend (PageStamp, String) -> SitesDraftDeleteCheck,
    private val delete: suspend (PageStamp, String) -> Boolean,
    private val close: suspend (PageStamp) -> Unit,
    private val create: suspend (PageStamp, String?) -> Unit,
    private val resume: suspend (PageStamp, String) -> Unit,
    private val checkSave: suspend (PageStamp, String) -> Unit = { _, _ -> },
) {
    private val mutableState = MutableStateFlow(SitesDraftDecisionState())
    val state: StateFlow<SitesDraftDecisionState> = mutableState
    val hasPrompt: Boolean get() = mutableState.value.prompt != null
    val busy: Boolean get() = mutableState.value.busy

    private fun publish(prompt: SitesDraftDecisionPrompt?) {
        mutableState.value = mutableState.value.copy(prompt = prompt)
    }

    private fun sameIdentity(before: PageStamp, after: PageStamp): Boolean {
        val a = before.scope; val b = after.scope
        return a.accountKey == b.accountKey && a.deviceId == b.deviceId && a.sessionGeneration == b.sessionGeneration &&
            a.scopeNonce == b.scopeNonce && a.datasetEpoch == b.datasetEpoch
    }

    private fun ownsPage(owner: SitesDraftDecisionPage): Boolean = current(owner.stamp) &&
        page()?.let {
            current(it.stamp) && it.stamp.nonce == owner.stamp.nonce && sameIdentity(owner.stamp, it.stamp) &&
                it.stamp.scope.mediaGeneration == owner.stamp.scope.mediaGeneration &&
                it.screen == owner.screen && it.id == owner.id
        } == true

    private fun active(owner: SitesDraftDecisionPage): Boolean = visible() && ownsPage(owner)

    fun pageChanged() {
        if (busy) return
        mutableState.value.prompt?.let { if (!ownsPage(it.owner)) publish(null) }
    }

    fun cancel() {
        if (visible() && !busy) publish(null)
    }

    private fun run(action: suspend () -> Unit) {
        if (!visible() || busy) return
        // The navigator can reject a dispatch while the privacy gate is closed.
        // Set busy only once the action actually starts, not when it is requested.
        dispatch {
            if (!visible() || busy) return@dispatch
            mutableState.value = mutableState.value.copy(busy = true)
            try { action() }
            finally {
                mutableState.value = mutableState.value.copy(busy = false)
                pageChanged()
            }
        }
    }

    private suspend fun prepared(owner: SitesDraftDecisionPage): SitesDraftDecisionPage? {
        if (!active(owner)) return null
        val before = page() ?: return null
        if (before.screen != Screen.EDITOR || before.phase != "READY" || !before.hasEditor ||
            before.busy || before.pendingSelection) return null
        prepare(owner.stamp)
        return page()?.takeIf {
            active(owner) && it.phase == "READY" && it.hasEditor && !it.busy && !it.pendingSelection
        }
    }

    fun requestClose() = run {
        if (hasPrompt) return@run
        val owner = page() ?: return@run
        if (!active(owner) || owner.screen != Screen.EDITOR || owner.busy || owner.pendingSelection) return@run
        // A failed initial load has no editable form to discard, but must still be closable.
        if (!owner.hasEditor) { close(owner.stamp); return@run }
        val ready = prepared(owner) ?: return@run
        val id = ready.id ?: return@run
        val dirty = isDirty()
        if (!dirty && !ready.newDraft) { close(ready.stamp); return@run }
        val check = deletion(ready.stamp, id)
        if (!active(ready)) return@run
        val prompt = SitesDraftDecisionPrompt(SitesDraftDecisionKind.CLOSE, ready, id,
            canDelete = check.allowed, message = if (check.allowed) "" else check.message, canCheckSave = check.canCheckSave)
        if (dirty || !check.allowed) { publish(prompt); return@run }
        // An untouched new form should not accumulate empty local drafts.
        remove(prompt, alreadyPrepared = true)
    }

    fun requestCreate(date: String? = null) = run {
        if (hasPrompt) return@run
        val owner = page() ?: return@run
        if (!active(owner) || owner.screen == Screen.EDITOR || owner.busy) return@run
        val candidate = candidates(owner.stamp).firstOrNull()
        if (!active(owner)) return@run
        if (candidate == null) { create(owner.stamp, date); return@run }
        val check = deletion(owner.stamp, candidate)
        if (!active(owner)) return@run
        publish(SitesDraftDecisionPrompt(SitesDraftDecisionKind.RESUME, owner, candidate, date,
            check.allowed, if (check.allowed) "" else check.message, check.canCheckSave))
    }

    fun keepForLater() = run {
        val prompt = mutableState.value.prompt?.takeIf { it.kind == SitesDraftDecisionKind.CLOSE } ?: return@run
        val ready = prepared(prompt.owner) ?: return@run
        close(ready.stamp)
        publish(null)
    }

    fun resume() = run {
        val prompt = mutableState.value.prompt?.takeIf { it.kind == SitesDraftDecisionKind.RESUME } ?: return@run
        if (!validCandidate(prompt)) return@run
        val latest = page()?.takeIf { active(prompt.owner) } ?: return@run
        resume(latest.stamp, prompt.draftId)
        publish(null)
    }

    fun checkSaveResult() = run {
        val prompt = mutableState.value.prompt?.takeIf { it.canCheckSave } ?: return@run
        val ready = if (prompt.kind == SitesDraftDecisionKind.CLOSE) prepared(prompt.owner)
            else if (validCandidate(prompt)) page()?.takeIf { active(prompt.owner) } else null
        if (ready == null) return@run
        val check = deletion(ready.stamp, prompt.draftId)
        if (!active(ready)) return@run
        if (!check.canCheckSave) {
            publish(prompt.copy(canDelete = check.allowed, canCheckSave = false, message = check.message))
            return@run
        }
        publish(null)
        checkSave(ready.stamp, prompt.draftId)
    }

    fun discard() = run {
        val prompt = mutableState.value.prompt?.takeIf { it.kind == SitesDraftDecisionKind.CLOSE } ?: return@run
        val ready = prepared(prompt.owner) ?: return@run
        remove(prompt.copy(owner = ready), alreadyPrepared = false)
    }

    fun restart() = run {
        val prompt = mutableState.value.prompt?.takeIf { it.kind == SitesDraftDecisionKind.RESUME } ?: return@run
        if (!validCandidate(prompt)) return@run
        val latest = page()?.takeIf { active(prompt.owner) } ?: return@run
        remove(prompt.copy(owner = latest), alreadyPrepared = false)
    }

    private suspend fun validCandidate(prompt: SitesDraftDecisionPrompt): Boolean {
        if (!active(prompt.owner)) return false
        val eligible = prompt.draftId in candidates(prompt.owner.stamp)
        if (!active(prompt.owner)) return false
        if (!eligible) publish(prompt.copy(canDelete = false, canCheckSave = false,
            message = "这份暂存已有变化，请取消后重新打开核对；原内容和保存请求仍保留。"))
        return eligible
    }

    private suspend fun remove(prompt: SitesDraftDecisionPrompt, alreadyPrepared: Boolean) {
        if (!active(prompt.owner)) return
        // requestClose just obtained this advisory check; all explicit discard/restart
        // choices re-read it. delete() still performs the final Room transaction check.
        val check = if (alreadyPrepared) SitesDraftDeleteCheck(prompt.canDelete, prompt.message, prompt.canCheckSave)
            else deletion(prompt.owner.stamp, prompt.draftId)
        if (!active(prompt.owner)) return
        if (!check.allowed) {
            publish(prompt.copy(canDelete = false, canCheckSave = check.canCheckSave, message = check.message.ifBlank { "保存结果尚未确认，请保留原稿并核对原操作。" }))
            return
        }
        val deleting = page()?.takeIf { active(prompt.owner) } ?: return
        if (!delete(deleting.stamp, prompt.draftId)) {
            if (active(prompt.owner)) publish(prompt.copy(canDelete = false, canCheckSave = false,
                message = "这份暂存已有变化，暂时不能移除。原内容仍保留，请先核对保存结果。"))
            return
        }
        // Successful deletion renews the page nonce and media generation. Do not
        // navigate with the old stamp, or with a different account/session's stamp.
        val latest = page()?.takeIf { sameOwnerAfterDeletion(deleting, it) } ?: return
        publish(null)
        if (prompt.kind == SitesDraftDecisionKind.CLOSE) close(latest.stamp)
        else create(latest.stamp, prompt.requestedDate)
    }

    private fun sameOwnerAfterDeletion(before: SitesDraftDecisionPage, after: SitesDraftDecisionPage): Boolean {
        return current(after.stamp) && before.screen == after.screen && before.id == after.id &&
            sameIdentity(before.stamp, after.stamp)
    }
}
