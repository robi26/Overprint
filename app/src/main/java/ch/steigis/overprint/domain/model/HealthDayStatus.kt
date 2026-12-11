package ch.steigis.overprint.domain.model

import java.time.LocalDate
import java.time.ZoneOffset

/**
 * How complete the stored copy of one day's health is.
 *
 * Garmin's daily summary says how far its data for the day reaches ([dataEndLocal]): the time of
 * the watch's latest upload while the day is going on, the following midnight once Garmin has the
 * whole day. The stored copy is complete when Garmin had the whole day at the time the totals were
 * fetched, and the curves were fetched no earlier than that.
 */
data class HealthDayStatus(
    val date: String,
    /** Garmin's wellnessEndTimeLocal at the last fetch: local wall-clock millis read as UTC. */
    val dataEndLocal: Long? = null,
    /** When the day's totals (its daily summary) were last asked for. */
    val summaryFetchedAtMillis: Long? = null,
    /** When all of the day's curves were last asked for. */
    val seriesFetchedAtMillis: Long? = null,
    /** When the watch last uploaded, as Garmin reports it with the current day's summary only. */
    val lastUploadMillis: Long? = null,
) {
    val garminHadWholeDay: Boolean
        get() {
            val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return false
            return dataEndLocal != null && dataEndLocal >= dayEndLocal(day)
        }

    val complete: Boolean
        get() = garminHadWholeDay &&
            summaryFetchedAtMillis != null &&
            seriesFetchedAtMillis != null &&
            seriesFetchedAtMillis >= summaryFetchedAtMillis

    /** Never checked against Garmin's own end of data: stored before the app tracked it. */
    val unverified: Boolean
        get() = summaryFetchedAtMillis == null || seriesFetchedAtMillis == null

    companion object {
        /** The midnight that ends [date], as local wall-clock millis read as UTC. */
        fun dayEndLocal(date: LocalDate): Long =
            date.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    }
}
