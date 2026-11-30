package cn.heartdiary.m1.lab.ui

import androidx.compose.runtime.Composable
import cn.heartdiary.m1.lab.LabUi
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.PageStamp

internal data class EntrySavePresentation(
    val drawn: RequestStamp?,
    val confirmedSaved: Boolean,
    val enabled: Boolean,
    val label: String,
)

/** Exact eligibility formerly in AppNavigator. Never validate/rebuild a frozen request here. */
internal fun entrySavePresentation(p: PageStamp, s: DiaryPage, ui: LabUi, composing: Boolean = false): EntrySavePresentation {
    val d = checkNotNull(s.editor)
    val drawn = ui.stamp?.takeIf {
        it.entityId == d.row.draftId && it.draftRevision == d.row.localRevision && it.scopeNonce == p.scope.scopeNonce
    }
    val confirmedSaved = d.sourceCurrent && !s.formPending && d.operation?.state == "ACK" &&
        d.row.lastAckRevision == d.row.localRevision
    val enabled = !composing && !confirmedSaved && d.sourceCurrent &&
        d.operation?.state !in listOf("CONFLICT", "CATALOG_REJECTED", "REJECTED", "REVIEW_REQUIRED") &&
        !(d.operation != null && d.operation.state != "ACK" && d.operation.submitRevision < d.row.localRevision) &&
        !d.pendingSelection && !s.busy && !s.formPending && drawn != null
    val label = if (s.busy) "保存中…" else if (confirmedSaved) "已保存" else if (
        d.operation?.let { it.state in listOf("PENDING", "AUTH_REQUIRED", "LOCAL_REVIEW") && it.submitRevision == d.row.localRevision } == true
    ) "重试保存" else "保存日记"
    return EntrySavePresentation(drawn, confirmedSaved, enabled, label)
}

@Composable internal fun EntrySaveAction(
    repo: DiaryScreenModel, p: PageStamp, s: DiaryPage, ui: LabUi, act: PageAction,
    composing: () -> Boolean, validate: () -> Boolean, beforeSave: (() -> Unit) -> Unit,
) {
    val model = entrySavePresentation(p, s, ui, composing())
    SitesSaveButton(model.enabled, model.label) {
        if (composing() || !validate()) return@SitesSaveButton
        val captured = model.drawn ?: return@SitesSaveButton
        beforeSave { act { if (!composing()) repo.submitAndReturnHome(PageStamp(captured, p.nonce)) } }
    }
}
