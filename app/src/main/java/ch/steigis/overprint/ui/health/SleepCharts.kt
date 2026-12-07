package ch.steigis.overprint.ui.health

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import ch.steigis.overprint.domain.model.DailyHealth
import ch.steigis.overprint.ui.components.ChartCard
import java.time.LocalDate
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Deep, light, REM, awake: the order of Garmin's sleep levels 0..3. */
internal val SleepStageColors = listOf(
    Color(0xFF24357A),
    Color(0xFF5B8CFF),
    Color(0xFF9B7EDE),
    Color(0xFFF5C56E),
)
internal val SleepStageNames = listOf("Deep", "Light", "REM", "Awake")

/** Sleep without a stage split (older watches, or nights Garmin did not stage). */
internal val SleepUnstagedColor = Color(0xFF6C5CE7)

/** Seconds per stage (deep, light, REM, awake), or null when Garmin gave no stage times. */
internal fun DailyHealth.sleepStageSeconds(): List<Double>? {
    val stages = listOf(sleepDeepSeconds, sleepLightSeconds, sleepRemSeconds, sleepAwakeSeconds)
    if (stages.all { it == null }) return null
    return stages.map { it ?: 0.0 }
}

/** "7h 02m", or "45m" under an hour. */
internal fun formatSleepDuration(seconds: Double): String {
    val minutes = (seconds / 60.0).roundToInt().coerceAtLeast(0)
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) String.format(Locale.US, "%dh %02dm", h, m) else "${m}m"
}

/**
 * Clock time of one of Garmin's local sleep timestamps, in hours from the midnight that starts
 * [date]: going to bed at 23:30 the evening before is -0.5, waking at 07:15 is 7.25. Keeping
 * bedtimes negative lets a week of them average across midnight.
 */
internal fun sleepClockHours(localMillis: Long?, date: String): Double? {
    if (localMillis == null) return null
    val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
    return (localMillis - day.toEpochDay() * 86_400_000L) / 3_600_000.0
}

/** Hours from midnight as a 24-hour clock time: -0.5 is "23:30". */
internal fun formatClock(hours: Double): String {
    val minutes = Math.floorMod((hours * 60.0).roundToInt(), 24 * 60)
    return String.format(Locale.US, "%02d:%02d", minutes / 60, minutes % 60)
}

/**
 * Y range for clock hours: whole hours, spanning a multiple of four so [LineChart]'s five ticks
 * land on full hours (22:00, 01:00, 04:00, ...).
 */
internal fun sleepClockAxis(hours: List<Double>): Pair<Double, Double> {
    val low = floor(hours.minOrNull() ?: 0.0)
    val high = ceil(hours.maxOrNull() ?: 8.0)
    val span = (ceil((high - low).coerceAtLeast(4.0) / 4.0) * 4.0)
    return low to low + span
}

/** "23:02 – 07:08", when Garmin gave both bedtime and wake time. */
internal fun sleepWindowText(day: DailyHealth): String? {
    val start = sleepClockHours(day.sleepStartLocal, day.date) ?: return null
    val end = sleepClockHours(day.sleepEndLocal, day.date) ?: return null
    return "${formatClock(start)} – ${formatClock(end)}"
}

internal fun sleepQualityLabel(quality: String?): String? =
    quality?.takeIf { it.isNotBlank() }?.lowercase()?.replaceFirstChar { it.uppercase() }?.replace('_', ' ')

/**
 * Coloured keys for the sleep stages. [labels] replaces the stage names, e.g. with the time spent
 * in each; [extra] adds keys of its own after them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepStageLegend(
    labels: List<String> = SleepStageNames,
    extra: List<Pair<String, Color>> = emptyList(),
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        (labels.zip(SleepStageColors) + extra).forEach { (label, color) ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(color),
                )
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * The night that ended on [day]: time asleep, score and rating, bedtime and wake time, and how
 * the night split into stages. Built from the daily totals alone, so it also shows for days whose
 * stage timeline Garmin has offloaded.
 */
@Composable
internal fun DaySleepCard(day: DailyHealth) {
    val stages = day.sleepStageSeconds()
    val asleep = day.sleepSeconds ?: stages?.take(3)?.sum()?.takeIf { it > 0 } ?: return
    ChartCard(
        title = "Sleep",
        headline = listOfNotNull(
            formatSleepDuration(asleep),
            day.sleepScore?.let { "score ${it.roundToInt()}" },
            sleepQualityLabel(day.sleepQuality),
        ).joinToString(" · "),
        subtitle = listOfNotNull(
            sleepWindowText(day),
            day.sleepBodyBatteryChange?.let { "body battery ${String.format(Locale.US, "%+d", it.roundToInt())}" },
        ).joinToString(" · ").ifEmpty { null },
    ) {
        if (stages == null || stages.sum() <= 0.0) return@ChartCard
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(7.dp)),
        ) {
            stages.forEachIndexed { i, seconds ->
                if (seconds <= 0.0) return@forEachIndexed
                Box(
                    Modifier
                        .weight(seconds.toFloat())
                        .fillMaxHeight()
                        .background(SleepStageColors[i]),
                )
            }
        }
        // Garmin's stage percentages are shares of the time asleep; awake time stands apart.
        val sleptStages = stages.take(3).sum()
        SleepStageLegend(
            labels = SleepStageNames.mapIndexed { i, name ->
                val seconds = stages[i]
                val share = if (i < 3 && sleptStages > 0) " · ${(seconds / sleptStages * 100).roundToInt()}%" else ""
                "$name ${formatSleepDuration(seconds)}$share"
            },
        )
    }
}
