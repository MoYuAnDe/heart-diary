package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.heartdiary.m1.lab.data.*
import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONObject

internal data class CalendarQuestionSummary(val date: String, val question: String, val answered: List<Boolean>)
internal data class CalendarQuestionAnswers(val assignmentId: String, val own: Int, val values: List<String?>)
internal data class CalendarQuestionRead(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val day: CalendarQuestionSummary? = null,
    val answers: CalendarQuestionAnswers? = null
)

internal enum class CalendarDaySection(val anchor: String) {
    NOTES("story-calendar-notes"),
    QUESTION("story-calendar-question")
}

/** Retain only a passive summary. Answer bodies and form state never enter this calendar projection. */
internal fun calendarQuestionSummary(body: JSONObject, day: String): CalendarQuestionSummary? {
    val selected = checkNotNull(StoryReadingPolicy.date(day))
    val today = checkNotNull(StoryReadingPolicy.date(body.getString("today")))
    check(body.has("day") && selected <= today)
    if (body.isNull("day")) return null
    val question = body.getJSONObject("day")
    check(question.getString("date") == day && question.getString("id").isNotBlank())
    val text = question.getString("question")
    check(text.isNotBlank())
    val answered = question.getJSONArray("answered")
    check(answered.length() == 2 && (0..1).all { answered.get(it) is Boolean })
    return CalendarQuestionSummary(day, text, (0..1).map(answered::getBoolean))
}

/** A calendar read uses only server-published answers, never the answer editor's private draft. */
internal fun calendarQuestionRead(body: JSONObject, day: String, actor: String): CalendarQuestionRead {
    check(actor in listOf("peng", "ping"))
    val summary = calendarQuestionSummary(body, day) ?: return CalendarQuestionRead(loading = false)
    val own = if (actor == "peng") 0 else 1
    val assigned = body.getJSONObject("day")
    val answers = assigned.getJSONObject("answers")
    check(answers.keys().asSequence().all { it in listOf("0", "1") })
    val values = (0..1).map { index ->
        val key = index.toString()
        val allowed = summary.answered[own] && summary.answered[index]
        if (!allowed) {
            check(!answers.has(key)) { "UNAUTHORIZED_CALENDAR_ANSWER" }
            null
        } else {
            val text = answers.opt(key)
            check(text is String && text.isNotBlank()) { "INCOMPLETE_CALENDAR_ANSWER" }
            text
        }
    }
    return CalendarQuestionRead(loading = false, day = summary,
        answers = CalendarQuestionAnswers(assigned.getString("id"), own, values))
}

@Composable internal fun SitesMonthControl(month: YearMonth, onMonth: (YearMonth) -> Unit, modifier: Modifier = Modifier) {
    var open by remember(month) { mutableStateOf(false) }
    Surface(onClick = { open = true }, color = DiaryWhite, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, DiaryLine),
        modifier = modifier.heightIn(min = 48.dp).testTag("story-month-select")) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${month.year} 年 ${month.monthValue} 月", style = MaterialTheme.typography.bodyMedium)
            DiaryIcon("down", "选择月份", size = 16.dp, tint = DiarySecondary)
        }
    }
    if (open) {
        var year by remember(month) { mutableIntStateOf(month.year) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { year-- }, enabled = year > 1, modifier = Modifier.testTag("story-month-year-prev")) { DiaryIcon("back", "上一年") }
                    Text("${year} 年", Modifier.weight(1f), textAlign = TextAlign.Center)
                    IconButton(onClick = { year++ }, enabled = year < 9999, modifier = Modifier.testTag("story-month-year-next")) { DiaryIcon("next", "下一年") }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (row in 0..3) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (number in row * 3 + 1..row * 3 + 3) {
                            val selected = year == month.year && number == month.monthValue
                            TextButton(onClick = { open = false; onMonth(YearMonth.of(year, number)) },
                                colors = ButtonDefaults.textButtonColors(containerColor = if (selected) DiaryRoseSoft else DiaryWhite),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("story-month-option-$number")
                                    .semantics { this.selected = selected }) {
                                Text("${number}月")
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("取消") } }
        )
    }
}

@Composable internal fun SitesCalendarGrid(
    month: YearMonth,
    selectedDay: LocalDate,
    read: DiaryMarksRead?,
    onMonth: (YearMonth) -> Unit,
    onDay: (LocalDate) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val today = StoryReadingPolicy.today()
    Surface(color = DiaryWhite, shape = RoundedCornerShape(24.dp), border = BorderStroke(1.dp, DiaryLine),
        shadowElevation = 1.dp, modifier = modifier.fillMaxWidth().testTag("sites-calendar")) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = month.year > 1 || month.monthValue > 1, onClick = { onMonth(month.minusMonths(1)) },
                    modifier = Modifier.testTag("calendar-prev-month")) { DiaryIcon("back", "上个月") }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    SitesMonthControl(month, onMonth)
                }
                IconButton(enabled = month.year < 9999 || month.monthValue < 12, onClick = { onMonth(month.plusMonths(1)) },
                    modifier = Modifier.testTag("calendar-next-month")) { DiaryIcon("next", "下个月") }
            }
            if (read?.entryCount != null) {
                Row(Modifier.align(Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                    Text("本月 ", style = MaterialTheme.typography.bodySmall, color = DiarySecondary, modifier = Modifier.alignByBaseline())
                    Text(read.entryCount.toString(), style = MaterialTheme.typography.titleLarge, color = DiaryRose,
                        modifier = Modifier.alignByBaseline().testTag("calendar-entry-count"))
                    Text(" 篇日记", style = MaterialTheme.typography.bodySmall, color = DiarySecondary, modifier = Modifier.alignByBaseline())
                    if (selectedDay != today || month != YearMonth.from(today)) {
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { onDay(today) }, contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.heightIn(min = 36.dp).testTag("calendar-today")) {
                            Text("今天", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            } else Text(if (read?.failed == true) "暂时无法加载本月记录" else "正在加载本月记录…",
                Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
            if (read?.failed == true) TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("calendar-marker-retry")) {
                Text("日期标记加载失败 · 重试", style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                for (day in listOf("一", "二", "三", "四", "五", "六", "日")) {
                    Text(day, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = DiarySecondary)
                }
            }
            Column {
                for (week in StoryReadingPolicy.cells(month.toString()).chunked(7)) Row(Modifier.fillMaxWidth()) {
                    for (date in week) {
                        val chosen = date == selectedDay
                        val isToday = date == today
                        Box(Modifier.weight(1f).heightIn(min = 48.dp).then(
                            if (date == null) Modifier else Modifier
                                .background(if (chosen) DiaryRose else DiaryWhite, RoundedCornerShape(14.dp))
                                .then(if (isToday && !chosen) Modifier.border(1.dp, DiaryRose.copy(alpha = .5f), RoundedCornerShape(14.dp)) else Modifier)
                                .clickable(role = Role.Button) { onDay(date) }
                                .testTag("calendar-day-$date")
                                .semantics { selected = chosen; contentDescription = dateLabel(date.toString()) }
                        ), contentAlignment = Alignment.Center) {
                            if (date != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(date.dayOfMonth.toString(), fontFamily = FontFamily.Serif, fontSize = 21.sp, lineHeight = 27.sp,
                                    color = if (chosen) DiaryWhite else if (isToday) DiaryRose else DiaryInk)
                                Row(Modifier.height(7.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    val count = read?.dayCounts?.get(date)?.coerceAtMost(2)?.toInt()
                                        ?: if (read?.marks?.dates?.contains(date) == true) 1 else 0
                                    repeat(count) { dot ->
                                        Box(Modifier.size(3.dp).background(if (chosen) DiaryWhite else DiaryRose.copy(alpha = .8f), CircleShape)
                                            .testTag("calendar-mark-$date-$dot"))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun SitesCalendarDaySummary(
    day: LocalDate,
    read: StoryDayRead?,
    question: CalendarQuestionRead,
    showQuestion: Boolean,
    opening: CalendarDaySection?,
    onOpen: (CalendarDaySection) -> Unit,
    onRetry: () -> Unit
) {
    val isToday = day == StoryReadingPolicy.today()
    val heading = if (isToday) "今天的我们" else "那天的我们"
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().testTag("calendar-day-summary")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(heading, style = MaterialTheme.typography.bodyMedium, color = DiarySecondary,
                modifier = Modifier.semantics { contentDescription = "${dateLabel(day.toString())}，$heading" })
            if (read == null) Text("正在加载心情…", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
            else if (read.moods == null) CalendarReadRetry("心情加载失败", onRetry)
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for (role in listOf("peng", "ping")) {
                    val mood = read.moods.singleOrNull { it.role == role }
                    val name = sitesFeatureRoleName(role)
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(name, color = if (role == "peng") DiarySage else DiaryRose, style = MaterialTheme.typography.bodySmall)
                        Text(mood?.emoji?.takeIf { it.isNotBlank() } ?: mood?.label?.takeIf { it.isNotBlank() } ?: "未记录",
                            fontSize = if (mood?.emoji?.isNotBlank() == true) 26.sp else 12.sp,
                            modifier = Modifier.testTag("story-mood-$role").semantics {
                                contentDescription = name + "，" + (mood?.label?.takeIf { it.isNotBlank() } ?: "未记录心情")
                            })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CalendarDayShortcut(
                    read?.notes?.let { "小纸条  ${it.size}" } ?: "小纸条",
                    "calendar-notes-shortcut", opening == CalendarDaySection.NOTES
                ) { onOpen(CalendarDaySection.NOTES) }
                if (showQuestion) CalendarDayShortcut(
                    if (question.loading || question.failed) "问答" else "问答  ${if (question.day != null) 1 else 0}",
                    "calendar-question-shortcut", opening == CalendarDaySection.QUESTION
                ) { onOpen(CalendarDaySection.QUESTION) }
            }
        }
    }
}

@Composable private fun CalendarDayShortcut(label: String, tag: String, opening: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = DiaryRose),
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag).semantics {
            if (opening) stateDescription = "正在定位"
        }) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(6.dp))
        if (opening) CircularProgressIndicator(Modifier.size(12.dp), color = DiaryRose, strokeWidth = 2.dp)
        else DiaryIcon("down", size = 12.dp, tint = DiaryRose)
    }
}

@Composable internal fun SitesCalendarQuestion(
    read: CalendarQuestionRead,
    onAnswer: () -> Unit,
    onRetry: () -> Unit,
    answerModifier: @Composable (Int, String) -> Modifier = { _, _ -> Modifier }
) {
    var answersOpen by remember(read.day?.date, read.answers?.assignmentId, read.answers?.own) { mutableStateOf(false) }
    var questionOpen by remember(read.day?.date, read.day?.question) { mutableStateOf(false) }
    var questionOverflow by remember(read.day?.date, read.day?.question) { mutableStateOf(false) }
    val isToday = read.day?.date == StoryReadingPolicy.today().toString()
    Surface(color = DiaryWhite, shape = RoundedCornerShape(24.dp), border = BorderStroke(1.dp, DiaryLine),
        modifier = Modifier.fillMaxWidth().testTag("calendar-question")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (isToday) "今晚聊什么" else "那天聊什么", style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
            when {
                read.loading -> Text("正在加载题目…", color = DiarySecondary, style = MaterialTheme.typography.bodySmall)
                read.failed -> CalendarReadRetry("题目加载失败", onRetry)
                read.day == null -> Text("这一天没有题目。", color = DiarySecondary, style = MaterialTheme.typography.bodySmall)
                else -> {
                    val answers = read.answers
                    val canRead = answers?.values?.getOrNull(answers.own)?.isNotBlank() == true
                    Text(read.day.question, style = MaterialTheme.typography.bodyLarge,
                        maxLines = if (answersOpen || questionOpen) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!answersOpen && !questionOpen) questionOverflow = it.hasVisualOverflow })
                    if (!answersOpen && (questionOpen || questionOverflow)) TextButton(onClick = { questionOpen = !questionOpen },
                        contentPadding = PaddingValues(0.dp), modifier = Modifier.heightIn(min = 44.dp).testTag("calendar-question-more")) {
                        Text(if (questionOpen) "收起问题" else "展开问题")
                    }
                    if (read.day.answered.all { it }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DiaryIcon("check", size = 14.dp, tint = DiarySage)
                            Text("你们都回答了", style = MaterialTheme.typography.bodySmall, color = DiarySage)
                        }
                    } else {
                        Text(when {
                            canRead -> if (isToday) "你已留下答案" else "你那天留下了答案"
                            read.day.answered.any { it } -> if (isToday) "TA 已经回答了，写下你的答案后就能看到。" else "你那天还没回答，补上以后就能看看 TA 的答案。"
                            else -> if (isToday) "还没有人回答。" else "当时留下了一道问题，但那天没有写下答案。"
                        }, style = MaterialTheme.typography.bodySmall, color = DiarySecondary)
                    }
                    if (canRead) {
                        TextButton(onClick = { answersOpen = !answersOpen }, contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("calendar-question-open")
                                .semantics { stateDescription = if (answersOpen) "已展开" else "已收起" }) {
                            Text(if (answersOpen) "收起答案" else if (isToday) "看看彼此的答案" else "看看那天怎么想的", Modifier.weight(1f),
                                textAlign = TextAlign.Start, style = MaterialTheme.typography.bodySmall)
                            DiaryIcon(if (answersOpen) "up" else "down", size = 16.dp)
                        }
                        if (answersOpen) for (index in 0..1) {
                            val text = answers.values[index]
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(sitesFeatureRoleName(if (index == 0) "peng" else "ping"),
                                    style = MaterialTheme.typography.bodySmall, color = if (index == 0) DiarySage else DiaryRose)
                                if (text == null) Text(if (isToday) "TA 还没有留下答案。" else "TA 那天没有留下答案。", style = MaterialTheme.typography.bodyMedium,
                                    color = DiarySecondary, modifier = Modifier.testTag("calendar-question-answer-$index"))
                                else CalendarAnswerText(text, index, answerModifier)
                            }
                        }
                    } else if (answers != null && !read.day.answered[answers.own]) {
                        TextButton(onClick = onAnswer, contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.heightIn(min = 44.dp).testTag("calendar-question-answer")) {
                            Text(if (isToday) "写下我的答案" else "补答我的答案", style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        CalendarReadRetry("已保存的答案暂时无法加载", onRetry)
                    }
                }
            }
        }
    }
}

@Composable private fun CalendarAnswerText(text: String, index: Int, answerModifier: @Composable (Int, String) -> Modifier) {
    var expanded by remember(index, text) { mutableStateOf(false) }
    var overflow by remember(index, text) { mutableStateOf<Boolean?>(null) }
    Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = if (expanded) Int.MAX_VALUE else 7,
        overflow = TextOverflow.Ellipsis, onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow },
        modifier = Modifier.fillMaxWidth().testTag("calendar-question-answer-$index")
            .then(if (expanded || overflow == false) answerModifier(index, text) else Modifier))
    if (expanded || overflow == true) TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp),
        modifier = Modifier.heightIn(min = 44.dp).testTag("calendar-question-answer-expand-$index")
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }) {
        Text(if (expanded) "收起" else "展开全文", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable internal fun CalendarReadRetry(message: String, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f), color = DiarySecondary, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("重试") }
    }
}
