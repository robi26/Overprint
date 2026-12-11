package ch.steigis.overprint.ui.health

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ch.steigis.overprint.data.remote.garmin.GarminSyncProgress
import ch.steigis.overprint.data.remote.garmin.HealthReloadAction
import ch.steigis.overprint.data.remote.garmin.healthChartsPresent
import ch.steigis.overprint.data.remote.garmin.healthReloadAction
import ch.steigis.overprint.domain.format.Formatters
import ch.steigis.overprint.domain.model.DailyHealth
import ch.steigis.overprint.domain.model.DailyTraining
import ch.steigis.overprint.domain.model.HealthChartReload
import ch.steigis.overprint.domain.model.HealthDayStatus
import ch.steigis.overprint.domain.model.HealthReloadState
import ch.steigis.overprint.domain.model.HealthSample
import ch.steigis.overprint.domain.stats.TrendPoint
import ch.steigis.overprint.ui.components.BarChart
import ch.steigis.overprint.ui.components.ChartCard
import ch.steigis.overprint.ui.components.ChartLine
import ch.steigis.overprint.ui.components.LineChart
import ch.steigis.overprint.ui.settings.GarminSyncStatus
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

private enum class HealthTab(val label: String) {
    DAY("Day"),
    STATS("Stats"),
    TRAINING("Training"),
}

internal enum class HealthRange(val label: String) {
    WEEK("1 week"),
    MONTH("1 month"),
    YEAR("1 year"),
    ALL("All"),
    ;

    fun startOn(end: LocalDate): LocalDate? = when (this) {
        WEEK -> end.minusDays(6)
        MONTH -> end.minusMonths(1).plusDays(1)
        YEAR -> end.minusYears(1).plusDays(1)
        ALL -> null
    }
}

private enum class HealthChartStyle { BARS, LINE }

private enum class HealthMetric(val label: String) {
    STEPS("Steps"),
    DISTANCE("Distance"),
    CALORIES("Calories"),
    SLEEP("Sleep"),
    SLEEP_SCORE("Sleep score"),
    HEART_RATE("Heart rate"),
    HRV("HRV"),
    STRESS("Stress"),
    BODY_BATTERY("Body battery"),
    INTENSITY("Intensity minutes"),
    FLOORS("Floors"),
    SPO2("SpO2"),
    RESPIRATION("Breathing"),
    ;

    val style: HealthChartStyle
        get() = when (this) {
            STEPS, DISTANCE, CALORIES, SLEEP, INTENSITY, FLOORS -> HealthChartStyle.BARS
            SLEEP_SCORE, HEART_RATE, HRV, STRESS, BODY_BATTERY, SPO2, RESPIRATION -> HealthChartStyle.LINE
        }

    val color: Color
        get() = when (this) {
            STEPS -> Color(0xFF3583F3)
            DISTANCE -> Color(0xFF5B8C5A)
            CALORIES -> Color(0xFFE67E22)
            SLEEP -> Color(0xFF6C5CE7)
            SLEEP_SCORE -> Color(0xFF9B7EDE)
            HEART_RATE -> Color(0xFFE24B4B)
            HRV -> HrvColor
            STRESS -> Color(0xFFF5A524)
            BODY_BATTERY -> Color(0xFF2BB673)
            INTENSITY -> Color(0xFFF169EF)
            FLOORS -> Color(0xFFC8A26A)
            SPO2 -> Color(0xFF2AA5C9)
            RESPIRATION -> Color(0xFF7C8CFF)
        }

    val yMin: Double?
        get() = when (this) {
            STRESS, BODY_BATTERY, SLEEP_SCORE -> 0.0
            SPO2 -> 80.0
            else -> null
        }

    val yMax: Double?
        get() = when (this) {
            STRESS, BODY_BATTERY, SLEEP_SCORE, SPO2 -> 100.0
            else -> null
        }
}

private val HealthStatsOrder = listOf(
    HealthMetric.HEART_RATE,
    HealthMetric.HRV,
    HealthMetric.STEPS,
    HealthMetric.FLOORS,
    HealthMetric.BODY_BATTERY,
    HealthMetric.SLEEP,
    HealthMetric.STRESS,
    HealthMetric.INTENSITY,
    HealthMetric.DISTANCE,
    HealthMetric.CALORIES,
    HealthMetric.SLEEP_SCORE,
    HealthMetric.SPO2,
    HealthMetric.RESPIRATION,
)

@Composable
fun HealthScreen(
    days: List<DailyHealth>,
    training: List<DailyTraining>,
    samples: List<HealthSample>,
    samplesDate: String?,
    seriesLoading: Boolean,
    summaryLoading: Boolean,
    healthDate: String?,
    garminSync: GarminSyncProgress,
    reloads: Map<String, HealthChartReload>,
    reloadPending: String?,
    reloadStatus: String?,
    canReload: Boolean,
    fmt: Formatters,
    onLoadSamples: (String?) -> Unit,
    onHealthDate: (String?) -> Unit,
    onReloadCharts: (String) -> Unit,
    onCheckCharts: (String) -> Unit,
    onCancelSync: () -> Unit,
    dayStatus: Map<String, HealthDayStatus> = emptyMap(),
    onRefreshDay: (String) -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(HealthTab.DAY) }
    Column(Modifier.fillMaxSize()) {
        GarminSyncStatus(garminSync, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), onCancel = onCancelSync)
        TabRow(selectedTabIndex = HealthTab.entries.indexOf(tab), divider = {}) {
            HealthTab.entries.forEach { item ->
                Tab(
                    selected = tab == item,
                    onClick = { tab = item },
                    text = { Text(item.label) },
                )
            }
        }
        when (tab) {
            HealthTab.DAY -> HealthDayTab(
                days, samples, samplesDate, seriesLoading, summaryLoading, garminSync.running, healthDate,
                reloads, reloadPending, reloadStatus, canReload, fmt,
                onLoadSamples, onHealthDate, onReloadCharts, onCheckCharts,
                dayStatus, onRefreshDay,
            )
            HealthTab.STATS -> HealthStatsTab(days, fmt)
            HealthTab.TRAINING -> TrainingTab(training, days, fmt)
        }
    }
}

@Composable
private fun HealthDayTab(
    days: List<DailyHealth>,
    samples: List<HealthSample>,
    samplesDate: String?,
    seriesLoading: Boolean,
    summaryLoading: Boolean,
    syncRunning: Boolean,
    healthDate: String?,
    reloads: Map<String, HealthChartReload>,
    reloadPending: String?,
    reloadStatus: String?,
    canReload: Boolean,
    fmt: Formatters,
    onLoadSamples: (String?) -> Unit,
    onHealthDate: (String?) -> Unit,
    onReloadCharts: (String) -> Unit,
    onCheckCharts: (String) -> Unit,
    dayStatus: Map<String, HealthDayStatus>,
    onRefreshDay: (String) -> Unit,
) {
    val selectedDate = healthDate
    LaunchedEffect(days, selectedDate) {
        if (selectedDate == null && days.isNotEmpty()) onHealthDate(days.first().date)
    }
    val day = days.find { it.date == selectedDate }
    LaunchedEffect(selectedDate, syncRunning) { onLoadSamples(selectedDate) }
    val older = selectedDate?.let { date -> days.filter { it.date < date }.maxByOrNull { it.date } }
    val newer = selectedDate?.let { date -> days.filter { it.date > date }.minByOrNull { it.date } }
    val daySamples = if (samplesDate == selectedDate) samples else emptyList()
    var showPicker by remember { mutableStateOf(false) }
    val availableDates = remember(days) { days.map { it.date }.toSet() }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selectedDate == null) {
            Text(
                "No daily health yet. Refresh activities to pull the last two weeks, or load older days above.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { older?.date?.let(onHealthDate) },
                    enabled = older != null,
                ) {
                    Icon(Icons.Outlined.ChevronLeft, contentDescription = "Previous day")
                }
                Column(
                    Modifier
                        .weight(1f)
                        .clickable(enabled = availableDates.isNotEmpty()) { showPicker = true },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            formatHealthDate(selectedDate),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Icon(
                            Icons.Outlined.CalendarMonth,
                            contentDescription = "Pick date",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        if (days.isEmpty()) "No stored days yet" else {
                            val pos = days.indexOfFirst { it.date == selectedDate }
                            if (pos >= 0) "${pos + 1} of ${days.size}" else "Not in stored days"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = { newer?.date?.let(onHealthDate) },
                    enabled = newer != null,
                ) {
                    Icon(Icons.Outlined.ChevronRight, contentDescription = "Next day")
                }
            }
            if (showPicker && availableDates.isNotEmpty()) {
                HealthDatePickerDialog(
                    selected = if (selectedDate in availableDates) selectedDate else availableDates.first(),
                    available = availableDates,
                    onPick = { iso ->
                        onHealthDate(iso)
                        showPicker = false
                    },
                    onDismiss = { showPicker = false },
                )
            }
            if (day != null) {
                HealthDayStatusRow(
                    date = selectedDate,
                    status = dayStatus[selectedDate],
                    refreshEnabled = canReload && !syncRunning && reloadPending == null,
                    signedIn = canReload,
                    onRefresh = onRefreshDay,
                )
                DayHealthCard(day, fmt, restingWeek = restingHrWeekAverage(days, day.date))
                DaySleepCard(day)
            } else {
                Text(
                    if (summaryLoading) "Loading daily totals…"
                    else "No daily totals for this day.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (daySamples.isEmpty() && seriesLoading && samplesDate == selectedDate) {
                Text(
                    "Loading graphs for this day…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Not remembered: the reading depends on the clock, so a memoised one would sit on
            // WAIT or BLOCKED long after Garmin's window had passed.
            val parsedDate = runCatching { LocalDate.parse(selectedDate) }.getOrNull()
            val reloadAction = if (parsedDate == null || seriesLoading) {
                HealthReloadAction.NONE
            } else {
                healthReloadAction(
                    reload = reloads[selectedDate],
                    hasSamples = healthChartsPresent(daySamples.map { it.metric }),
                    date = parsedDate,
                )
            }
            if (reloadAction != HealthReloadAction.NONE) {
                HealthChartReloadCard(
                    date = selectedDate,
                    action = reloadAction,
                    reload = reloads[selectedDate],
                    busy = reloadPending == selectedDate,
                    status = reloadStatus,
                    signedIn = canReload,
                    enabled = canReload && reloadPending == null && !syncRunning,
                    onReload = onReloadCharts,
                    onCheck = onCheckCharts,
                )
            }
            if (day != null) {
                DaySeriesCharts(day, daySamples, fmt)
            } else if (daySamples.isNotEmpty()) {
                DaySeriesCharts(DailyHealth(date = selectedDate), daySamples, fmt)
            }
        }
    }
}

@Composable
private fun HealthStatsTab(days: List<DailyHealth>, fmt: Formatters) {
    var range by rememberSaveable { mutableStateOf(HealthRange.MONTH) }
    val window = remember(days, range) { days.inRange(range) }
    val trends = remember(window, fmt.metric, range) {
        HealthStatsOrder.associateWith { metric -> healthTrend(window, metric, fmt, range) }
    }
    val restHr = remember(window, range) { healthTrend(window, range) { it.restingHr } }
    val minHr = remember(window, range) { healthTrend(window, range) { it.minHr } }
    val maxHr = remember(window, range) { healthTrend(window, range) { it.maxHr } }
    val hasHeartRate = restHr.isNotEmpty() || minHr.isNotEmpty() || maxHr.isNotEmpty()
    val hrvWeekly = remember(window, range) { healthTrend(window, range) { it.hrvWeeklyAvg } }
    val hrvBaselineLow = remember(window, range) { healthTrend(window, range) { it.hrvBaselineLow } }
    val hrvBaselineHigh = remember(window, range) { healthTrend(window, range) { it.hrvBaselineHigh } }
    val unit = range.pointUnit

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HealthRangeChips(range) { range = it }
        if (HealthStatsOrder.filter { it != HealthMetric.HEART_RATE }.all { trends[it].isNullOrEmpty() } && !hasHeartRate) {
            Text(
                "No health in this range. Load older days if needed.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HealthStatsOrder.forEach { metric ->
            if (metric == HealthMetric.HEART_RATE) {
                if (!hasHeartRate) return@forEach
                val hrLine = maxHr.ifEmpty { minHr }.ifEmpty { restHr }
                val restLine = restHr.takeIf { hrLine !== restHr && it.isNotEmpty() }.orEmpty()
                ChartCard(
                    title = "Heart rate",
                    subtitle = buildString {
                        val n = maxOf(hrLine.size, restHr.size)
                        append("$n ${if (n == 1) unit else unit + "s"}")
                        restHr.takeIf { it.isNotEmpty() }?.let {
                            append(" · avg rest ${fmt.heartRate(it.map { p -> p.value }.average())}")
                        }
                        window.firstOrNull()?.let { newest -> restingHrWeekAverage(days, newest.date) }?.let {
                            append(" · last 7 days ${fmt.heartRate(it)}")
                        }
                    },
                ) {
                    LineChart(
                        points = hrLine,
                        lineColor = Color(0xFFE24B4B),
                        extra = if (restLine.isNotEmpty()) {
                            listOf(ChartLine(restLine, Color(0xFF24357A), dashed = true))
                        } else {
                            emptyList()
                        },
                        band = if (minHr.isNotEmpty() && maxHr.isNotEmpty()) minHr to maxHr else null,
                        yFormatter = { String.format(Locale.US, "%.0f", it) },
                        valueFormatter = { fmt.heartRate(it) },
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "HR range",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFE24B4B),
                        )
                        if (restLine.isNotEmpty()) {
                            Text(
                                "Dashed: resting",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF24357A),
                            )
                        }
                    }
                }
                return@forEach
            }
            if (metric == HealthMetric.SLEEP) {
                SleepTrendCard(window, range, unit)
                SleepTimesCard(window, range, unit)
                return@forEach
            }
            if (metric == HealthMetric.HRV) {
                val nightly = trends[metric].orEmpty()
                if (nightly.isEmpty()) return@forEach
                HrvTrendCard(
                    nightly = nightly,
                    weekly = hrvWeekly,
                    baseline = (hrvBaselineLow to hrvBaselineHigh)
                        .takeIf { it.first.isNotEmpty() && it.second.isNotEmpty() },
                    latestStatus = window.firstOrNull { it.hrvStatus != null }?.hrvStatus,
                    unit = unit,
                )
                return@forEach
            }
            val points = trends[metric].orEmpty()
            if (points.isEmpty()) return@forEach
            val average = points.map { it.value }.average()
            val goal = when (metric) {
                HealthMetric.STEPS -> window.latestPositive { it.stepGoal } ?: days.latestPositive { it.stepGoal }
                HealthMetric.FLOORS -> window.latestPositive { it.floorsGoal } ?: days.latestPositive { it.floorsGoal }
                else -> null
            }
            ChartCard(
                title = metric.label,
                subtitle = buildString {
                    append("${points.size} ${if (points.size == 1) unit else unit + "s"} · avg ${metric.format(average, fmt)}")
                    if (goal != null) append(" · goal ${metric.format(goal, fmt)}")
                },
            ) {
                when (metric.style) {
                    HealthChartStyle.BARS -> BarChart(
                        points,
                        barColor = metric.color,
                        referenceY = goal,
                        yFormatter = { metric.tick(it, fmt) },
                        valueFormatter = { metric.format(it, fmt) },
                    )
                    HealthChartStyle.LINE -> LineChart(
                        points,
                        lineColor = metric.color,
                        yMin = metric.yMin,
                        yMax = metric.yMax,
                        yFormatter = { metric.tick(it, fmt) },
                        valueFormatter = { metric.format(it, fmt) },
                    )
                }
                if (goal != null) {
                    Text(
                        "Dashed line is the daily goal",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun HealthRangeChips(range: HealthRange, onRange: (HealthRange) -> Unit) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HealthRange.entries.forEach { item ->
            FilterChip(
                selected = range == item,
                onClick = { onRange(item) },
                label = { Text(item.label) },
            )
        }
    }
}

/** "day", "week" or "month": what one point of a trend over [range] stands for. */
internal val HealthRange.pointUnit: String
    get() = when (this) {
        HealthRange.YEAR -> "week"
        HealthRange.ALL -> "month"
        else -> "day"
    }

/**
 * Sleep per night (or per week/month above a month), each bar split into deep, light, REM and
 * awake. Nights Garmin gave no stage times for show as one plain bar of time asleep.
 */
@Composable
private fun SleepTrendCard(window: List<DailyHealth>, range: HealthRange, unit: String) {
    // One trend per segment; a night with any sleep is in all five, so they line up by index.
    val parts = remember(window, range) {
        (0..SleepStageNames.size).map { k -> healthTrend(window, range) { day -> sleepStackPart(day, k) } }
    }
    val asleep = remember(window, range) { healthTrend(window, range) { it.sleepSeconds?.div(3600.0) } }
    val first = parts.first()
    if (first.isEmpty()) return
    val points = first.indices.map { i -> first[i].copy(value = parts.sumOf { it[i].value }) }
    val stacks = first.indices.map { i -> parts.map { it[i].value } }
    val unstaged = stacks.any { it.last() > 0.0 }
    val stageAverages = (0 until 3).map { k -> parts[k].map { it.value }.average() }
    ChartCard(
        title = "Sleep",
        subtitle = buildString {
            append("${points.size} ${if (points.size == 1) unit else unit + "s"}")
            if (asleep.isNotEmpty()) append(" · avg ${formatSleepDuration(asleep.map { it.value }.average() * 3600.0)} asleep")
            if (stacks.any { s -> s.take(3).any { it > 0.0 } }) {
                append(" · deep ${formatSleepDuration(stageAverages[0] * 3600.0)}")
                append(" · REM ${formatSleepDuration(stageAverages[2] * 3600.0)}")
            }
        },
    ) {
        BarChart(
            points,
            barColor = SleepUnstagedColor,
            stacks = stacks,
            stackColors = SleepStageColors + SleepUnstagedColor,
            stackNames = SleepStageNames + "No stages",
            // Hours; the ticks fall on 2.5 h steps, which "%.0f" would round to 3 and 8.
            yFormatter = { if (it % 1.0 == 0.0) String.format(Locale.US, "%.0f", it) else String.format(Locale.US, "%.1f", it) },
            valueFormatter = { formatSleepDuration(it * 3600.0) },
        )
        SleepStageLegend(extra = if (unstaged) listOf("No stages" to SleepUnstagedColor) else emptyList())
        if (unit != "day") {
            Text(
                "Bars are ${unit}ly means, in hours",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Hours of segment [k] of a night's sleep bar: the four stages, then sleep without stages. */
private fun sleepStackPart(day: DailyHealth, k: Int): Double? {
    val stages = day.sleepStageSeconds()
    return when {
        stages != null -> if (k < stages.size) stages[k] / 3600.0 else 0.0
        day.sleepSeconds != null -> if (k == SleepStageNames.size) day.sleepSeconds / 3600.0 else 0.0
        else -> null
    }
}

/** Bedtime and wake time per night, with the time in bed between them as a band. */
@Composable
private fun SleepTimesCard(window: List<DailyHealth>, range: HealthRange, unit: String) {
    val bedtime = remember(window, range) { healthTrend(window, range) { sleepClockHours(it.sleepStartLocal, it.date) } }
    val wake = remember(window, range) { healthTrend(window, range) { sleepClockHours(it.sleepEndLocal, it.date) } }
    if (bedtime.isEmpty() || wake.isEmpty()) return
    val (yMin, yMax) = remember(bedtime, wake) { sleepClockAxis((bedtime + wake).map { it.value }) }
    ChartCard(
        title = "Bedtime & wake",
        subtitle = buildString {
            append("${wake.size} ${if (wake.size == 1) unit else unit + "s"}")
            append(" · avg ${formatClock(bedtime.map { it.value }.average())} – ${formatClock(wake.map { it.value }.average())}")
        },
    ) {
        LineChart(
            points = wake,
            lineColor = SleepWakeColor,
            extra = listOf(ChartLine(bedtime, SleepStageColors[0])),
            band = bedtime to wake,
            yMin = yMin,
            yMax = yMax,
            yFormatter = ::formatClock,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            val mean = if (unit == "day") "" else " (${unit}ly mean)"
            Text("Wake$mean", style = MaterialTheme.typography.labelSmall, color = SleepWakeColor)
            Text("Bedtime$mean", style = MaterialTheme.typography.labelSmall, color = SleepStageColors[0])
        }
    }
}

private val SleepWakeColor = Color(0xFFE0A100)

/**
 * Nightly HRV over the chosen range: the overnight average as the line, Garmin's 7-day average
 * dashed, and the personal "balanced" baseline as a band, the way Garmin's HRV status shows it.
 */
@Composable
private fun HrvTrendCard(
    nightly: List<TrendPoint>,
    weekly: List<TrendPoint>,
    baseline: Pair<List<TrendPoint>, List<TrendPoint>>?,
    latestStatus: String?,
    unit: String,
) {
    ChartCard(
        title = "HRV",
        subtitle = buildString {
            append("${nightly.size} ${if (nightly.size == 1) unit else unit + "s"}")
            append(" · avg ${formatHrv(nightly.map { it.value }.average())}")
            hrvStatusLabel(latestStatus)?.let { append(" · $it") }
        },
    ) {
        LineChart(
            points = nightly,
            lineColor = HrvColor,
            extra = if (weekly.isNotEmpty()) listOf(ChartLine(weekly, Color(0xFF24357A), dashed = true)) else emptyList(),
            band = baseline,
            yFormatter = { String.format(Locale.US, "%.0f", it) },
            valueFormatter = ::formatHrv,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            // Above a month the points are weekly or monthly means of Garmin's nightly values.
            val mean = if (unit == "day") "" else ", ${unit}ly mean"
            Text("Overnight avg (ms)$mean", style = MaterialTheme.typography.labelSmall, color = HrvColor)
            if (weekly.isNotEmpty()) {
                Text("Dashed: 7-day avg$mean", style = MaterialTheme.typography.labelSmall, color = Color(0xFF24357A))
            }
            if (baseline != null) {
                Text(
                    "Band: baseline",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Garmin Connect offloads the detail charts of older days and only restores them on request
 * ("Reload Chart" in the Garmin app). Explain that, and offer the same reload here — whatever
 * comes back is stored locally, so a reloaded day stays visible past Garmin's 7-day window.
 */
@Composable
private fun HealthChartReloadCard(
    date: String,
    action: HealthReloadAction,
    reload: HealthChartReload?,
    busy: Boolean,
    status: String?,
    signedIn: Boolean,
    enabled: Boolean,
    onReload: (String) -> Unit,
    onCheck: (String) -> Unit,
) {
    val note = when (action) {
        HealthReloadAction.BLOCKED ->
            "Garmin's daily chart-reload limit is used up. It lifts 24 hours after the last reload, " +
                "then this day can be reloaded again."
        HealthReloadAction.WAIT ->
            "Garmin is restoring this day. That usually takes a few minutes — Overprint keeps " +
                "checking, or check now."
        else ->
            "Garmin Connect has offloaded this day's detail charts. Reload them to get heart rate, " +
                "stress, body battery, sleep stages and the other graphs. Overprint stores whatever " +
                "arrives, so the day stays readable afterwards."
    }
    ChartCard(
        title = "Detail charts",
        headline = when (action) {
            HealthReloadAction.WAIT -> "Reloading…"
            HealthReloadAction.BLOCKED -> "Reload limit reached"
            else -> "Offloaded by Garmin"
        },
        subtitle = note,
    ) {
        // The stored note repeats the card's own subtitle while the day is merely offloaded.
        val stored = reload?.takeIf { it.state != HealthReloadState.OFFLOADED }?.message
        val extra = status ?: stored
        if (!extra.isNullOrBlank()) {
            Text(
                extra,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            when (action) {
                HealthReloadAction.WAIT -> OutlinedButton(
                    onClick = { onCheck(date) },
                    enabled = enabled,
                ) {
                    Text("Check now")
                }
                HealthReloadAction.BLOCKED -> OutlinedButton(
                    onClick = { onCheck(date) },
                    enabled = enabled,
                ) {
                    Text("Check again")
                }
                else -> Button(
                    onClick = { onReload(date) },
                    enabled = enabled,
                ) {
                    Text("Reload charts")
                }
            }
        }
        if (!signedIn) {
            Text(
                "Sign in to Garmin Connect in Settings to reload older charts.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DayHealthCard(day: DailyHealth, fmt: Formatters, restingWeek: Double?) {
    val rows = day.metricRows(fmt).let { rows ->
        // The 7-day resting HR right after the day's own minimum and maximum.
        val at = rows.indexOfFirst { it.first == "Max HR" }.let { if (it < 0) rows.size else it + 1 }
        if (restingWeek == null) rows
        else rows.take(at) + ("Rest HR 7-day avg" to fmt.heartRate(restingWeek)) + rows.drop(at)
    }
    ChartCard(
        title = "Daily health",
        headline = day.headline(fmt),
        subtitle = day.subtitle(fmt),
    ) {
        rows.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (label, value) ->
                    Column(Modifier.weight(1f).padding(top = 6.dp)) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (pair.size == 1) {
                    Column(Modifier.weight(1f)) {}
                }
            }
        }
    }
}

private fun List<DailyHealth>.latestPositive(pick: (DailyHealth) -> Double?): Double? =
    sortedBy { it.date }.mapNotNull(pick).lastOrNull()?.takeIf { it > 0 }

private fun List<DailyHealth>.inRange(range: HealthRange): List<DailyHealth> = inRange(range) { it.date }

/** The items of the last [range], counted back from the newest item's date. */
internal fun <T> List<T>.inRange(range: HealthRange, dateOf: (T) -> String): List<T> {
    val end = mapNotNull { runCatching { LocalDate.parse(dateOf(it)) }.getOrNull() }.maxOrNull()
        ?: return this
    val start = range.startOn(end) ?: return this
    return filter { item ->
        val date = runCatching { LocalDate.parse(dateOf(item)) }.getOrNull() ?: return@filter false
        !date.isBefore(start) && !date.isAfter(end)
    }
}

private fun healthTrend(
    days: List<DailyHealth>,
    metric: HealthMetric,
    fmt: Formatters,
    range: HealthRange,
): List<TrendPoint> = healthTrend(days, range) { metric.value(it, fmt) }

private fun healthTrend(
    days: List<DailyHealth>,
    range: HealthRange,
    valueOf: (DailyHealth) -> Double?,
): List<TrendPoint> = datedTrend(days, range, { it.date }, valueOf)

/**
 * One point per item with a value, oldest first ([items] come newest first), averaged into weeks
 * over a year and into months over all time.
 */
internal fun <T> datedTrend(
    items: List<T>,
    range: HealthRange,
    dateOf: (T) -> String,
    valueOf: (T) -> Double?,
): List<TrendPoint> {
    val daily = items.asReversed().mapNotNull { item ->
        val value = valueOf(item) ?: return@mapNotNull null
        val date = runCatching { LocalDate.parse(dateOf(item)) }.getOrNull() ?: return@mapNotNull null
        TrendPoint(
            millis = date.toEpochDay() * 86_400_000L,
            value = value,
            label = date.format(range.labelPattern),
        )
    }
    return when (range) {
        HealthRange.YEAR -> groupByWeek(daily)
        HealthRange.ALL -> groupByMonth(daily)
        else -> daily
    }
}

private fun groupByWeek(points: List<TrendPoint>): List<TrendPoint> {
    if (points.isEmpty()) return emptyList()
    val weekFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    return points.groupBy { point ->
        LocalDate.ofEpochDay(point.millis / 86_400_000L)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    }.toSortedMap().map { (weekStart, week) ->
        TrendPoint(
            millis = weekStart.toEpochDay() * 86_400_000L,
            value = week.map { it.value }.average(),
            label = weekStart.format(weekFmt),
        )
    }
}

private fun groupByMonth(points: List<TrendPoint>): List<TrendPoint> {
    if (points.isEmpty()) return emptyList()
    val monthFmt = DateTimeFormatter.ofPattern("MMM yy", Locale.getDefault())
    return points.groupBy { point ->
        LocalDate.ofEpochDay(point.millis / 86_400_000L).withDayOfMonth(1)
    }.toSortedMap().map { (monthStart, month) ->
        TrendPoint(
            millis = monthStart.toEpochDay() * 86_400_000L,
            value = month.map { it.value }.average(),
            label = monthStart.format(monthFmt),
        )
    }
}

private val HealthRange.labelPattern: DateTimeFormatter
    get() = when (this) {
        HealthRange.WEEK -> DateTimeFormatter.ofPattern("EEE", Locale.getDefault())
        HealthRange.MONTH -> DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
        HealthRange.YEAR -> DateTimeFormatter.ofPattern("MMM", Locale.getDefault())
        HealthRange.ALL -> DateTimeFormatter.ofPattern("MMM yy", Locale.getDefault())
    }

private fun HealthMetric.value(day: DailyHealth, fmt: Formatters): Double? = when (this) {
    HealthMetric.STEPS -> day.steps
    HealthMetric.DISTANCE -> day.distanceMeters?.let { fmt.kmToChartUnit(it / 1000.0) }
    HealthMetric.CALORIES -> day.caloriesTotal ?: day.caloriesActive
    HealthMetric.SLEEP -> day.sleepSeconds?.div(3600.0)
    HealthMetric.SLEEP_SCORE -> day.sleepScore
    HealthMetric.HEART_RATE -> day.restingHr
    HealthMetric.HRV -> day.hrvLastNight
    HealthMetric.STRESS -> day.stressAvg
    HealthMetric.BODY_BATTERY -> day.bodyBatteryLatest
    HealthMetric.INTENSITY -> day.intensityScore()
    HealthMetric.FLOORS -> day.floorsUp
    HealthMetric.SPO2 -> day.spo2Avg
    HealthMetric.RESPIRATION -> day.respirationAvg
}

private fun HealthMetric.format(value: Double, fmt: Formatters): String = when (this) {
    HealthMetric.STEPS, HealthMetric.FLOORS, HealthMetric.STRESS,
    HealthMetric.BODY_BATTERY, HealthMetric.SLEEP_SCORE, HealthMetric.INTENSITY,
    -> value.roundToInt().toString()
    HealthMetric.DISTANCE -> "${String.format(Locale.US, "%.1f", value)} ${fmt.distanceUnit()}"
    HealthMetric.CALORIES -> fmt.calories(value)
    HealthMetric.SLEEP -> formatSleepDuration(value * 3600.0)
    HealthMetric.HEART_RATE -> fmt.heartRate(value)
    HealthMetric.HRV -> formatHrv(value)
    HealthMetric.SPO2 -> "${value.roundToInt()}%"
    HealthMetric.RESPIRATION -> fmt.respiration(value)
}

private fun HealthMetric.tick(value: Double, fmt: Formatters): String = when (this) {
    HealthMetric.SLEEP, HealthMetric.DISTANCE -> String.format(Locale.US, "%.1f", value)
    else -> String.format(Locale.US, "%.0f", value)
}

private fun DailyHealth.headline(fmt: Formatters): String? {
    val stepText = steps?.roundToInt()?.let { count ->
        val goal = stepGoal?.roundToInt()
        if (goal != null && goal > 0) "$count / $goal steps" else "$count steps"
    }
    return stepText ?: sleepSeconds?.let { "Sleep ${formatSleepDuration(it)}" }
}

private fun DailyHealth.subtitle(fmt: Formatters): String? {
    val parts = buildList {
        sleepSeconds?.let { add("Sleep ${formatSleepDuration(it)}") }
        sleepScore?.let { add("Score ${it.roundToInt()}") }
        restingHr?.let { add("RHR ${it.roundToInt()}") }
        hrvLastNight?.let { add("HRV ${it.roundToInt()}") }
        bodyBatteryLatest?.let { add("BB ${it.roundToInt()}") }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun DailyHealth.metricRows(fmt: Formatters): List<Pair<String, String>> = buildList {
    distanceMeters?.let { add("Distance" to fmt.distance(it)) }
    caloriesTotal?.let { add("Calories" to fmt.calories(it)) }
    caloriesActive?.let { add("Active" to fmt.calories(it)) }
    minHr?.let { add("Min HR" to fmt.heartRate(it)) }
    maxHr?.let { add("Max HR" to fmt.heartRate(it)) }
    intensityMinutes()?.let { add("Intensity" to "$it min") }
    stressAvg?.let { add("Stress avg" to it.roundToInt().toString()) }
    stressMax?.let { add("Stress max" to it.roundToInt().toString()) }
    bodyBatteryHigh?.let { add("BB high" to it.roundToInt().toString()) }
    bodyBatteryLow?.let { add("BB low" to it.roundToInt().toString()) }
    floorsUp?.let {
        val goal = floorsGoal?.roundToInt()?.takeIf { g -> g > 0 }
        add("Floors up" to if (goal != null) "${it.roundToInt()} / $goal" else it.roundToInt().toString())
    }
    spo2Avg?.let { add("SpO2" to "${it.roundToInt()}%") }
    respirationAvg?.let { add("Breathing" to fmt.respiration(it)) }
    hrvLastNight?.let { add("HRV last night" to formatHrv(it)) }
    hrvStatusLabel(hrvStatus)?.let { add("HRV status" to it) }
    hrvWeeklyAvg?.let { add("HRV 7-day avg" to formatHrv(it)) }
    hrvBaselineText(this@metricRows)?.let { add("HRV baseline" to it) }
}

private fun DailyHealth.intensityMinutes(): Int? = intensityScore()?.takeIf { it > 0 }?.roundToInt()

private val healthDateFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())

private fun formatHealthDate(iso: String): String =
    runCatching { LocalDate.parse(iso).format(healthDateFmt) }.getOrDefault(iso)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HealthDatePickerDialog(
    selected: String,
    available: Set<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val years = remember(available) {
        available.mapNotNull { runCatching { LocalDate.parse(it).year }.getOrNull() }
    }
    val yearRange = if (years.isEmpty()) 2000..2100 else years.min()..years.max()
    val selectable = remember(available) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                utcMillisToIso(utcTimeMillis) in available

            override fun isSelectableYear(year: Int): Boolean = year in yearRange
        }
    }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = isoToUtcMillis(selected),
        yearRange = yearRange,
        selectableDates = selectable,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val iso = state.selectedDateMillis?.let(::utcMillisToIso)
                    if (iso != null && iso in available) onPick(iso) else onDismiss()
                },
            ) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    ) {
        DatePicker(state = state)
    }
}

private fun isoToUtcMillis(iso: String): Long =
    LocalDate.parse(iso).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun utcMillisToIso(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toString()

