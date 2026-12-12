package ch.steigis.overprint.ui.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.steigis.overprint.domain.model.HealthDayStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class DayCompleteness { TODAY, COMPLETE, INCOMPLETE, GARMIN_CUT_SHORT, UNVERIFIED }

/** [advice] says what refreshing would do; it is left out when the person is not signed in to Garmin. */
internal data class DayStatusText(
    val kind: DayCompleteness,
    val title: String,
    val detail: String,
    val advice: String? = null,
)

/** What the Health day says about how complete its stored copy is. */
internal fun dayStatusText(
    date: String,
    status: HealthDayStatus?,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): DayStatusText {
    val upTo = status?.dataEndLocal
        ?.takeUnless { status.garminHadWholeDay }
        ?.let { CLOCK.format(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC)) }
    return when {
        date == today.toString() -> DayStatusText(
            DayCompleteness.TODAY,
            "Today so far",
            upTo?.let { "Garmin has data up to $it." } ?: "The day is still going on.",
            "Every sync adds the rest.",
        )
        status == null || status.unverified -> DayStatusText(
            DayCompleteness.UNVERIFIED,
            "May be incomplete",
            "Overprint can't tell yet whether it has the whole day.",
            "The next sync checks it, or refresh it now.",
        )
        status.complete -> DayStatusText(
            DayCompleteness.COMPLETE,
            "Complete",
            status.summaryFetchedAtMillis?.let {
                "Loaded ${LOADED.format(Instant.ofEpochMilli(it).atZone(zone))}."
            } ?: "Garmin had the whole day when it was loaded.",
        )
        status.garminHasNoMoreData -> DayStatusText(
            DayCompleteness.GARMIN_CUT_SHORT,
            "Incomplete at Garmin",
            upTo?.let { "Garmin's data for this day stops at $it, and it has no more." }
                ?: "Garmin has no summary for this day, and it has no more.",
        )
        else -> DayStatusText(
            DayCompleteness.INCOMPLETE,
            "Incomplete",
            when {
                upTo != null -> "Garmin had data up to $upTo when this day was loaded."
                status.garminHadWholeDay -> "The graphs were loaded before Garmin had the whole day."
                else -> "Garmin had no summary for this day when it was loaded."
            },
            "Refresh to load it again.",
        )
    }
}

/** How complete the shown day is, with a button that fetches it again from Garmin. */
@Composable
internal fun HealthDayStatusRow(
    date: String,
    status: HealthDayStatus?,
    refreshEnabled: Boolean,
    signedIn: Boolean,
    onRefresh: (String) -> Unit,
) {
    val text = dayStatusText(date, status)
    val tint = when (text.kind) {
        DayCompleteness.COMPLETE -> MaterialTheme.colorScheme.primary
        DayCompleteness.INCOMPLETE -> MaterialTheme.colorScheme.error
        DayCompleteness.GARMIN_CUT_SHORT -> MaterialTheme.colorScheme.onSurfaceVariant
        DayCompleteness.UNVERIFIED -> MaterialTheme.colorScheme.tertiary
        DayCompleteness.TODAY -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon = when (text.kind) {
        DayCompleteness.COMPLETE -> Icons.Outlined.CheckCircle
        DayCompleteness.INCOMPLETE -> Icons.Outlined.WarningAmber
        DayCompleteness.GARMIN_CUT_SHORT -> Icons.Outlined.Info
        DayCompleteness.UNVERIFIED -> Icons.Outlined.HelpOutline
        DayCompleteness.TODAY -> Icons.Outlined.Schedule
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(text.title, color = tint, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
            Text(
                listOfNotNull(text.detail, text.advice?.takeIf { signedIn }).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (signedIn) {
            TextButton(onClick = { onRefresh(date) }, enabled = refreshEnabled) { Text("Refresh") }
        }
    }
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val LOADED = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.getDefault())
