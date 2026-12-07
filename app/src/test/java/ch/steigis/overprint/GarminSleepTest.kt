package ch.steigis.overprint

import ch.steigis.overprint.data.remote.garmin.mergeDailyHealth
import ch.steigis.overprint.data.remote.garmin.parseSleepStats
import ch.steigis.overprint.domain.model.DailyHealth
import ch.steigis.overprint.ui.health.formatClock
import ch.steigis.overprint.ui.health.formatSleepDuration
import ch.steigis.overprint.ui.health.sleepClockAxis
import ch.steigis.overprint.ui.health.sleepClockHours
import ch.steigis.overprint.ui.health.sleepQualityLabel
import ch.steigis.overprint.ui.health.sleepStageSeconds
import ch.steigis.overprint.ui.health.sleepWindowText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class GarminSleepTest {
    /** Garmin's local timestamps: the wall-clock time read as if it were UTC. */
    private fun local(text: String): Long =
        LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()

    // The shape `sleep-service/stats/sleep/daily` answers with (values made up).
    private val stats = """
        {"overallStats":{"averageSleepScore":74.0,"averageSleepSeconds":27694.0},
         "individualStats":[{"calendarDate":"2026-11-24","values":{
           "remTime":3060,"restingHeartRate":52,"totalSleepTimeInSeconds":19200,"respiration":10.96,
           "localSleepEndTimeInMillis":${local("2026-11-24T06:39:00")},"deepTime":5220,"awakeTime":3720,
           "sleepScoreQuality":"FAIR","spO2":93.86,
           "localSleepStartTimeInMillis":${local("2026-11-23T23:57:00")},"sleepNeed":null,
           "bodyBatteryChange":49,"hrvStatus":"UNBALANCED","skinTempC":null,"sleepScore":62,
           "lightTime":10920,"avgOvernightHrv":47.0}}]}
    """.trimIndent()

    @Test
    fun readsStagesTimesAndRatingFromTheNightlyStats() {
        val day = parseSleepStats(stats).single()

        assertEquals("2026-11-24", day.date)
        assertEquals(19200.0, day.sleepSeconds!!, 0.0)
        assertEquals(62.0, day.sleepScore!!, 0.0)
        assertEquals(listOf(5220.0, 10920.0, 3060.0, 3720.0), day.sleepStageSeconds())
        assertEquals(local("2026-11-23T23:57:00"), day.sleepStartLocal)
        assertEquals(local("2026-11-24T06:39:00"), day.sleepEndLocal)
        assertEquals("FAIR", day.sleepQuality)
        assertEquals(49.0, day.sleepBodyBatteryChange!!, 0.0)
    }

    @Test
    fun stillReadsThePerNightStageNames() {
        val body = """{"individualStats":[{"calendarDate":"2026-11-24","values":
            {"deepSleepSeconds":60,"lightSleepSeconds":120,"remSleepSeconds":180,"awakeSleepSeconds":240}}]}"""

        assertEquals(listOf(60.0, 120.0, 180.0, 240.0), parseSleepStats(body).single().sleepStageSeconds())
    }

    @Test
    fun backfillFillsTheNewFieldsWithoutTouchingStoredOnes() {
        val stored = DailyHealth(date = "2026-11-24", sleepSeconds = 19000.0, sleepScore = 61.0, steps = 8000.0)
        val incoming = parseSleepStats(stats).single()

        val merged = mergeDailyHealth(stored, incoming, overwrite = false)

        assertEquals(19000.0, merged.sleepSeconds!!, 0.0)
        assertEquals(61.0, merged.sleepScore!!, 0.0)
        assertEquals(8000.0, merged.steps!!, 0.0)
        assertEquals(5220.0, merged.sleepDeepSeconds!!, 0.0)
        assertEquals(incoming.sleepStartLocal, merged.sleepStartLocal)
        assertEquals("FAIR", merged.sleepQuality)
    }

    @Test
    fun clockHoursCountFromTheMidnightStartingTheDay() {
        assertEquals(-0.5, sleepClockHours(local("2026-11-23T23:30:00"), "2026-11-24")!!, 1e-9)
        assertEquals(7.25, sleepClockHours(local("2026-11-24T07:15:00"), "2026-11-24")!!, 1e-9)
        assertNull(sleepClockHours(null, "2026-11-24"))
        assertEquals("23:30", formatClock(-0.5))
        assertEquals("07:15", formatClock(7.25))
        assertEquals("00:00", formatClock(24.0))
    }

    @Test
    fun clockAxisSpansWholeHoursInStepsOfFour() {
        assertEquals(-2.0 to 10.0, sleepClockAxis(listOf(-1.6, 0.3, 8.8)))
        assertEquals(-1.0 to 7.0, sleepClockAxis(listOf(-0.5, 6.5)))
        assertEquals(6.0 to 10.0, sleepClockAxis(listOf(6.2, 6.4)))
    }

    @Test
    fun formatsTheNightForTheCards() {
        val day = parseSleepStats(stats).single()

        assertEquals("23:57 – 06:39", sleepWindowText(day))
        assertNull(sleepWindowText(day.copy(sleepEndLocal = null)))
        assertEquals("5h 20m", formatSleepDuration(19200.0))
        assertEquals("7h 02m", formatSleepDuration(25320.0))
        assertEquals("45m", formatSleepDuration(2700.0))
        assertEquals("Fair", sleepQualityLabel("FAIR"))
        assertNull(sleepQualityLabel(null))
        assertNull(DailyHealth(date = "2026-11-24", sleepSeconds = 100.0).sleepStageSeconds())
    }
}
