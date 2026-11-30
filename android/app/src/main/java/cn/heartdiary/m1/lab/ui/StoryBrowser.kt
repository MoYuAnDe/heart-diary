package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.heartdiary.m1.lab.data.*
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

private class CalendarJump(val section: CalendarDaySection)

@Composable internal fun ColumnScope.StoryBrowser(repo: DiaryScreenModel, p: PageStamp, s: DiaryPage, act: PageAction, inlinePending: @Composable () -> Unit = {}) {
    val newEntry=LocalSitesNewEntry.current
    val selection = StoryReadingPolicy.timeline(s.reading)
    val day = checkNotNull(StoryReadingPolicy.date(selection.timelineDay))
    val month = checkNotNull(StoryReadingPolicy.month(selection.month))
    val calendar = selection.calendar
    val coupleMember = p.scope.accountKey in listOf("peng", "ping")
    var quickLink by remember(p.nonce, day, calendar) { mutableStateOf<CalendarJump?>(null) }
    val reading by repo.diaryReads.story.collectAsState()
    val markers by repo.diaryReads.marks.collectAsState()
    val selected = reading.takeIf { it.nonce == p.nonce }?.dated ?: DiaryReadLane()
    val undated = reading.takeIf { it.nonce == p.nonce }?.undated ?: DiaryReadLane()
    val hasReferences = sequenceOf(s.rows, selected.rows, undated.rows).flatten()
        .any { fieldText(it, "stickerId").isNotBlank() || fieldText(it, "moodOptionId").isNotBlank() }
    LaunchedEffect(p.nonce, hasReferences) { if (hasReferences && repo.current(p)) repo.refreshCatalogs(p, announce = false) }
    LaunchedEffect(p.nonce, month) { repo.diaryReads.readMarks(p, month) }
    fun chooseDay(date: LocalDate) {
        if (date != day) quickLink = null
        act { repo.reading(p, selection.copy(calendar = true, month = YearMonth.from(date).toString(), day = date.toString(), timelineDay = date.toString())) }
    }
    fun chooseMonth(next: YearMonth) {
        if (next != month) quickLink = null
        val selectedDay = next.atDay(if (calendar) minOf(day.dayOfMonth, next.lengthOfMonth()) else 1)
        act { repo.reading(p, selection.copy(month = next.toString(), day = selectedDay.toString().takeIf { calendar }, timelineDay = selectedDay.toString())) }
    }
    var timeline by remember(p.nonce, day) { mutableStateOf<StoryDayRead?>(null) }
    var question by remember(p.nonce, day) { mutableStateOf(CalendarQuestionRead()) }
    var timelineLoading by remember(p.nonce, day) { mutableStateOf(true) }
    var timelineRetry by remember(p.nonce, day) { mutableIntStateOf(0) }
    var questionRetry by remember(p.nonce, day) { mutableIntStateOf(0) }
    fun retryTimeline() {
        timelineLoading = true
        timelineRetry++
    }
    fun retryQuestion() {
        question = question.copy(loading = true, failed = false)
        questionRetry++
    }
    fun currentDay() = repo.current(p) && repo.state.value.screen == Screen.STORIES &&
        repo.state.value.reading.calendar && repo.state.value.reading.timelineDay == day.toString()
    LaunchedEffect(p.nonce, calendar, day, timelineRetry, s.refreshing) {
        if (!calendar) return@LaunchedEffect
        timelineLoading = true
        if (s.refreshing) return@LaunchedEffect
        val value = repo.storyDay(p, day.toString())
        if (currentDay()) {
            timeline = value
            timelineLoading = false
        }
    }
    LaunchedEffect(p.nonce, calendar, day, questionRetry, s.refreshing) {
        if (!calendar || !coupleMember) return@LaunchedEffect
        question = question.copy(loading = true, failed = false)
        if (s.refreshing) return@LaunchedEffect
        try {
            val reply = repo.request(p, "/api/v2/questions?date=$day")
            if (currentDay()) {
                question = when {
                    reply.status == 200 -> calendarQuestionRead(reply.body, day.toString(), p.scope.accountKey)
                    reply.status == 400 && reply.body.optString("code") == "FUTURE_DATE" -> CalendarQuestionRead(loading = false)
                    else -> CalendarQuestionRead(loading = false, failed = true)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (currentDay()) question = CalendarQuestionRead(loading = false, failed = true)
        }
    }
    val notesHaveSticker = timeline?.notes?.any { fieldText(it, "stickerId").isNotBlank() } == true
    LaunchedEffect(p.nonce, notesHaveSticker) { if (notesHaveSticker && repo.current(p)) repo.refreshCatalogs(p, announce = false) }
    val showUndated = (!calendar || day == StoryReadingPolicy.today()) && markers[month]?.marks?.undatedCount != 0L
    LaunchedEffect(p.nonce, s.storyFolds.undated, showUndated) {
        if (s.storyFolds.undated && showUndated && undated.window == null) repo.diaryReads.refreshStory(p, undated = true)
    }
    val keys = buildList {
        add("sites-brand-header")
        add("story-heading")
        add(if (calendar) "story-calendar" else "story-filters")
        add("story-context")
        if (calendar) {
            if (coupleMember) add(CalendarDaySection.QUESTION.anchor)
            add(CalendarDaySection.NOTES.anchor)
            add("story-calendar-diaries")
        }
        addAll(selected.rows.map { "entry-row-${it.getString("id")}" })
        add("story-pager")
        if (showUndated) {
            add("story-undated")
            if (s.storyFolds.undated) {
                addAll(undated.rows.map { "undated-entry-${it.getString("id")}" })
                add("story-undated-pager")
            }
        }
        add("story-bottom")
    }
    val list = key(p.nonce) { rememberLazyListState(keys.indexOf(s.storyAnchor).coerceAtLeast(0), s.scroll) }
    val restoreTarget = remember(p.nonce) { s.storyAnchor to s.scroll }
    var restored by remember(p.nonce) { mutableStateOf(restoreTarget.first == null) }
    val notesReady = !timelineLoading && !s.refreshing
    val questionReady = !question.loading && !s.refreshing
    // On short days, the first visible item can precede the detail that the user opened.
    // Wait for the rows below the saved anchor so the list can restore its original offset.
    val restoreReady = !calendar || notesReady && (!coupleMember || questionReady) && !selected.loading &&
        (!showUndated || !s.storyFolds.undated || !undated.loading)
    LaunchedEffect(p.nonce, keys, selected.loading, undated.loading, restoreReady) {
        if (!restored) {
            val target = keys.indexOf(restoreTarget.first)
            if (target >= 0 && restoreReady) { list.scrollToItem(target, restoreTarget.second); restored = true }
            else if (target < 0 && !selected.loading && (!s.storyFolds.undated || !undated.loading)) restored = true
        }
    }
    val requestedJump = quickLink
    val jumpReady by rememberUpdatedState(when (requestedJump?.section) {
        CalendarDaySection.NOTES -> notesReady
        CalendarDaySection.QUESTION -> questionReady
        null -> false
    })
    LaunchedEffect(list, requestedJump) {
        val request = requestedJump ?: return@LaunchedEffect
        try {
            snapshotFlow { restored && jumpReady }.first { it }
            if (quickLink === request && currentDay()) {
                list.animateScrollToItem(keys.indexOf(request.section.anchor))
            }
        } finally {
            if (quickLink === request) quickLink = null
        }
    }
    fun anchor() = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }?.key as? String
    var appliedReselection by remember(p.nonce) { mutableLongStateOf(0) }
    RegisterSitesTabViewport(repo,p) {
        if (repo.state.value.tabReselection != appliedReselection) TabViewport(0)
        else if (restored) anchor()?.let { TabViewport(list.firstVisibleItemScrollOffset, it) }
        else null
    }
    LaunchedEffect(p.nonce, s.tabReselection) {
        if (s.tabReselection > 0 && repo.current(p)) {
            quickLink = null
            restored = true
            list.scrollToItem(0)
            appliedReselection = s.tabReselection
        }
    }
    LaunchedEffect(p.nonce, day, list) {
        snapshotFlow { Triple(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, anchor()) }
            .distinctUntilChanged().collectLatest { (_, offset, target) ->
                delay(140)
                if (restored) repo.storyPosition(p, day.toString(), offset, target)
            }
    }
    fun open(id: String, target: Screen = Screen.DETAIL) {
        act { repo.openStoryContent(p, day.toString(), list.firstVisibleItemScrollOffset, target, id, anchor()) }
    }
    val datedEnd by remember(list) { derivedStateOf { list.layoutInfo.visibleItemsInfo.any { it.key == "story-pager" } } }
    val undatedEnd by remember(list) { derivedStateOf { list.layoutInfo.visibleItemsInfo.any { it.key == "story-undated-pager" } } }
    LaunchedEffect(p.nonce, selected.cursor, selected.loading, selected.failed, datedEnd) {
        if (datedEnd && selected.cursor != null && !selected.loading && !selected.failed) act { repo.diaryReads.moreStory(p) }
    }
    LaunchedEffect(p.nonce, undated.cursor, undated.loading, undated.failed, undatedEnd) {
        if (undatedEnd && undated.cursor != null && !undated.loading && !undated.failed) act { repo.diaryReads.moreStory(p, undated = true) }
    }
    LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth().testTag("stories-list"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item("sites-brand-header") { LocalSitesBrandHeader.current(0.dp) }
        item("story-heading") {
            SitesSectionHeading(
                if (calendar) "DAYS TO REMEMBER" else "THE STORY OF US",
                if (calendar) "把日子，慢慢收藏。" else "我们的故事",
                if (calendar) "每一个小圆点，都是认真喜欢过的痕迹。" else "那些不起眼的小事，后来都成了我们的故事。")
        }
        if (calendar) item("story-calendar") {
            SitesCalendarGrid(month, day, markers[month], ::chooseMonth, ::chooseDay, { act { repo.diaryReads.readMarks(p, month) } })
        } else item("story-filters") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SitesMonthControl(month, ::chooseMonth)
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = { act { repo.reading(p, selection.copy(favoritesOnly = !selection.favoritesOnly)) } },
                        shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, if (selection.favoritesOnly) DiaryRose else DiaryLine),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = DiaryWhite, contentColor = if (selection.favoritesOnly) DiaryRose else DiarySecondary),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-favorites").semantics { this.selected = selection.favoritesOnly }) {
                        DiaryIcon("couple-heart", size = 16.dp)
                        Spacer(Modifier.width(4.dp))
                        Text("只看收藏", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        item("story-context") {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                inlinePending()
                if (calendar) {
                    SitesCalendarDaySummary(day, timeline, question, coupleMember, requestedJump?.section,
                        onOpen = { quickLink = CalendarJump(it) }, onRetry = ::retryTimeline)
                } else {
                    if (selected.window != null && selected.rows.isEmpty() && !selected.loading && !selected.failed)
                        Text(if (selection.favoritesOnly) "这个月还没有收藏的日记。" else "这个月还没有日记。",
                            Modifier.testTag("reading-empty"), color = DiarySecondary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (calendar) {
            if (coupleMember) item(CalendarDaySection.QUESTION.anchor) {
                SitesCalendarQuestion(question, {
                    act {
                        repo.storyPosition(p, day.toString(), list.firstVisibleItemScrollOffset, anchor())
                        repo.go(p, Screen.QUESTION_DAY, day.toString())
                    }
                }, ::retryQuestion, answerModifier = { index, text ->
                    Modifier.actuallyVisible(repo, p, "calendar-question:$day:$index:${text.hashCode()}") {
                        repo.notifications.activityVisible(p, "question", day.toString())
                    }
                })
            }
            item(CalendarDaySection.NOTES.anchor) {
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    StoryCalendarNotes(repo, p, day, timeline, act, s.storyFolds.notes, ::retryTimeline)
                }
            }
            item("story-calendar-diaries") {
                val isToday = day == StoryReadingPolicy.today()
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { GroupHeading(if (isToday) "今天的日记" else "那天的日记") }
                        if (coupleMember) TextButton(onClick = {
                            act {
                                repo.storyPosition(p, day.toString(), list.firstVisibleItemScrollOffset, anchor())
                                if (newEntry != null) newEntry(day.toString()) else repo.newDraft(p, day.toString())
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("calendar-new-entry")) {
                            DiaryIcon("plus", size = 16.dp)
                            Spacer(Modifier.width(4.dp))
                            Text("记一笔")
                        }
                    }
                    if (selected.window != null && selected.rows.isEmpty() && !selected.loading && !selected.failed)
                        Text(if (isToday) "今天还没有日记。" else "这一天没有日记。", Modifier.testTag("reading-empty"), color = DiarySecondary,
                            style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        itemsIndexed(selected.rows, key = { _, row -> "entry-row-${row.getString("id")}" }) { index, row ->
            val date = StoryReadingPolicy.date(row.opt("date") as? String)
            if (calendar) CoreStoryCard(repo, p, row, s.catalogs, "entry-row-${row.getString("id")}", showDate = false, act = act) { open(row.getString("id")) }
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.width(40.dp).padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (index == 0 || selected.rows[index - 1].optString("date") != row.optString("date")) {
                        Text(date?.dayOfMonth?.toString().orEmpty(), fontFamily = FontFamily.Serif, fontSize = 22.sp, lineHeight = 28.sp, color = DiarySecondary)
                        Text(date?.monthValue?.let { "${it}月" }.orEmpty(), style = MaterialTheme.typography.labelSmall, color = DiarySecondary, maxLines = 1)
                    }
                }
                Box(Modifier.weight(1f)) { CoreStoryCard(repo, p, row, s.catalogs, "entry-row-${row.getString("id")}", showDate = false, act = act) { open(row.getString("id")) } }
            }
        }
        item("story-pager") { DiaryPageFooter(selected, "story-page", { act { repo.diaryReads.moreStory(p) } }, { act { repo.diaryReads.refreshStory(p) } }) }
        if (showUndated) {
            item("story-undated") {
                TextButton(onClick = { act { repo.storyFolds(p, day.toString(), repo.state.value.storyFolds.copy(undated = !s.storyFolds.undated)) } },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("story-undated-toggle")) {
                    Text(if (s.storyFolds.undated) "收起日期不详的日记" else markers[month]?.marks?.undatedCount?.let { "日期不详 · $it 篇" } ?: "日期不详的日记")
                    DiaryIcon(if (s.storyFolds.undated) "up" else "down")
                }
            }
            if (s.storyFolds.undated) {
                items(undated.rows, key = { "undated-entry-${it.getString("id")}" }) { row ->
                    CoreStoryCard(repo, p, row, s.catalogs, "entry-row-${row.getString("id")}", compact = true, act = act) { open(row.getString("id")) }
                }
                item("story-undated-pager") { DiaryPageFooter(undated, "story-undated-page", { act { repo.diaryReads.moreStory(p, undated = true) } }, { act { repo.diaryReads.refreshStory(p, undated = true) } }) }
            }
        }
        item("story-bottom") { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable private fun StoryCalendarNotes(repo: DiaryScreenModel, p: PageStamp, day: LocalDate, read: StoryDayRead?, act: PageAction,
    expanded: Boolean, onRetry: () -> Unit) {
    val isToday = day == StoryReadingPolicy.today()
    Text(if (isToday) "今天留下的话" else "那天留下的话", style = MaterialTheme.typography.bodyMedium, color = DiarySecondary)
    val notes = read?.notes
    when {
        read == null -> Text("正在加载小纸条…", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
        notes == null -> CalendarReadRetry("小纸条加载失败", onRetry)
        notes.isEmpty() -> Text(if (isToday) "今天还没有小纸条。" else "这一天没有小纸条。", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
        else -> {
            for (note in if (expanded) notes else notes.take(3)) key(p.nonce, day, note.getString("id")) {
                SitesCalendarNote(note, loadFull = {
                    readCalendarNote(note, day.toString()) { path ->
                        fun currentDay() = repo.current(p) && repo.state.value.screen == Screen.STORIES &&
                            repo.state.value.reading.calendar && repo.state.value.reading.timelineDay == day.toString()
                        check(currentDay()) { "STALE_PAGE_SCOPE" }
                        val reply = repo.request(p, path)
                        check(currentDay()) { "STALE_PAGE_SCOPE" }
                        reply
                    }
                }, bodyModifier = { displayed, visible ->
                    val identity = "calendar-note:${displayed.getString("id")}:${displayed.optLong("revision")}:${fieldText(displayed, "content").hashCode()}"
                    Modifier.actuallyVisible(repo, p, identity, enabled = visible) {
                        repo.notifications.contentVisible(p, "small_note", displayed)
                    }
                }, sticker = { displayed, bodyShown ->
                    NoteSticker(repo, p, displayed.getString("stickerId"),
                        onContentVisible = if (bodyShown) ({ repo.notifications.contentVisible(p, "small_note", displayed) }) else null,
                        readIdentity = "${displayed.getString("id")}:${displayed.optLong("revision")}", size = 88)
                })
            }
            if (notes.size > 3) TextButton(onClick = { act { repo.storyFolds(p, day.toString(), repo.state.value.storyFolds.copy(notes = !expanded)) } },
                modifier = Modifier.heightIn(min = 48.dp).testTag("story-notes-toggle")) {
                Text(if (expanded) "收起" else "还有 ${notes.size - 3} 条小纸条")
                DiaryIcon(if (expanded) "up" else "down")
            }
        }
    }
}

@Composable internal fun StoryDayChooser(day: LocalDate, today: LocalDate, diaryDates: Set<LocalDate> = emptySet(), monthMarkers: (@Composable (YearMonth) -> CalendarMarkers)? = null, onDay: (LocalDate) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("story-day-chooser")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = day.year > 1 || day.dayOfYear > 1, onClick = { onDay(day.minusDays(1)) }, modifier = Modifier.size(48.dp).testTag("story-prev-day")) { DiaryIcon("back", "前一天") }
            Box(Modifier.weight(1f)) { ChoiceDateField(day.toString(), { value -> StoryReadingPolicy.date(value)?.let(onDay) }, "日期", "story-date", markedDates = diaryDates, monthMarkers = monthMarkers) }
            IconButton(enabled = day.year < 9999 || day.dayOfYear < day.lengthOfYear(), onClick = { onDay(day.plusDays(1)) }, modifier = Modifier.size(48.dp).testTag("story-next-day")) { DiaryIcon("next", "后一天") }
        }
        if (day != today) TextButton(onClick = { onDay(today) }, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp).testTag("story-today")) { Text("回到今天") }
    }
}

@Composable internal fun DiaryPageFooter(read: DiaryReadLane, tag: String, onMore: () -> Unit, onRefresh: () -> Unit) {
    when {
        read.loading -> Text(if (read.more) "正在加载更多…" else "正在更新…", Modifier.testTag("$tag-loading"), style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
        read.failed -> Column {
            Text(when {
                read.more -> "没能加载更多日记。"
                read.rows.isNotEmpty() -> "更新失败，当前显示上次的内容。"
                else -> "日记暂时无法加载。"
            }, style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
            TextButton(onClick = if (read.more) onMore else onRefresh, modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-retry")) {
                Text("重试")
            }
        }
        read.cursor != null -> TextButton(onClick = onMore, modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-more")) { Text("加载更多") }
    }
}
