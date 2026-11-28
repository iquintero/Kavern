package com.iquintero.kavern.ui.grimmory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.iquintero.kavern.R
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

private const val DAYS_IN_WEEK = 7
private val CELL = 13.dp
private val GAP = 3.dp
private val LABEL_HEIGHT = 16.dp
private val SHADE_MIX = floatArrayOf(0f, 0.3f, 0.55f, 0.78f, 1f)
private const val DARK_SHADE_FROM = 3

/** The colour of a day for how much was read on it, from nothing (0) to an hour or more (4). */
@Composable
private fun shade(level: Int): Color = lerp(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.primary, SHADE_MIX[level])

/**
 * A year of reading, a square a day and a column a week, darker the more was read, like a contribution graph.
 * The current year ends at today, at the right edge, where the grid starts out scrolled to. Tapping a day selects it.
 */
@Composable
internal fun YearGrid(
    activity: ReadingActivity,
    year: Int,
    today: LocalDate,
    selected: LocalDate?,
    onSelect: (LocalDate?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = Locale.getDefault()
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    val lastDay = if (year == today.year) today else LocalDate.of(year, 12, 31)

    fun weekStart(day: LocalDate) = day.with(TemporalAdjusters.previousOrSame(firstDay))
    val start = remember(year, firstDay) { weekStart(LocalDate.of(year, 1, 1)) }
    val weeks = (ChronoUnit.WEEKS.between(start, weekStart(lastDay)) + 1).toInt()
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val cell = with(density) { CELL.toPx() }
    val gap = with(density) { GAP.toPx() }
    val labelHeight = with(density) { LABEL_HEIGHT.toPx() }
    val step = cell + gap
    val ring = MaterialTheme.colorScheme.onSurface
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val colors = (0..SHADE_MIX.lastIndex).map { shade(it) }
    val summary = stringResource(R.string.history_grid_description, year, activity.totals(LocalDate.of(year, 1, 1)..lastDay).daysRead)
    // The present is at the right edge; an earlier year starts from its January.
    LaunchedEffect(year, scroll.maxValue) { scroll.scrollTo(if (year == today.year) scroll.maxValue else 0) }
    Canvas(
        modifier =
            modifier
                .horizontalScroll(scroll)
                .width((CELL + GAP) * weeks - GAP)
                .height(LABEL_HEIGHT + (CELL + GAP) * DAYS_IN_WEEK - GAP)
                .semantics { contentDescription = summary }
                .pointerInput(start, lastDay) {
                    detectTapGestures { tap ->
                        val column = (tap.x / step).toInt()
                        val row = ((tap.y - labelHeight) / step).toInt()
                        val day = start.plusDays((column * DAYS_IN_WEEK + row).toLong())
                        if (tap.y >= labelHeight && row in 0 until DAYS_IN_WEEK && day.year == year && !day.isAfter(lastDay)) {
                            onSelect(if (day == selected) null else day)
                        }
                    }
                },
    ) {
        // A month is named above the week its first day falls in.
        for (month in 1..MONTHS) {
            val first = LocalDate.of(year, month, 1)
            if (first.isAfter(lastDay)) break
            val column = ChronoUnit.WEEKS.between(start, weekStart(first)).toInt()
            drawText(measurer, first.month.getDisplayName(TextStyle.SHORT, locale), Offset(column * step, 0f), style = labelStyle)
        }
        for (column in 0 until weeks) {
            for (row in 0 until DAYS_IN_WEEK) {
                val day = start.plusDays((column * DAYS_IN_WEEK + row).toLong())
                if (day.year != year || day.isAfter(lastDay)) continue
                val topLeft = Offset(column * step, labelHeight + row * step)
                drawRoundRect(colors[activity.level(day)], topLeft, Size(cell, cell), CornerRadius(cell / 4))
                if (day == selected) drawRoundRect(ring, topLeft, Size(cell, cell), CornerRadius(cell / 4), style = Stroke(width = gap / 1.5f))
            }
        }
    }
}

/** One month as a calendar, each day shaded by how much was read on it. Tapping a day selects it. */
@Composable
internal fun MonthCalendar(
    activity: ReadingActivity,
    month: YearMonth,
    today: LocalDate,
    selected: LocalDate?,
    onSelect: (LocalDate?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = Locale.getDefault()
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    val lead = (month.atDay(1).dayOfWeek.value - firstDay.value + DAYS_IN_WEEK) % DAYS_IN_WEEK
    val rows = (lead + month.lengthOfMonth() + DAYS_IN_WEEK - 1) / DAYS_IN_WEEK
    val shape = MaterialTheme.shapes.small
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(GAP)) {
        Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
            for (i in 0 until DAYS_IN_WEEK) {
                Text(
                    text = firstDay.plus(i.toLong()).getDisplayName(TextStyle.NARROW, locale),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        for (row in 0 until rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
                for (column in 0 until DAYS_IN_WEEK) {
                    val number = row * DAYS_IN_WEEK + column - lead + 1
                    val cellModifier = Modifier.weight(1f).aspectRatio(CELL_ASPECT)
                    if (number < 1 || number > month.lengthOfMonth()) {
                        Box(cellModifier)
                        continue
                    }
                    val day = month.atDay(number)
                    val level = activity.level(day)
                    val future = day.isAfter(today)
                    val ringColor =
                        when {
                            day == selected -> MaterialTheme.colorScheme.onSurface
                            day == today -> MaterialTheme.colorScheme.primary
                            else -> Color.Transparent
                        }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            cellModifier
                                .clip(shape)
                                .background(shade(level))
                                .border(if (day == selected) 2.dp else 1.5.dp, ringColor, shape)
                                .clickable(enabled = !future) { onSelect(if (day == selected) null else day) },
                    ) {
                        Text(
                            text = number.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            color =
                                when {
                                    future -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                    level >= DARK_SHADE_FROM -> MaterialTheme.colorScheme.onPrimary
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                        )
                    }
                }
            }
        }
    }
}

/** Less to more, the shades the grid uses. */
@Composable
internal fun ActivityLegend(modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.history_legend_less), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (level in 0..SHADE_MIX.lastIndex) {
            val color = shade(level)
            Canvas(Modifier.size(10.dp)) { drawRoundRect(color, cornerRadius = CornerRadius(size.minDimension / 4)) }
        }
        Text(stringResource(R.string.history_legend_more), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val MONTHS = 12

/** Calendar days are a little wider than tall, so a month takes less of the screen. */
private const val CELL_ASPECT = 1.2f
