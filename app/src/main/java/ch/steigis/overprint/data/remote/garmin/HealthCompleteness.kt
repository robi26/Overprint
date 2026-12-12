package ch.steigis.overprint.data.remote.garmin

import ch.steigis.overprint.domain.model.HealthDayStatus
import java.time.LocalDate
import java.time.ZoneId

/** At most this many past days are fetched again per sync, newest first; the rest wait for the next one. */
internal const val HEALTH_REFRESH_PER_SYNC = 14

/**
 * Longest run of consecutive days fetched again in one go. A run is stored only once it is all
 * in, so this is what a cancel or a lasting rate limit can lose: about a minute of requests.
 */
internal const val HEALTH_REFRESH_RUN_DAYS = 7

/** Without a known watch upload, a day this long over is taken as final at Garmin. */
private const val GARMIN_FINAL_AFTER_DAYS = 7L

/**
 * The two times Garmin's daily summary gives about the data behind it. [dataEndLocal] is
 * `wellnessEndTimeLocal` (how far the day's data reaches, local wall-clock millis read as UTC);
 * [lastUploadMillis] is `lastSyncTimestampGMT`, which Garmin fills in for the current day only.
 */
data class SummaryTimes(val dataEndLocal: Long?, val lastUploadMillis: Long?)

internal fun parseSummaryTimes(body: String): SummaryTimes? {
    val root = body.jsonObjectOrNull() ?: return null
    return SummaryTimes(
        dataEndLocal = root.str("wellnessEndTimeLocal")?.let(::parseGmtMillis),
        lastUploadMillis = root.str("lastSyncTimestampGMT")?.let(::parseGmtMillis),
    )
}

/**
 * Status for a day stored before the app tracked completeness. Trusted as complete only when it
 * was stored a full day after it ended and its heart-rate curve (if any) runs to within two hours
 * of midnight; otherwise it is left unverified, so the next sync fetches it once more.
 *
 * The second test is there because older code rewrote `updatedAtMillis` when it filled in HRV or
 * sleep later, which can make a day cut off at its first fetch look like it was stored late.
 */
internal fun legacyHealthDayStatus(
    date: String,
    updatedAtMillis: Long,
    lastHeartRateMillis: Long?,
    zone: ZoneId = ZoneId.systemDefault(),
): HealthDayStatus {
    val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return HealthDayStatus(date)
    val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val storedLate = updatedAtMillis >= end + DAY_MILLIS
    val curveReachesEnd = lastHeartRateMillis == null || lastHeartRateMillis >= end - 2 * HOUR_MILLIS
    if (!(storedLate && curveReachesEnd)) return HealthDayStatus(date)
    return HealthDayStatus(
        date = date,
        dataEndLocal = HealthDayStatus.dayEndLocal(day),
        summaryFetchedAtMillis = updatedAtMillis,
        seriesFetchedAtMillis = updatedAtMillis,
    )
}

/**
 * Past days a sync should fetch again, newest first, at most [max].
 *
 * - An unverified day (stored before the app tracked this, or whose curves never came in full)
 *   is fetched whatever its age, once: afterwards it has a real status.
 * - A recent incomplete day is fetched again only when the watch has uploaded since it was last
 *   fetched ([latestUploadMillis], from today's summary). Without that time it is fetched anyway.
 *   Older incomplete days are left to the Refresh button: a day Garmin never got the end of
 *   would otherwise be asked for on every sync, forever.
 */
internal fun healthDaysToRefresh(
    statuses: List<HealthDayStatus>,
    today: LocalDate,
    latestUploadMillis: Long?,
    max: Int = HEALTH_REFRESH_PER_SYNC,
): List<String> {
    val todayIso = today.toString()
    val recentFrom = today.minusDays((HEALTH_RECENT_DAYS - 1).toLong()).toString()
    return statuses.asSequence()
        .filter { it.date < todayIso && !it.complete }
        .filter { s ->
            s.unverified || (
                s.date >= recentFrom &&
                    (latestUploadMillis == null || latestUploadMillis > (s.summaryFetchedAtMillis ?: 0L))
                )
        }
        .map { it.date }
        .sortedDescending()
        .take(max)
        .toList()
}

/**
 * Whether Garmin's answer for [date], fetched at [fetchedAtMillis], is all it will ever have: the
 * day was over by then and the watch had uploaded since ([latestUploadMillis]), or, without a known
 * upload, the day was over for a week. A day still short then is short at Garmin for good.
 */
internal fun garminDataFinal(
    date: String,
    fetchedAtMillis: Long,
    latestUploadMillis: Long?,
    zone: ZoneId = ZoneId.systemDefault(),
): Boolean {
    val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return false
    val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    if (fetchedAtMillis < end) return false
    return (latestUploadMillis != null && latestUploadMillis >= end) ||
        fetchedAtMillis >= end + GARMIN_FINAL_AFTER_DAYS * DAY_MILLIS
}

/**
 * Every stored past day that is not complete and that Garmin may still have more of, newest
 * first: what Settings → Refresh incomplete days fetches. Unlike [healthDaysToRefresh] it has no
 * age limit, no cap and no upload check, because the person asked for it. Days Garmin has no more
 * data for ([HealthDayStatus.garminHasNoMoreData]) are left out: asking again changes nothing.
 */
internal fun incompleteHealthDays(statuses: Collection<HealthDayStatus>, today: LocalDate): List<String> {
    val todayIso = today.toString()
    return statuses
        .filter { it.date < todayIso && !it.complete && !it.garminHasNoMoreData }
        .map { it.date }
        .sortedDescending()
}

/** Past days that are incomplete because Garmin itself never got all of them, newest first. */
internal fun healthDaysGarminCutShort(statuses: Collection<HealthDayStatus>, today: LocalDate): List<String> {
    val todayIso = today.toString()
    return statuses
        .filter { it.date < todayIso && !it.complete && it.garminHasNoMoreData }
        .map { it.date }
        .sortedDescending()
}

/**
 * What Refresh incomplete days says at the end, after fetching [fetched] days again: of those,
 * [noMoreData] are still incomplete because Garmin has nothing more, and [notInFull] because some
 * of their data could not be fetched this time.
 */
internal fun refreshOutcomeMessage(fetched: Int, noMoreData: Int, notInFull: Int): String {
    val head = "Fetched $fetched ${if (fetched == 1) "day" else "days"} again."
    if (fetched == 1) {
        return when {
            noMoreData > 0 -> "$head It is still incomplete: Garmin has no more data for it."
            notInFull > 0 -> "$head It is still incomplete: not all of its data came through. Try again later."
            else -> "$head It is complete now."
        }
    }
    if (noMoreData == 0 && notInFull == 0) return "$head All of them are complete now."
    val parts = buildList {
        if (noMoreData == 1) add("1 is still incomplete because Garmin has no more data for it.")
        if (noMoreData > 1) add("$noMoreData are still incomplete because Garmin has no more data for them.")
        if (notInFull == 1) add("1 did not come through in full. Try again later.")
        if (notInFull > 1) add("$notInFull did not come through in full. Try again later.")
    }
    return (listOf(head) + parts).joinToString(" ")
}

/** Splits [dates] into runs of consecutive days, each at most [maxDays] long, oldest first. */
internal fun consecutiveRuns(dates: Collection<String>, maxDays: Int = 28): List<Pair<LocalDate, LocalDate>> {
    val sorted = dates.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.distinct().sorted()
    val runs = mutableListOf<Pair<LocalDate, LocalDate>>()
    sorted.forEach { day ->
        val last = runs.lastOrNull()
        if (last != null && last.second.plusDays(1) == day && last.first.plusDays((maxDays - 1).toLong()) >= day) {
            runs[runs.lastIndex] = last.first to day
        } else {
            runs += day to day
        }
    }
    return runs
}

private const val HOUR_MILLIS = 60L * 60L * 1000L
private const val DAY_MILLIS = 24L * HOUR_MILLIS
