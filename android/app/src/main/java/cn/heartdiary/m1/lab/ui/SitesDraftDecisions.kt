package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import org.json.JSONObject

/** Missing metadata is not evidence that an older/published draft is a new entry. */
internal fun sitesUnpublishedDraftIds(rows: List<JSONObject>): List<String> = rows.mapNotNull { row ->
    row.optString("id").takeIf {
        it.isNotBlank() && row.has("remoteRevision") && row.isNull("remoteRevision") && row.optBoolean("hasChanges")
    }
}

@Composable internal fun rememberSitesDraftDecisions(
    repo: DiaryScreenModel,
    act: PageAction,
    isDirty: () -> Boolean,
    closeEditor: suspend (PageStamp) -> Unit,
    createDraft: suspend (PageStamp, String?) -> Unit,
): SitesDraftDecisionController {
    val action by rememberUpdatedState(act)
    val dirty by rememberUpdatedState(isDirty)
    val close by rememberUpdatedState(closeEditor)
    val create by rememberUpdatedState(createDraft)
    val visibleNow by rememberUpdatedState(LocalPrivateUiVisibleNow.current)
    val privateVisible by rememberUpdatedState(LocalPrivateUiVisible.current)
    val currentPage by repo.state.collectAsState()
    val controller = remember(repo) {
        SitesDraftDecisionController(
            dispatch = { action(it) }, visible = { privateVisible && visibleNow() },
            page = {
                val page = repo.state.value
                page.stamp?.let { stamp ->
                    SitesDraftDecisionPage(stamp, page.screen, page.phase, page.busy, page.id,
                        page.editor != null, page.editor?.row?.remoteRevision == null,
                        page.editor?.pendingSelection == true)
                }
            },
            current = repo::current, isDirty = { dirty() }, prepare = repo::prepareEditorDecision,
            candidates = { sitesUnpublishedDraftIds(repo.engine.pageContinueDrafts(it.scope)) },
            deletion = { p, id -> repo.localDraftDeletion(p, id).let { SitesDraftDeleteCheck(it.status == "DELETABLE", it.message, it.canCheckSave) } },
            delete = repo::deleteLocalDraft,
            close = { close(it) }, create = { p, date -> create(p, date) },
            resume = { p, id -> repo.go(p, Screen.EDITOR, id) },
            checkSave = { p, id ->
                val page = repo.state.value
                if (page.screen != Screen.EDITOR) repo.go(p, Screen.EDITOR, id)
                else page.editor?.takeIf { page.id == id && it.sourceCurrent && !it.pendingSelection }?.operation?.takeIf { it.canCheckSave }?.let {
                    repo.checkDiarySave(p, it.operationId, catalogRejected = it.state == "CATALOG_REJECTED")
                }
            },
        )
    }
    LaunchedEffect(currentPage.stamp, currentPage.screen, currentPage.id) { controller.pageChanged() }
    return controller
}

@Composable internal fun SitesDraftDecisionDialogs(controller: SitesDraftDecisionController) {
    val state by controller.state.collectAsState()
    if (!LocalPrivateUiVisible.current) return
    val prompt = state.prompt ?: return
    val closing = prompt.kind == SitesDraftDecisionKind.CLOSE
    AlertDialog(
        onDismissRequest = controller::cancel,
        modifier = Modifier.testTag(if (closing) "sites-draft-close-dialog" else "sites-draft-resume-dialog"),
        containerColor = DiaryPaper,
        title = { Text(if (closing) "要退出写作吗？" else "继续上次的草稿？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (closing) "现在离开，刚刚写的内容会先存为草稿。" else "接着写会恢复上次未发布的草稿。")
                if (prompt.message.isNotBlank()) Text(prompt.message, style = MaterialTheme.typography.bodySmall, color = DiaryRose)
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (closing) {
                    Button(onClick = controller::keepForLater, enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sites-draft-later")) { Text("保留草稿并退出") }
                    TextButton(onClick = controller::cancel, enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sites-draft-continue")) { Text("继续写") }
                    TextButton(onClick = controller::discard, enabled = !state.busy && prompt.canDelete,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sites-draft-discard")) { Text("放弃这次记录", color = DiarySecondary) }
                } else {
                    Button(onClick = controller::resume, enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sites-draft-resume")) { Text("接着写") }
                    TextButton(onClick = controller::restart, enabled = !state.busy && prompt.canDelete,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sites-draft-restart")) { Text("丢弃草稿并新建", color = DiarySecondary) }
                    TextButton(onClick = controller::cancel, enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sites-draft-cancel")) { Text("取消") }
                }
                if (prompt.canCheckSave) TextButton(onClick = controller::checkSaveResult, enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sites-draft-check-save")) { Text("检查保存结果") }
            }
        },
    )
}
