package ch.steigis.overprint

import ch.steigis.overprint.data.remote.garmin.healthSeriesToDownload
import ch.steigis.overprint.data.remote.garmin.mergeDailyHealth
import ch.steigis.overprint.data.remote.garmin.parseGmtMillis
import ch.steigis.overprint.data.remote.garmin.parseHrvSeries
import ch.steigis.overprint.data.remote.garmin.parseHrvSummaries
import ch.steigis.overprint.domain.model.DailyHealth
import ch.steigis.overprint.domain.model.HealthSeries
import ch.steigis.overprint.ui.health.formatHrv
import ch.steigis.overprint.ui.health.hrvBaselineText
import ch.steigis.overprint.ui.health.hrvStatusLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GarminHrvTest {
    private val summary = """
        {"calendarDate":"2026-11-30","weeklyAvg":43,"lastNightAvg":45,"lastNight5MinHigh":61,
         "baseline":{"lowUpper":36,"balancedLow":39,"balancedUpper":52,"markerValue":0.43},
         "status":"BALANCED","feedbackPhrase":"HRV_BALANCED_2"}
    """.trimIndent()

    @Test
    fun readsTheRangeOfNightlySummaries() {
        val body = """{"hrvSummaries":[$summary,{"calendarDate":"2026-12-01","weeklyAvg":44,"lastNightAvg":null,"status":"NONE"}],"userProfilePk":1}"""

        val days = parseHrvSummaries(body)

        assertEquals(listOf("2026-11-30", "2026-12-01"), days.map { it.date })
        val first = days.first()
        assertEquals(45.0, first.hrvLastNight!!, 0.0)
        assertEquals(61.0, first.hrvLastNightHigh!!, 0.0)
        assertEquals(43.0, first.hrvWeeklyAvg!!, 0.0)
        assertEquals(39.0, first.hrvBaselineLow!!, 0.0)
        assertEquals(52.0, first.hrvBaselineHigh!!, 0.0)
        assertEquals("BALANCED", first.hrvStatus)
        assertNull(days[1].hrvLastNight)
        assertEquals("NONE", days[1].hrvStatus)
    }

    @Test
    fun readsTheSingleDaySummaryToo() {
        val days = parseHrvSummaries("""{"userProfilePk":1,"hrvSummary":$summary,"hrvReadings":[]}""")
        assertEquals(listOf("2026-11-30"), days.map { it.date })
    }

    @Test
    fun readsTheOvernightReadings() {
        val body = """
            {"hrvSummary":$summary,
             "hrvReadings":[
               {"hrvValue":48,"readingTimeGMT":"2026-11-30T02:05:00.0","readingTimeLocal":"2026-11-30T03:05:00.0"},
               {"hrvValue":41,"readingTimeGMT":"2026-11-30T02:00:00.0","readingTimeLocal":"2026-11-30T03:00:00.0"},
               {"hrvValue":null,"readingTimeGMT":"2026-11-30T02:10:00.0"}
             ]}
        """.trimIndent()

        val samples = parseHrvSeries(body, "2026-11-30")

        assertEquals(listOf(41.0, 48.0), samples.map { it.value })
        assertTrue(samples.all { it.metric == HealthSeries.HRV && it.date == "2026-11-30" })
        assertEquals(parseGmtMillis("2026-11-30T02:00:00.0"), samples.first().timestampMillis)
    }

    @Test
    fun theReadingsAreFiledUnderTheRequestedDay() {
        val body = """{"hrvSummary":{"calendarDate":"2026-11-29"},"hrvReadings":[{"hrvValue":48,"readingTimeGMT":"2026-11-30T02:05:00.0"}]}"""
        assertEquals(listOf("2026-11-30"), parseHrvSeries(body, "2026-11-30").map { it.date })
    }

    @Test
    fun hrvReadingsAreOnlyAskedForWhenTheDayHasAnHrvSummary() {
        assertTrue(HealthSeries.HRV in healthSeriesToDownload(emptySet(), refreshAll = false, hasHrvSummary = true))
        assertFalse(HealthSeries.HRV in healthSeriesToDownload(emptySet(), refreshAll = false, hasHrvSummary = false))
        assertFalse(HealthSeries.HRV in healthSeriesToDownload(emptySet(), refreshAll = true, hasHrvSummary = false))
        assertTrue(HealthSeries.HEART_RATE in healthSeriesToDownload(emptySet(), refreshAll = false, hasHrvSummary = false))
    }

    @Test
    fun theHrvTextsReadAsGarminShowsThem() {
        assertEquals("45 ms", formatHrv(45.4))
        assertEquals("Balanced", hrvStatusLabel("BALANCED"))
        assertEquals("No baseline yet", hrvStatusLabel("NONE"))
        assertEquals("Some new state", hrvStatusLabel("SOME_NEW_STATE"))
        assertNull(hrvStatusLabel(null))
        assertEquals("39–52 ms", hrvBaselineText(DailyHealth("2026-11-30", hrvBaselineLow = 39.0, hrvBaselineHigh = 52.0)))
        assertNull(hrvBaselineText(DailyHealth("2026-11-30", hrvBaselineLow = 39.0)))
    }

    @Test
    fun anAccountWithoutHrvGivesNothing() {
        assertTrue(parseHrvSummaries("").isEmpty())
        assertTrue(parseHrvSummaries("""{"hrvSummaries":[]}""").isEmpty())
        assertTrue(parseHrvSeries("{}", "2026-11-30").isEmpty())
    }

    @Test
    fun mergingKeepsHrvAndLetsAFreshStatusWin() {
        val stored = DailyHealth("2026-11-30", steps = 9000.0, hrvLastNight = 40.0, hrvStatus = "LOW")
        val incoming = DailyHealth("2026-11-30", hrvLastNight = 45.0, hrvStatus = "BALANCED")

        val kept = mergeDailyHealth(stored, incoming, overwrite = false)
        assertEquals(40.0, kept.hrvLastNight!!, 0.0)
        assertEquals("LOW", kept.hrvStatus)
        assertEquals(9000.0, kept.steps!!, 0.0)

        val refreshed = mergeDailyHealth(stored, incoming, overwrite = true)
        assertEquals(45.0, refreshed.hrvLastNight!!, 0.0)
        assertEquals("BALANCED", refreshed.hrvStatus)

        val filled = mergeDailyHealth(DailyHealth("2026-11-30", steps = 9000.0), incoming, overwrite = false)
        assertEquals(45.0, filled.hrvLastNight!!, 0.0)
        assertEquals("BALANCED", filled.hrvStatus)
    }
}
