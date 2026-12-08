package ch.steigis.overprint.ui.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.steigis.overprint.domain.format.Formatters
import ch.steigis.overprint.domain.model.DailyHealth
import ch.steigis.overprint.domain.model.DailyTraining
import ch.steigis.overprint.domain.stats.TrendPoint
import ch.steigis.overprint.ui.components.BarChart
import ch.steigis.overprint.ui.components.ChartCard
import ch.steigis.overprint.ui.components.ChartLine
import ch.steigis.overprint.ui.components.LineChart
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// ---- Pure helpers (unit tested) ----

/** Garmin's intensity minutes for a day: vigorous minutes count double. */
internal fun DailyHealth.intensityScore(): Double? {
    if (intensityModerate == null && intensityVigorous == null) return null
    return (intensityModerate ?: 0.0) + 2.0 * (intensityVigorous ?: 0.0)
}

/** Intensity minutes per week (Monday to Sunday), oldest week first. */
internal fun weeklyIntensity(days: List<DailyHealth>): List<Pair<LocalDate, Double>> =
    days.mapNotNull { day ->
        val score = day.intensityScore() ?: return@mapNotNull null
        val date = runCatching { LocalDate.parse(day.date) }.getOrNull() ?: return@mapNotNull null
        date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) to score
    }.groupBy({ it.first }, { it.second })
        .map { (week, scores) -> week to scores.sum() }
        .sortedBy { it.first }

/** Garmin's weekly intensity-minutes goal as last synced, else its default of 150. */
internal fun intensityGoal(days: List<DailyHealth>): Double =
    days.sortedByDescending { it.date }.firstNotNullOfOrNull { it.intensityMinutesGoal?.takeIf { g -> g > 0 } } ?: 150.0

/** Average resting heart rate of the seven days ending on [date], from the days stored. */
internal fun restingHrWeekAverage(days: List<DailyHealth>, date: String): Double? {
    val end = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
    val start = end.minusDays(6)
    val values = days.mapNotNull { day ->
        val d = runCatching { LocalDate.parse(day.date) }.getOrNull() ?: return@mapNotNull null
        day.restingHr?.takeIf { !d.isBefore(start) && !d.isAfter(end) }
    }
    return values.takeIf { it.isNotEmpty() }?.average()
}

private fun phraseLabel(phrase: String): String =
    phrase.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

/** "STRAINED_1" -> "Strained": Garmin's training status phrase without its feedback number. */
internal fun trainingStatusLabel(phrase: String?): String? {
    val p = phrase?.takeIf { it.isNotBlank() } ?: return null
    return phraseLabel(p.replace(Regex("_\\d+$"), ""))
}

/** "AEROBIC_HIGH_SHORTAGE" -> "High aerobic shortage", as Garmin Connect words it. */
internal fun loadFocusLabel(phrase: String?): String? {
    val p = phrase?.takeIf { it.isNotBlank() }?.uppercase() ?: return null
    val named = p.replace("AEROBIC_LOW", "LOW_AEROBIC").replace("AEROBIC_HIGH", "HIGH_AEROBIC")
    return phraseLabel(named.replace(Regex("_\\d+$"), ""))
}

/**
 * For each dated value, the lowest value of the [days] days ending on its date. Garmin's daily race
 * predictions alternate between two levels from one day to the next; the lower one is the
 * prediction Garmin Connect shows, so the rolling minimum follows it without the zigzag.
 */
internal fun rollingMin(values: List<Pair<LocalDate, Double>>, days: Int): List<Pair<LocalDate, Double>> {
    // Sliding window over the sorted values: the deque holds the window's candidates for the
    // minimum in increasing order, so each value goes in and out once.
    val window = ArrayDeque<Pair<LocalDate, Double>>()
    return values.sortedBy { it.first }.map { (date, value) ->
        while (window.isNotEmpty() && window.last().second >= value) window.removeLast()
        window.addLast(date to value)
        val from = date.minusDays((days - 1).toLong())
        while (window.first().first.isBefore(from)) window.removeFirst()
        date to window.first().second
    }
}

/** "+0:42" or "−1:05" for a change in race time; null when it rounds to nothing. */
internal fun raceTimeDelta(seconds: Double): String? {
    val s = seconds.roundToInt()
    if (s == 0) return null
    val a = abs(s)
    val text = if (a >= 3600) {
        String.format(Locale.US, "%d:%02d:%02d", a / 3600, (a % 3600) / 60, a % 60)
    } else {
        String.format(Locale.US, "%d:%02d", a / 60, a % 60)
    }
    return (if (s < 0) "−" else "+") + text
}

// ---- The tab ----

private val AcuteLoadColor = Color(0xFF3583F3)
private val ChronicLoadColor = Color(0xFF24357A)
private val LowAerobicColor = Color(0xFF5DADE2)
private val HighAerobicColor = Color(0xFFF39C12)
private val AnaerobicColor = Color(0xFF9B59D0)
private val IntensityColor = Color(0xFFF169EF)
private val RunningColor = Color(0xFF3583F3)
private val CyclingColor = Color(0xFFE67E22)
private val FitnessAgeColor = Color(0xFF2BB673)

private data class RaceDistance(val name: String, val km: Double, val color: Color, val time: (DailyTraining) -> Double?)

private val RaceDistances = listOf(
    RaceDistance("5K", 5.0, Color(0xFFE24B4B)) { it.race5k },
    RaceDistance("10K", 10.0, Color(0xFFF5A524)) { it.race10k },
    RaceDistance("Half marathon", 21.0975, Color(0xFF2BB673)) { it.raceHalf },
    RaceDistance("Marathon", 42.195, Color(0xFF3583F3)) { it.raceMarathon },
)

/**
 * Garmin's training metrics: training status and load, load focus, weekly intensity minutes,
 * VO2 max, fitness age and race predictions. [training] and [days] come newest first.
 */
@Composable
internal fun TrainingTab(training: List<DailyTraining>, days: List<DailyHealth>, fmt: Formatters) {
    var range by rememberSaveable { mutableStateOf(HealthRange.MONTH) }
    val window = remember(training, range) { training.inRange(range) { it.date } }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HealthRangeChips(range) { range = it }
        if (training.isEmpty() && days.none { it.intensityScore() != null }) {
            Text(
                "No training data yet. Refresh activities to pull it from Garmin.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TrainingStatusCard(training, window, range)
        LoadFocusCard(training)
        IntensityWeeksCard(days, range)
        Vo2MaxCard(training, window, range)
        FitnessAgeCard(training, window, range)
        RacePredictionsCard(training, window, range, fmt)
    }
}

private val shortDateFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())

private fun shortDate(iso: String): String =
    runCatching { LocalDate.parse(iso).format(shortDateFmt) }.getOrDefault(iso)

@Composable
private fun TrainingStatusCard(training: List<DailyTraining>, window: List<DailyTraining>, range: HealthRange) {
    val latest = training.firstOrNull { it.trainingStatus != null || it.acuteLoad != null } ?: return
    val acute = remember(window, range) { datedTrend(window, range, { it.date }) { it.acuteLoad } }
    val chronic = remember(window, range) { datedTrend(window, range, { it.date }) { it.chronicLoad } }
    val low = remember(window, range) { datedTrend(window, range, { it.date }) { it.optimalLoadMin } }
    val high = remember(window, range) { datedTrend(window, range, { it.date }) { it.optimalLoadMax } }
    ChartCard(
        title = "Training status",
        headline = trainingStatusLabel(latest.trainingStatus) ?: "Training load",
        subtitle = listOfNotNull(
            latest.trainingStatusSince?.let { "since ${shortDate(it)}" },
            latest.acuteLoad?.let { acuteLoad ->
                val optimal = if (latest.optimalLoadMin != null && latest.optimalLoadMax != null) {
                    " (optimal ${latest.optimalLoadMin.roundToInt()}–${latest.optimalLoadMax.roundToInt()})"
                } else {
                    ""
                }
                "acute load ${acuteLoad.roundToInt()}$optimal"
            },
            latest.loadRatio?.let { ratio ->
                val status = latest.loadRatioStatus?.let { " ${phraseLabel(it).lowercase()}" }.orEmpty()
                "load ratio ${String.format(Locale.US, "%.1f", ratio)}$status"
            },
        ).joinToString(" · ").ifEmpty { null },
    ) {
        if (acute.isEmpty()) return@ChartCard
        LineChart(
            points = acute,
            lineColor = AcuteLoadColor,
            extra = if (chronic.isNotEmpty()) listOf(ChartLine(chronic, ChronicLoadColor, dashed = true)) else emptyList(),
            band = (low to high).takeIf { low.isNotEmpty() && high.isNotEmpty() },
            yFormatter = { String.format(Locale.US, "%.0f", it) },
        )
        val mean = if (range.pointUnit == "day") "" else " (${range.pointUnit}ly mean)"
        LegendRow(
            listOfNotNull(
                "Acute load, 7 days$mean" to AcuteLoadColor,
                ("Dashed: chronic, 28 days" to ChronicLoadColor).takeIf { chronic.isNotEmpty() },
                ("Band: optimal range" to MaterialTheme.colorScheme.onSurfaceVariant).takeIf { low.isNotEmpty() },
            ),
        )
    }
}

@Composable
private fun LoadFocusCard(training: List<DailyTraining>) {
    val latest = training.firstOrNull { it.loadAerobicLow != null || it.loadAerobicHigh != null || it.loadAnaerobic != null }
        ?: return
    data class Focus(val name: String, val value: Double?, val min: Double?, val max: Double?, val color: Color)
    val rows = listOf(
        Focus("Anaerobic", latest.loadAnaerobic, latest.loadAnaerobicTargetMin, latest.loadAnaerobicTargetMax, AnaerobicColor),
        Focus("High aerobic", latest.loadAerobicHigh, latest.loadAerobicHighTargetMin, latest.loadAerobicHighTargetMax, HighAerobicColor),
        Focus("Low aerobic", latest.loadAerobicLow, latest.loadAerobicLowTargetMin, latest.loadAerobicLowTargetMax, LowAerobicColor),
    )
    val scale = rows.maxOf { maxOf(it.value ?: 0.0, it.max ?: 0.0) }.coerceAtLeast(1.0) * 1.08
    ChartCard(
        title = "Load focus",
        headline = loadFocusLabel(latest.loadFocusFeedback) ?: "Last 4 weeks",
        subtitle = "Training load of the last four weeks by type, as of ${shortDate(latest.date)}. " +
            "The light band is Garmin's target range.",
    ) {
        val track = MaterialTheme.colorScheme.surfaceVariant
        rows.forEach { row ->
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.name, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    Text(
                        listOfNotNull(
                            row.value?.roundToInt()?.toString(),
                            if (row.min != null && row.max != null) "target ${row.min.roundToInt()}–${row.max.roundToInt()}" else null,
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                    val r = CornerRadius(size.height / 2f, size.height / 2f)
                    fun x(v: Double) = (v / scale * size.width).toFloat().coerceIn(0f, size.width)
                    drawRoundRect(track, cornerRadius = r)
                    if (row.min != null && row.max != null) {
                        drawRoundRect(
                            row.color.copy(alpha = 0.25f),
                            topLeft = Offset(x(row.min), 0f),
                            size = Size((x(row.max) - x(row.min)).coerceAtLeast(2f), size.height),
                            cornerRadius = r,
                        )
                    }
                    row.value?.let { v ->
                        drawRoundRect(row.color, size = Size(x(v).coerceAtLeast(size.height), size.height), cornerRadius = r)
                    }
                }
            }
        }
    }
}

@Composable
private fun IntensityWeeksCard(days: List<DailyHealth>, range: HealthRange) {
    val weeks = remember(days) { weeklyIntensity(days) }
    if (weeks.isEmpty()) return
    val goal = remember(days) { intensityGoal(days) }
    val thisWeekStart = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val thisWeek = weeks.firstOrNull { it.first == thisWeekStart }?.second ?: 0.0
    val shown = remember(weeks, range) {
        val start = range.startOn(weeks.last().first.plusDays(6))
        val inRange = if (start == null) weeks else weeks.filter { !it.first.plusDays(6).isBefore(start) }
        // A week or a month is too short for a weekly chart: show at least the last eight weeks.
        if (inRange.size < 8) weeks.takeLast(8) else inRange
    }
    val weekFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val points = shown.map { (week, value) -> TrendPoint(week.toEpochDay() * 86_400_000L, value, week.format(weekFmt)) }
    val completed = shown.filter { it.first != thisWeekStart }
    ChartCard(
        title = "Intensity minutes",
        headline = "${thisWeek.roundToInt()} / ${goal.roundToInt()} this week",
        subtitle = buildString {
            append("Vigorous minutes count double")
            if (completed.isNotEmpty()) {
                append(" · avg ${completed.map { it.second }.average().roundToInt()} a week")
                append(" · goal met ${completed.count { it.second >= goal }} of ${completed.size} weeks")
            }
        },
    ) {
        LinearProgressIndicator(
            progress = { (thisWeek / goal).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            color = IntensityColor,
        )
        BarChart(points, barColor = IntensityColor, referenceY = goal)
        Text(
            "Dashed line is the weekly goal",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Vo2MaxCard(training: List<DailyTraining>, window: List<DailyTraining>, range: HealthRange) {
    val running = training.firstNotNullOfOrNull { it.vo2Max }
    val cycling = training.firstNotNullOfOrNull { it.vo2MaxCycling }
    if (running == null && cycling == null) return
    val runLine = remember(window, range) { datedTrend(window, range, { it.date }) { it.vo2Max } }
    val bikeLine = remember(window, range) { datedTrend(window, range, { it.date }) { it.vo2MaxCycling } }
    val main = runLine.ifEmpty { bikeLine }
    val change = main.takeIf { it.size >= 2 }?.let { it.last().value - it.first().value }
    ChartCard(
        title = "VO2 max",
        headline = listOfNotNull(
            running?.let { String.format(Locale.US, "%.1f running", it) },
            cycling?.let { String.format(Locale.US, "%.1f cycling", it) },
        ).joinToString(" · "),
        subtitle = listOfNotNull(
            "ml/kg/min",
            change?.let { String.format(Locale.US, "%+.1f over %s", it, range.label.lowercase()) },
            "updated when an activity gives Garmin a new estimate",
        ).joinToString(" · "),
    ) {
        if (main.isEmpty()) {
            Text(
                "No new estimate in this range.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@ChartCard
        }
        LineChart(
            points = main,
            lineColor = if (runLine.isNotEmpty()) RunningColor else CyclingColor,
            extra = if (runLine.isNotEmpty() && bikeLine.isNotEmpty()) listOf(ChartLine(bikeLine, CyclingColor)) else emptyList(),
            // VO2 max moves in tenths; whole numbers would repeat along the axis.
            yFormatter = { String.format(Locale.US, "%.1f", it) },
        )
        LegendRow(
            listOfNotNull(
                ("Running" to RunningColor).takeIf { runLine.isNotEmpty() },
                ("Cycling" to CyclingColor).takeIf { bikeLine.isNotEmpty() },
            ),
        )
    }
}

@Composable
private fun FitnessAgeCard(training: List<DailyTraining>, window: List<DailyTraining>, range: HealthRange) {
    val latest = training.firstOrNull { it.fitnessAge != null } ?: return
    val line = remember(window, range) { datedTrend(window, range, { it.date }) { it.fitnessAge } }
    ChartCard(
        title = "Fitness age",
        headline = String.format(Locale.US, "%.1f years", latest.fitnessAge),
        subtitle = listOfNotNull(
            latest.chronologicalAge?.let { "actual age ${it.roundToInt()}" },
            latest.achievableFitnessAge?.let { String.format(Locale.US, "achievable %.1f", it) },
        ).joinToString(" · ").ifEmpty { null },
    ) {
        if (line.size >= 2) {
            LineChart(
                points = line,
                lineColor = FitnessAgeColor,
                yFormatter = { String.format(Locale.US, "%.1f", it) },
            )
        }
    }
}

@Composable
private fun RacePredictionsCard(
    training: List<DailyTraining>,
    window: List<DailyTraining>,
    range: HealthRange,
    fmt: Formatters,
) {
    val latest = training.firstOrNull { it.race5k != null || it.raceMarathon != null } ?: return
    // Window is newest first: its last entry with a time is where the range starts.
    val first = window.lastOrNull { it.race5k != null || it.raceMarathon != null }
    // Best prediction of the last 7 days per distance and date (see rollingMin).
    val best = remember(training) {
        RaceDistances.associateWith { d ->
            rollingMin(
                training.mapNotNull { day ->
                    val time = d.time(day) ?: return@mapNotNull null
                    runCatching { LocalDate.parse(day.date) }.getOrNull()?.let { it to time }
                },
                days = 7,
            ).associate { (date, time) -> date.toString() to time }
        }
    }
    val lines = remember(window, range, best) {
        RaceDistances.map { d -> d to datedTrend(window, range, { it.date }) { day -> best.getValue(d)[day.date]?.div(d.km) } }
            .filter { it.second.isNotEmpty() }
    }
    ChartCard(
        title = "Race predictions",
        subtitle = "Best prediction of the 7 days to ${shortDate(latest.date)}" +
            (first?.takeIf { it.date != latest.date }?.let { ", change since ${shortDate(it.date)}" } ?: ""),
    ) {
        RaceDistances.forEach { d ->
            // A distance missing on the newest day keeps its own newest value; dates are ISO, so
            // they compare as strings.
            val byDate = best.getValue(d)
            val time = byDate.keys.filter { it <= latest.date }.maxOrNull()?.let(byDate::getValue) ?: return@forEach
            val before = first?.let { start -> byDate.keys.filter { it >= start.date }.minOrNull()?.let(byDate::getValue) }
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(d.name, style = MaterialTheme.typography.bodyMedium, color = d.color, modifier = Modifier.weight(1f))
                Text(
                    fmt.duration(time),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(76.dp),
                )
                Text(
                    fmt.pace(time / d.km),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(72.dp),
                )
                val delta = before?.let { raceTimeDelta(time - it) }
                Text(
                    delta.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    // Faster (a negative change) is better.
                    color = when {
                        delta == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        time < before -> Color(0xFF2BB673)
                        else -> Color(0xFFE24B4B)
                    },
                    modifier = Modifier.width(64.dp),
                )
            }
        }
        if (lines.isEmpty()) return@ChartCard
        LineChart(
            points = lines.first().second,
            lineColor = lines.first().first.color,
            extra = lines.drop(1).map { (d, points) -> ChartLine(points, d.color) },
            yFormatter = { secPerKm ->
                val v = if (fmt.metric) secPerKm else secPerKm * 1.609344
                val total = v.roundToInt()
                String.format(Locale.US, "%d:%02d", total / 60, total % 60)
            },
        )
        Text(
            "Predicted pace per ${fmt.distanceUnit()} — lower is faster",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LegendRow(items: List<Pair<String, Color>>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items.forEach { (label, color) ->
            Text(label, style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}
