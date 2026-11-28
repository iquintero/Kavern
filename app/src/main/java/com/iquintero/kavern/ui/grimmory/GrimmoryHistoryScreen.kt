package com.iquintero.kavern.ui.grimmory

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.iquintero.kavern.R
import com.iquintero.kavern.core.network.grimmory.GrimmorySession
import com.iquintero.kavern.core.util.runCatchingCancellable
import com.iquintero.kavern.domain.repository.ReaderRepository
import com.iquintero.kavern.grimmory.GrimmoryBooks
import com.iquintero.kavern.ui.common.ServerConnectionIndicator
import com.iquintero.kavern.ui.common.rememberServerConnection
import com.iquintero.kavern.ui.library.MessageState
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The reading sessions of the books that have been read, by the day they happened. */
@Composable
internal fun GrimmoryHistoryScreen(
    books: GrimmoryBooks,
    readerRepository: ReaderRepository,
    onOpenBook: (Int) -> Unit,
    onBack: () -> Unit,
) {
    var sessions by remember { mutableStateOf<List<GrimmorySession>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // Sessions that have finished but not yet been sent would otherwise be missing from the list.
        runCatchingCancellable { readerRepository.uploadReadingSessions() }
        runCatchingCancellable { books.sessions() }
            .onSuccess { sessions = it }
            .onFailure { failed = true }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.nav_history)) },
            windowInsets = WindowInsets(0),
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.general_back)) } },
            actions = { ServerConnectionIndicator(connection = rememberServerConnection(), modifier = Modifier.padding(horizontal = 8.dp)) },
        )
        // A book opened and left, with no progress, is a visit and not reading; Kavita's history leaves those out as well.
        val list = sessions?.readingOnly()?.withoutRepeats()
        when {
            list == null && !failed -> Unit
            list == null -> MessageState(icon = Icons.Filled.CloudOff, text = stringResource(R.string.library_home_load_failed), actionLabel = null, onAction = {})
            list.isEmpty() -> MessageState(icon = Icons.Filled.History, text = stringResource(R.string.history_no_history), actionLabel = null, onAction = {})
            else -> HistoryContent(list, books, onOpenBook)
        }
    }
}

/** The period the activity is looked at in: a month as a calendar, or a year as a grid. */
private enum class Period { MONTH, YEAR }

@Composable
private fun HistoryContent(
    list: List<GrimmorySession>,
    books: GrimmoryBooks,
    onOpenBook: (Int) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val activity = remember(list) { ReadingActivity(list, zone, today) }
    var period by rememberSaveable { mutableStateOf(Period.YEAR) }
    // The first of the month being looked at; a year view uses its year.
    var anchorDay by rememberSaveable { mutableLongStateOf(today.withDayOfMonth(1).toEpochDay()) }
    var selected by remember { mutableStateOf<LocalDate?>(null) }
    val anchor = LocalDate.ofEpochDay(anchorDay)
    val month = YearMonth.from(anchor)
    val earliest = activity.firstDay ?: today
    val range = if (period == Period.YEAR) LocalDate.of(anchor.year, 1, 1)..LocalDate.of(anchor.year, 12, 31) else month.atDay(1)..month.atEndOfMonth()

    fun moveTo(day: LocalDate) {
        anchorDay = minOf(day, today.withDayOfMonth(1)).toEpochDay()
        selected = null
    }
    // The numbers follow the day when one is picked, and the period otherwise.
    val shown = selected?.let { it..it } ?: range
    val totals = remember(activity, shown) { activity.totals(shown) }
    val days = remember(activity, shown) { activity.sessionsIn(shown) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "period") {
            PeriodControls(
                period = period,
                title = periodTitle(period, anchor),
                canGoBack = if (period == Period.YEAR) anchor.year > earliest.year else month > YearMonth.from(earliest),
                canGoForward = if (period == Period.YEAR) anchor.year < today.year else month < YearMonth.from(today),
                onPeriod = {
                    period = it
                    selected = null
                },
                onStep = { step -> moveTo(if (period == Period.YEAR) anchor.plusYears(step.toLong()) else anchor.plusMonths(step.toLong())) },
            )
        }
        item(key = "activity") {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (period == Period.YEAR) {
                        YearGrid(activity, anchor.year, today, selected, onSelect = { selected = it })
                    } else {
                        MonthCalendar(activity, month, today, selected, onSelect = { selected = it })
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.history_streak_line, activity.currentStreak, activity.longestStreak),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (period == Period.YEAR) ActivityLegend()
                    }
                }
            }
        }
        item(key = "summary") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (totals.daysRead > 0) {
                    Text(summaryText(totals), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                }
                selected?.let { day ->
                    InputChip(
                        selected = true,
                        onClick = { selected = null },
                        label = { Text(dayLabel(day)) },
                        trailingIcon = { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.history_show_all), modifier = Modifier.size(18.dp)) },
                    )
                }
            }
        }
        if (days.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = stringResource(R.string.history_period_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
        days.forEach { (day, sessionsOfDay) ->
            // With one day picked its name is on the chip already.
            if (selected == null) item(key = "day-$day") { DayHeader(day, activity.days[day]) }
            items(sessionsOfDay.byBook(), key = { it.key }) { entry -> BookDayRow(entry, books, zone, onOpenBook) }
        }
    }
}

private fun periodTitle(
    period: Period,
    anchor: LocalDate,
): String {
    val pattern = if (period == Period.YEAR) "yyyy" else "LLLL yyyy"
    return DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(anchor).replaceFirstChar { it.titlecase(Locale.getDefault()) }
}

/** The arrows that move to the period before or after, and the choice of month or year, all on one line. */
@Composable
private fun PeriodControls(
    period: Period,
    title: String,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onPeriod: (Period) -> Unit,
    onStep: (Int) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onStep(-1) }, enabled = canGoBack, modifier = Modifier.size(40.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.history_previous_period))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 4.dp))
        IconButton(onClick = { onStep(1) }, enabled = canGoForward, modifier = Modifier.size(40.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.history_next_period))
        }
        Spacer(Modifier.weight(1f))
        Box {
            AssistChip(
                onClick = { menuOpen = true },
                label = { Text(periodName(period)) },
                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                Period.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(periodName(option)) },
                        onClick = {
                            menuOpen = false
                            onPeriod(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun periodName(period: Period): String = stringResource(if (period == Period.MONTH) R.string.history_view_month else R.string.history_view_year)

/** What was read, in one line: the time, the days and books it was over, and the usual length of a day. */
@Composable
private fun summaryText(totals: PeriodTotals): String =
    listOfNotNull(
        stringResource(R.string.history_summary_time, durationText(totals.seconds)),
        pluralStringResource(R.plurals.history_summary_days, totals.daysRead, totals.daysRead),
        pluralStringResource(R.plurals.history_summary_books, totals.books, totals.books),
        if (totals.daysRead > 1) stringResource(R.string.history_summary_per_day, durationText(totals.secondsPerReadDay)) else null,
    ).joinToString(" · ")

@Composable
private fun DayHeader(
    day: LocalDate,
    summary: ReadingDay?,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(dayLabel(day), style = MaterialTheme.typography.titleMedium)
        if (summary != null) {
            Text(durationText(summary.seconds), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * One book on one day. The time and pages read are the headline; a book opened several times shows the day's
 * total, and a tap unfolds the single sessions.
 */
@Composable
private fun BookDayRow(
    entry: BookDay,
    books: GrimmoryBooks,
    zone: ZoneId,
    onOpenBook: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val several = entry.sessions.size > 1
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault())
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        onClick = { if (several) expanded = !expanded else onOpenBook(entry.bookId) },
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CoverThumb(books.coverUrl(entry.bookId), modifier = Modifier.width(56.dp).clickable { onOpenBook(entry.bookId) })
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, modifier = Modifier.weight(1f))
                        if (several) {
                            Icon(
                                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                contentDescription = null,
                                tint = muted,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(headline(entry), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (entry.finishedBook) {
                            Text(stringResource(R.string.history_session_finished), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    val from = entry.startPercent
                    val to = entry.endPercent
                    if (from != null && to != null) {
                        SessionProgress(from, to)
                        Text(position(entry, from, to), style = MaterialTheme.typography.labelMedium, color = muted)
                    }
                    Text(meta(entry, time, zone), style = MaterialTheme.typography.labelSmall, color = muted)
                }
            }
            if (expanded) {
                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    entry.sessions.forEach { session ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val range = listOfNotNull(session.start, session.end).joinToString(" – ") { time.format(it.atZone(zone)) }
                            Text(range, style = MaterialTheme.typography.labelMedium, color = muted)
                            Text(sessionAmount(session), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

/** The time read and what it moved, the part of a row to see first. Pages are comparable between books where percentages are not. */
@Composable
private fun headline(entry: BookDay): String {
    val moved = movedText(entry.pagesRead, entry.percentRead)
    return listOfNotNull(durationText(entry.seconds), moved).joinToString(" · ")
}

@Composable
private fun sessionAmount(session: GrimmorySession): String =
    listOfNotNull(durationText(session.durationSeconds), movedText(session.pagesRead?.takeIf { it > 0 }, session.percentRead)).joinToString(" · ")

/** Pages when they are known, otherwise the share of the book; nothing when nothing moved. */
@Composable
private fun movedText(
    pages: Int?,
    percent: Int,
): String? =
    when {
        pages != null -> pluralStringResource(R.plurals.history_pages_estimate, pages, pages)
        percent > 0 -> "+$percent%"
        else -> null
    }

/** Where in the book the day began and ended; reading within one part of the book moves nothing, so then only where it is. */
@Composable
private fun position(
    entry: BookDay,
    from: Double,
    to: Double,
): String {
    val pageCount = entry.pageCount
    return when {
        entry.percentRead <= 0 -> "${to.toInt()}%"
        pageCount != null -> stringResource(R.string.history_pages_range, pageAt(from, pageCount), pageAt(to, pageCount), pageCount)
        else -> "${from.toInt()}% → ${to.toInt()}%"
    }
}

private fun pageAt(
    percent: Double,
    pageCount: Int,
): Int = Math.round(percent * pageCount / PERCENT_MAX).toInt()

/** The smaller facts: how often it was opened, between when, and how fast. */
@Composable
private fun meta(
    entry: BookDay,
    time: DateTimeFormatter,
    zone: ZoneId,
): String {
    val pace =
        entry.pagesPerHour()?.let { stringResource(R.string.history_session_page_pace, it) }
            ?: entry.percentPerHour()?.let { stringResource(R.string.history_session_pace, it) }
    return listOfNotNull(
        if (entry.sessions.size > 1) pluralStringResource(R.plurals.history_sessions_count, entry.sessions.size, entry.sessions.size) else null,
        "${time.format(entry.first.atZone(zone))} – ${time.format(entry.last.atZone(zone))}",
        pace,
    ).joinToString(" · ")
}

/** The whole book as a bar, with the stretch this session covered marked on it. */
@Composable
private fun SessionProgress(
    from: Double,
    to: Double,
) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val before = MaterialTheme.colorScheme.outline
    val covered = MaterialTheme.colorScheme.primary
    Canvas(modifier = Modifier.fillMaxWidth().height(6.dp)) {
        val radius = CornerRadius(size.height / 2)

        fun x(percent: Double) = (percent / PERCENT_MAX).coerceIn(0.0, 1.0).toFloat() * size.width
        drawRoundRect(track, cornerRadius = radius)
        drawRoundRect(before, size = Size(x(from), size.height), cornerRadius = radius)
        // Never thinner than a dot, so a session inside one part of the book still shows where it was.
        val width = maxOf(x(to) - x(from), size.height)
        drawRoundRect(covered, topLeft = Offset(minOf(x(from), size.width - width), 0f), size = Size(width, size.height), cornerRadius = radius)
    }
}

/** A length of time as people say it: minutes, or hours and minutes. */
@Composable
private fun durationText(seconds: Int): String {
    val minutes = maxOf(1, (seconds + SECONDS - 1) / SECONDS)
    val hours = minutes / SECONDS
    return when {
        hours == 0 -> stringResource(R.string.history_duration_min, minutes)
        minutes % SECONDS == 0 -> stringResource(R.string.history_duration_h, hours)
        else -> stringResource(R.string.history_duration_h_min, hours, minutes % SECONDS)
    }
}

private const val PERCENT_MAX = 100.0

/** A day as people say it, with the year when it is not this one. */
private fun dayLabel(day: LocalDate): String {
    val pattern = if (day.year == LocalDate.now().year) "d. MMMM" else "d. MMMM yyyy"
    return DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(day)
}

private const val SECONDS = 60

/** A session shorter than this that moved the place nowhere is not counted as reading. */
private const val MIN_READING_SECONDS = 60

/** The sessions that are reading: a book opened and left, with no progress, is a visit and not counted. */
internal fun List<GrimmorySession>.readingOnly(): List<GrimmorySession> = filter { it.percentRead > 0 || it.durationSeconds >= MIN_READING_SECONDS }

/** The server keeps every post, so a session sent twice is listed twice: the same book at the same start is one session. */
internal fun List<GrimmorySession>.withoutRepeats(): List<GrimmorySession> = distinctBy { it.bookId to it.start }
