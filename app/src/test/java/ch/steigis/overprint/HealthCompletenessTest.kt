package ch.steigis.overprint

import ch.steigis.overprint.data.remote.garmin.HEALTH_REFRESH_RUN_DAYS
import ch.steigis.overprint.data.remote.garmin.consecutiveRuns
import ch.steigis.overprint.data.remote.garmin.garminDataFinal
import ch.steigis.overprint.data.remote.garmin.healthDaysGarminCutShort
import ch.steigis.overprint.data.remote.garmin.healthDaysToRefresh
import ch.steigis.overprint.data.remote.garmin.incompleteHealthDays
import ch.steigis.overprint.data.remote.garmin.legacyHealthDayStatus
import ch.steigis.overprint.data.remote.garmin.parseSummaryTimes
import ch.steigis.overprint.data.remote.garmin.refreshOutcomeMessage
import ch.steigis.overprint.domain.model.HealthDayStatus
import ch.steigis.overprint.ui.health.DayCompleteness
import ch.steigis.overprint.ui.health.dayStatusText
import ch.steigis.overprint.ui.settings.healthDaysSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class HealthCompletenessTest {
    private val zone = ZoneId.of("Europe/Zurich")
    private val today = LocalDate.parse("2026-12-11")

    /** Wall-clock time read as UTC, the way Garmin's "local" times are stored. */
    private fun local(iso: String) = LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC).toEpochMilli()

    /** A real instant in Zurich. */
    private fun at(iso: String) = LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun summaryTimesOfThePastDayAndOfToday() {
        // Shapes as Garmin's usersummary/daily returns them.
        val past = """{"calendarDate":"2026-12-10","wellnessEndTimeGmt":"2026-12-10T23:00:00.0",
            "wellnessEndTimeLocal":"2026-12-11T00:00:00.0","lastSyncTimestampGMT":null}"""
        val current = """{"calendarDate":"2026-12-11","wellnessEndTimeLocal":"2026-12-11T16:54:00.0",
            "lastSyncTimestampGMT":"2026-12-11T15:55:32.351"}"""
        val p = parseSummaryTimes(past)!!
        assertEquals(local("2026-12-11T00:00"), p.dataEndLocal)
        assertNull(p.lastUploadMillis)
        val c = parseSummaryTimes(current)!!
        assertEquals(local("2026-12-11T16:54"), c.dataEndLocal)
        assertEquals(LocalDateTime.parse("2026-12-11T15:55:32.351").toInstant(ZoneOffset.UTC).toEpochMilli(), c.lastUploadMillis)
        assertNull(parseSummaryTimes("not json"))
    }

    @Test
    fun completeOnlyWhenGarminHadTheWholeDayAndTheCurvesCameAfter() {
        val whole = HealthDayStatus(
            date = "2026-12-08",
            dataEndLocal = local("2026-12-09T00:00"),
            summaryFetchedAtMillis = 1_000L,
            seriesFetchedAtMillis = 2_000L,
        )
        assertTrue(whole.complete)
        assertFalse(whole.copy(dataEndLocal = local("2026-12-08T16:03")).complete)
        assertFalse(whole.copy(seriesFetchedAtMillis = 500L).complete)
        assertFalse(whole.copy(seriesFetchedAtMillis = null).complete)
        assertFalse(whole.copy(dataEndLocal = null).complete)
    }

    @Test
    fun legacyDayStoredLateWithAFullCurveIsTrusted() {
        val status = legacyHealthDayStatus("2026-11-20", at("2026-11-25T08:00"), at("2026-11-20T23:58"), zone)
        assertTrue(status.complete)
    }

    @Test
    fun legacyDayStoredWhileItWasGoingOnIsUnverified() {
        // The case on the emulator: stored at 20:52 on the day itself, curves ending at 16:03.
        val status = legacyHealthDayStatus("2026-12-08", at("2026-12-08T20:52"), at("2026-12-08T16:02"), zone)
        assertTrue(status.unverified)
        assertFalse(status.complete)
    }

    @Test
    fun legacyDayWithACutOffCurveIsUnverifiedEvenIfRewrittenLater() {
        // An HRV or sleep backfill rewrote updatedAtMillis days later.
        val status = legacyHealthDayStatus("2026-11-20", at("2026-11-30T08:00"), at("2026-11-20T14:00"), zone)
        assertTrue(status.unverified)
    }

    @Test
    fun legacyDayWithoutCurvesIsJudgedByWhenItWasStored() {
        assertTrue(legacyHealthDayStatus("2026-06-01", at("2026-11-30T08:00"), null, zone).complete)
    }

    private fun incomplete(date: String, fetchedAt: Long) = HealthDayStatus(
        date = date,
        dataEndLocal = local("${date}T15:00"),
        summaryFetchedAtMillis = fetchedAt,
        seriesFetchedAtMillis = fetchedAt,
    )

    private fun complete(date: String) = HealthDayStatus(
        date = date,
        dataEndLocal = HealthDayStatus.dayEndLocal(LocalDate.parse(date)),
        summaryFetchedAtMillis = 1L,
        seriesFetchedAtMillis = 1L,
    )

    @Test
    fun refreshPicksIncompleteDaysWithNewUploadsAndUnverifiedOnes() {
        val statuses = listOf(
            incomplete("2026-12-11", 100L), // today: the normal sync covers it
            incomplete("2026-12-10", 100L), // watch uploaded since: fetch again
            incomplete("2026-12-09", 900L), // fetched after the latest upload: nothing new
            complete("2026-12-08"),
            incomplete("2026-10-01", 100L), // old: left to the Refresh button
            HealthDayStatus("2026-09-15"), // never verified: fetched once whatever its age
        )
        assertEquals(listOf("2026-12-10", "2026-09-15"), healthDaysToRefresh(statuses, today, latestUploadMillis = 500L))
    }

    @Test
    fun withoutAnUploadTimeRecentIncompleteDaysAreFetched() {
        val statuses = listOf(incomplete("2026-12-10", 100L), incomplete("2026-12-09", 900L))
        assertEquals(listOf("2026-12-10", "2026-12-09"), healthDaysToRefresh(statuses, today, latestUploadMillis = null))
    }

    @Test
    fun refreshIsCappedNewestFirst() {
        val statuses = (1..40).map { HealthDayStatus(today.minusDays(it.toLong()).toString()) }
        val picked = healthDaysToRefresh(statuses, today, null, max = 5)
        assertEquals((1..5).map { today.minusDays(it.toLong()).toString() }, picked)
    }

    @Test
    fun refreshAllTakesEveryIncompletePastDayWhateverItsAgeNewestFirst() {
        val statuses = listOf(
            incomplete("2026-12-11", 100L), // today: still going on, not "incomplete"
            incomplete("2026-12-09", 900L), // no new upload: the sync would skip it, Refresh all doesn't
            complete("2026-12-08"),
            incomplete("2026-10-01", 100L), // old: the sync leaves it, Refresh all takes it
            HealthDayStatus("2026-09-15"),
        ) + (1..30).map { HealthDayStatus(LocalDate.parse("2026-06-01").plusDays(it.toLong()).toString()) }
        val picked = incompleteHealthDays(statuses, today)
        assertEquals(listOf("2026-12-09", "2026-10-01", "2026-09-15"), picked.take(3))
        assertEquals(33, picked.size) // no cap
    }

    @Test
    fun consecutiveDaysAreGroupedIntoRuns() {
        val runs = consecutiveRuns(listOf("2026-12-10", "2026-12-09", "2026-12-05", "2026-12-08", "bad"))
        assertEquals(
            listOf(
                LocalDate.parse("2026-12-05") to LocalDate.parse("2026-12-05"),
                LocalDate.parse("2026-12-08") to LocalDate.parse("2026-12-10"),
            ),
            runs,
        )
        val long = consecutiveRuns((0 until 30).map { LocalDate.parse("2026-01-01").plusDays(it.toLong()).toString() }, maxDays = 28)
        assertEquals(2, long.size)
        assertEquals(LocalDate.parse("2026-01-28"), long[0].second)
    }

    @Test
    fun dayStatusWording() {
        val partial = incomplete("2026-12-08", at("2026-12-08T20:52"))
        val text = dayStatusText("2026-12-08", partial, today, zone)
        assertEquals(DayCompleteness.INCOMPLETE, text.kind)
        assertEquals("Garmin had data up to 15:00 when this day was loaded.", text.detail)

        val todayText = dayStatusText("2026-12-11", incomplete("2026-12-11", 1L), today, zone)
        assertEquals(DayCompleteness.TODAY, todayText.kind)
        assertEquals("Garmin has data up to 15:00.", todayText.detail)

        assertEquals(DayCompleteness.UNVERIFIED, dayStatusText("2026-12-08", null, today, zone).kind)
        val done = dayStatusText("2026-12-08", complete("2026-12-08").copy(summaryFetchedAtMillis = at("2026-12-09T07:12"), seriesFetchedAtMillis = at("2026-12-09T07:13")), today, zone)
        assertEquals(DayCompleteness.COMPLETE, done.kind)
        assertEquals("Loaded 9 Dec, 07:12.", done.detail)
    }

    @Test
    fun garminDataIsFinalOnceTheWatchUploadedAfterTheDayOrAWeekPassed() {
        val date = "2026-12-08"
        // Asked while the day was going on: never final.
        assertFalse(garminDataFinal(date, at("2026-12-08T20:00"), at("2026-12-08T19:00"), zone))
        // Asked the next morning, but the watch last uploaded before midnight: it may still bring more.
        assertFalse(garminDataFinal(date, at("2026-12-09T08:00"), at("2026-12-08T22:00"), zone))
        // Asked after an upload that came after the day: Garmin has all the watch will send.
        assertTrue(garminDataFinal(date, at("2026-12-09T08:00"), at("2026-12-09T07:30"), zone))
        // No upload known: final only once the day is a week old.
        assertFalse(garminDataFinal(date, at("2026-12-12T08:00"), null, zone))
        assertTrue(garminDataFinal(date, at("2026-12-16T00:00"), null, zone))
    }

    @Test
    fun daysGarminCutShortAreCountedApartAndNotFetchedAgain() {
        val short = incomplete("2026-10-20", at("2026-12-10T09:00")).copy(garminFinalAtMillis = at("2026-12-10T09:00"))
        // A marker on a day that later reached midnight means nothing: the day is complete.
        val healed = complete("2026-10-21").copy(garminFinalAtMillis = 5L)
        // Incomplete but not known to be final: still worth asking again.
        val open = incomplete("2026-10-22", at("2026-10-22T18:00"))
        val statuses = listOf(short, healed, open)
        assertTrue(short.garminHasNoMoreData)
        assertFalse(healed.garminHasNoMoreData)
        assertEquals(listOf("2026-10-22"), incompleteHealthDays(statuses, today))
        assertEquals(listOf("2026-10-20"), healthDaysGarminCutShort(statuses, today))

        val text = dayStatusText("2026-10-20", short, today, zone)
        assertEquals(DayCompleteness.GARMIN_CUT_SHORT, text.kind)
        assertEquals("Garmin's data for this day stops at 15:00, and it has no more.", text.detail)
        assertNull(text.advice)
    }

    @Test
    fun theButtonFetchesInWeekLongRuns() {
        val days = (0 until 45).map { LocalDate.parse("2026-08-26").plusDays(it.toLong()).toString() }
        val runs = consecutiveRuns(days, HEALTH_REFRESH_RUN_DAYS)
        assertEquals(7, runs.size)
        assertTrue(runs.all { (from, to) -> from.plusDays(6) >= to })
    }

    @Test
    fun refreshOutcomeWording() {
        assertEquals("Fetched 1 day again. It is complete now.", refreshOutcomeMessage(1, 0, 0))
        assertEquals(
            "Fetched 1 day again. It is still incomplete: Garmin has no more data for it.",
            refreshOutcomeMessage(1, 1, 0),
        )
        assertEquals(
            "Fetched 1 day again. It is still incomplete: not all of its data came through. Try again later.",
            refreshOutcomeMessage(1, 0, 1),
        )
        assertEquals("Fetched 12 days again. All of them are complete now.", refreshOutcomeMessage(12, 0, 0))
        assertEquals(
            "Fetched 3 days again. 1 is still incomplete because Garmin has no more data for it.",
            refreshOutcomeMessage(3, 1, 0),
        )
        assertEquals(
            "Fetched 45 days again. 4 are still incomplete because Garmin has no more data for them. " +
                "1 did not come through in full. Try again later.",
            refreshOutcomeMessage(45, 4, 1),
        )
        assertEquals(
            "Fetched 5 days again. 2 did not come through in full. Try again later.",
            refreshOutcomeMessage(5, 0, 2),
        )
    }

    @Test
    fun settingsHealthDaysWording() {
        assertEquals("No earlier health day is incomplete.", healthDaysSummary(0, 0))
        assertEquals(
            "1 earlier health day may be incomplete. Refresh fetches it again from Garmin.",
            healthDaysSummary(1, 0),
        )
        assertEquals(
            "31 earlier health days may be incomplete. Refresh fetches them again from Garmin, newest first. " +
                "Garmin has no more data for 1 incomplete day, so it is not fetched again.",
            healthDaysSummary(31, 1),
        )
        assertEquals(
            "No earlier health day needs fetching again. " +
                "Garmin has no more data for 14 incomplete days, so they are not fetched again.",
            healthDaysSummary(0, 14),
        )
    }
}
