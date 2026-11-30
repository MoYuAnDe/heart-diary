package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.LocalDraftDeletion
import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReadingPolicy
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@Composable
internal fun ColumnScope.DraftList(repo: DiaryScreenModel, p: PageStamp, s: DiaryPage, act: PageAction) {
    val scroll = rememberScrollState(s.scroll)
    LaunchedEffect(scroll.value) { if (repo.current(p)) repo.scroll(p, scroll.value) }
    val rows = remember(s.rows) { s.rows.associateBy { it.getString("id") } }
    val operations = remember(s.operations) { s.operations.groupBy { it.draftId } }
    val ids = remember(rows, operations) { pendingDiaryIds(s.operations, rows.keys) }
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 20.dp).testTag("conflicts-screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (ids.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 40.dp).testTag("pending-diary-count"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DiaryIcon("check", size = 24.dp, tint = DiarySage)
                Text("目前没有待确认的日记", style = MaterialTheme.typography.bodyLarge, color = DiarySecondary)
            }
        } else {
            Text(
                "${ids.size} 篇日记需要核对",
                Modifier.padding(vertical = 8.dp).testTag("pending-diary-count"),
                style = MaterialTheme.typography.bodySmall,
                color = DiarySecondary,
            )
        }
        for (id in ids) key(id) {
            PendingDiaryCard(repo, p, id, rows[id], operations[id].orEmpty(), act)
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PendingDiaryCard(repo: DiaryScreenModel, p: PageStamp, id: String, row: JSONObject?, operations: List<OutboxView>, act: PageAction) {
    val date = row?.optString("date")?.let(StoryReadingPolicy::date)?.toString()?.let(::dateLabel)
    val title = date ?: "日记"
    val lastOperation = operations.lastOrNull()
    val awaitingPhoto = row?.optBoolean("pendingSelection") == true
    val status = when {
        lastOperation != null -> operationStatus(lastOperation.state)
        awaitingPhoto -> "上次选择照片尚未完成"
        row?.optBoolean("locked") == true -> "暂时无法读取这份草稿，原记录已保留"
        else -> "需要核对这份草稿"
    }
    val summary = row?.optString("text").orEmpty().ifBlank {
        val photos = row?.optInt("photos") ?: 0
        if (photos > 0) "$photos 张照片" else if (row == null) "内容暂不可用" else "没有正文"
    }
    var deletion by remember(p.nonce, id, operations) {
        mutableStateOf<LocalDraftDeletion?>(null)
    }
    val action = when {
        deletion?.canCheckSave == true -> "检查保存结果"
        lastOperation == null && awaitingPhoto -> "继续编辑"
        else -> "查看这份草稿"
    }
    val blocked = if (operations.isEmpty() || deletion?.status == "DELETABLE") null
        else deletion?.message ?: "正在核对状态…"
    if (row != null && operations.isNotEmpty()) LaunchedEffect(p.nonce, id, operations) {
        deletion = try {
            repo.localDraftDeletion(p, id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LocalDraftDeletion("FAILED", "暂时无法核对删除条件，请重试。")
        }
    }
    Card(Modifier.fillMaxWidth().testTag("entry-row-$id"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = DiaryPaper), border = BorderStroke(1.dp, DiaryLine)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(summary, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(status, style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = DiaryLine)
            Button(onClick = { act { repo.go(p, Screen.EDITOR, id) } }, enabled = row != null && !row.optBoolean("locked"),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pending-diary-open-$id")) {
                Text(action)
            }
            if (row != null) {
                LocalDraftDeleteAction(repo, p, "diary", id, act,
                    pendingTarget = date?.let { "${it}的日记" } ?: "这篇日记",
                    pendingBlockedReason = blocked,
                ) { repo.go(p, Screen.EDITOR, id) }
            }
        }
    }
}
