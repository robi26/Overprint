package ch.steigis.overprint

import ch.steigis.overprint.data.remote.garmin.mergeDailyTraining
import ch.steigis.overprint.data.remote.garmin.parseFitnessAge
import ch.steigis.overprint.data.remote.garmin.parseRacePredictions
import ch.steigis.overprint.data.remote.garmin.parseTrainingStatus
import ch.steigis.overprint.data.remote.garmin.parseVo2MaxDaily
import ch.steigis.overprint.data.remote.garmin.trainingRequestsFor
import ch.steigis.overprint.domain.model.DailyHealth
import ch.steigis.overprint.domain.model.DailyTraining
import ch.steigis.overprint.ui.health.intensityGoal
import ch.steigis.overprint.ui.health.intensityScore
import ch.steigis.overprint.ui.health.loadFocusLabel
import ch.steigis.overprint.ui.health.raceTimeDelta
import ch.steigis.overprint.ui.health.restingHrWeekAverage
import ch.steigis.overprint.ui.health.rollingMin
import ch.steigis.overprint.ui.components.xLabelIndices
import ch.steigis.overprint.ui.health.trainingStatusLabel
import ch.steigis.overprint.ui.health.weeklyIntensity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Response shapes as Garmin Connect sends them (values made up). */
class GarminTrainingTest {
    private val status = """
        {"calendarDate":"2026-12-07","sinceDate":"2026-11-26","trainingStatus":8,"deviceId":11,
         "trainingStatusFeedbackPhrase":"STRAINED_1","primaryTrainingDevice":true,
         "acuteTrainingLoadDTO":{"acwrPercent":61,"acwrStatus":"OPTIMAL","dailyTrainingLoadAcute":326,
           "maxTrainingLoadChronic":328.5,"minTrainingLoadChronic":175.2,"dailyTrainingLoadChronic":219,
           "dailyAcuteChronicWorkloadRatio":1.4}}
    """.trimIndent()
    private val balance = """
        {"calendarDate":"2026-12-07","deviceId":11,"monthlyLoadAerobicLow":483.6,"monthlyLoadAerobicHigh":105.4,
         "monthlyLoadAnaerobic":13.4,"monthlyLoadAerobicLowTargetMin":206,"monthlyLoadAerobicLowTargetMax":469,
         "monthlyLoadAerobicHighTargetMin":275,"monthlyLoadAerobicHighTargetMax":537,
         "monthlyLoadAnaerobicTargetMin":0,"monthlyLoadAnaerobicTargetMax":262,
         "trainingBalanceFeedbackPhrase":"AEROBIC_HIGH_SHORTAGE","primaryTrainingDevice":true}
    """.trimIndent()

    @Test
    fun readsTheDailyTrainingStatus() {
        val other = """{"calendarDate":"2026-11-20","trainingStatusFeedbackPhrase":"PRODUCTIVE_2","primaryTrainingDevice":false}"""
        val body = """{"userId":1,"latestTrainingStatusData":{"22":$other,"11":$status},"showSelector":false}"""

        val day = parseTrainingStatus(body, "2026-12-07")!!

        assertEquals("2026-12-07", day.date)
        assertEquals("STRAINED_1", day.trainingStatus)
        assertEquals("2026-11-26", day.trainingStatusSince)
        assertEquals(326.0, day.acuteLoad!!, 0.0)
        assertEquals(219.0, day.chronicLoad!!, 0.0)
        assertEquals(175.2, day.optimalLoadMin!!, 1e-9)
        assertEquals(328.5, day.optimalLoadMax!!, 1e-9)
        assertEquals(1.4, day.loadRatio!!, 1e-9)
        assertEquals("OPTIMAL", day.loadRatioStatus)
        assertNull(day.loadAerobicLow)
    }

    @Test
    fun readsStatusAndLoadFocusFromTheAggregatedAnswer() {
        val body = """{"mostRecentVO2Max":{"generic":{"calendarDate":"2026-12-07","vo2MaxPreciseValue":52.4}},
            "mostRecentTrainingLoadBalance":{"metricsTrainingLoadBalanceDTOMap":{"11":$balance}},
            "mostRecentTrainingStatus":{"latestTrainingStatusData":{"11":$status}}}"""

        val day = parseTrainingStatus(body, "2026-12-07")!!

        assertEquals("STRAINED_1", day.trainingStatus)
        assertEquals(483.6, day.loadAerobicLow!!, 1e-9)
        assertEquals(105.4, day.loadAerobicHigh!!, 1e-9)
        assertEquals(13.4, day.loadAnaerobic!!, 1e-9)
        assertEquals(275.0, day.loadAerobicHighTargetMin!!, 0.0)
        assertEquals(262.0, day.loadAnaerobicTargetMax!!, 0.0)
        assertEquals("AEROBIC_HIGH_SHORTAGE", day.loadFocusFeedback)
        assertNull(parseTrainingStatus("""{"latestTrainingStatusData":{}}""", "2026-12-07"))
    }

    @Test
    fun readsVo2MaxForRunningAndCyclingOnTheirOwnDates() {
        val body = """[
            {"generic":{"calendarDate":"2026-11-17","vo2MaxPreciseValue":53.0,"vo2MaxValue":53.0},"cycling":null},
            {"generic":null,"cycling":{"calendarDate":"2026-12-03","vo2MaxPreciseValue":53.1,"vo2MaxValue":53.0}},
            {"generic":{"calendarDate":"2026-12-03","vo2MaxPreciseValue":52.6,"vo2MaxValue":53.0},"cycling":null}]"""

        val days = parseVo2MaxDaily(body).associateBy { it.date }

        assertEquals(53.0, days.getValue("2026-11-17").vo2Max!!, 0.0)
        assertEquals(53.1, days.getValue("2026-12-03").vo2MaxCycling!!, 0.0)
        assertEquals(52.6, days.getValue("2026-12-03").vo2Max!!, 0.0)
    }

    @Test
    fun readsRacePredictionsAsRangeAndAsLatest() {
        val one = """{"userId":1,"calendarDate":"2026-12-07","time5K":1177,"time10K":2597,"timeHalfMarathon":5945,"timeMarathon":13244}"""

        val range = parseRacePredictions("[$one]")
        val latest = parseRacePredictions(one)

        assertEquals(listOf("2026-12-07"), range.map { it.date })
        assertEquals(1177.0, latest.single().race5k!!, 0.0)
        assertEquals(13244.0, latest.single().raceMarathon!!, 0.0)
    }

    @Test
    fun readsFitnessAge() {
        val body = """{"chronologicalAge":43,"fitnessAge":37.26,"achievableFitnessAge":37.15,"previousFitnessAge":37.14,
            "components":{"rhr":{"value":55}},"lastUpdated":"2026-12-07T00:00:00.0"}"""

        val day = parseFitnessAge(body, "2026-12-07")!!

        assertEquals(37.26, day.fitnessAge!!, 1e-9)
        assertEquals(43.0, day.chronologicalAge!!, 0.0)
        assertEquals(37.15, day.achievableFitnessAge!!, 1e-9)
    }

    @Test
    fun mergeKeepsStoredValuesAndRemembersTheDayWasFetched() {
        val stored = DailyTraining("2026-12-01", vo2Max = 52.8, race5k = 1200.0)
        val incoming = DailyTraining("2026-12-01", vo2Max = 53.0, trainingStatus = "PRODUCTIVE_1", dayFetched = true)

        val kept = mergeDailyTraining(stored, incoming, overwrite = false)
        val replaced = mergeDailyTraining(stored, incoming, overwrite = true)

        assertEquals(52.8, kept.vo2Max!!, 0.0)
        assertEquals(53.0, replaced.vo2Max!!, 0.0)
        assertEquals("PRODUCTIVE_1", kept.trainingStatus)
        assertEquals(1200.0, kept.race5k!!, 0.0)
        assertTrue(kept.dayFetched)
    }

    @Test
    fun weeklyIntensityCountsVigorousMinutesDouble() {
        // Garmin's week of 23 Nov 2026: 125 moderate and 114 vigorous minutes, 353 in all.
        val days = (0 until 7).map { i ->
            DailyHealth(
                date = LocalDate.of(2026, 11, 23).plusDays(i.toLong()).toString(),
                intensityModerate = if (i == 0) 125.0 else 0.0,
                intensityVigorous = if (i == 6) 114.0 else 0.0,
            )
        } + DailyHealth(date = "2026-11-30", intensityModerate = 10.0, intensityMinutesGoal = 180.0)

        val weeks = weeklyIntensity(days)

        assertEquals(LocalDate.of(2026, 11, 23) to 353.0, weeks[0])
        assertEquals(LocalDate.of(2026, 11, 30) to 10.0, weeks[1])
        assertEquals(180.0, intensityGoal(days), 0.0)
        assertEquals(150.0, intensityGoal(listOf(DailyHealth(date = "2026-11-30"))), 0.0)
        assertNull(DailyHealth(date = "2026-11-30").intensityScore())
    }

    @Test
    fun restingHrAveragesTheSevenDaysEndingOnTheDay() {
        val days = listOf(
            DailyHealth("2026-12-07", restingHr = 56.0),
            DailyHealth("2026-12-04", restingHr = 54.0),
            DailyHealth("2026-12-01", restingHr = 52.0),
            DailyHealth("2026-11-30", restingHr = 40.0), // eight days back: left out
        )

        assertEquals(54.0, restingHrWeekAverage(days, "2026-12-07")!!, 1e-9)
        assertNull(restingHrWeekAverage(days, "2026-11-20"))
    }

    @Test
    fun labelsGarminPhrasesAndTimeChanges() {
        assertEquals("Strained", trainingStatusLabel("STRAINED_1"))
        assertEquals("No status", trainingStatusLabel("NO_STATUS"))
        assertNull(trainingStatusLabel(null))
        assertEquals("High aerobic shortage", loadFocusLabel("AEROBIC_HIGH_SHORTAGE"))
        assertEquals("Balanced", loadFocusLabel("BALANCED"))
        assertEquals("−0:42", raceTimeDelta(-42.0))
        assertEquals("+1:02:05", raceTimeDelta(3725.0))
        assertNull(raceTimeDelta(0.3))
    }

    @Test
    fun rollingMinFollowsTheLowerOfAlternatingPredictions() {
        val d = LocalDate.of(2026, 11, 10)
        val zigzag = listOf(1199.0, 1419.0, 1427.0, 1219.0, 1430.0, 1162.0, 1164.0, 1360.0, 1360.0, 1360.0)
            .mapIndexed { i, v -> d.plusDays(i.toLong()) to v }

        val best = rollingMin(zigzag, days = 7).map { it.second }

        assertEquals(listOf(1199.0, 1199.0, 1199.0, 1199.0, 1199.0, 1162.0, 1162.0, 1162.0, 1162.0, 1162.0), best)
    }

    @Test
    fun axisLabelsNeverLandOnNeighbouringPoints() {
        assertEquals(listOf(0, 2, 4, 7), xLabelIndices(8))
        assertEquals(listOf(0, 7, 15, 22, 29), xLabelIndices(30))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), xLabelIndices(7))
        (8..120).forEach { n ->
            val labels = xLabelIndices(n)
            assertEquals(0, labels.first())
            assertEquals(n - 1, labels.last())
            assertTrue(labels.zipWithNext().all { (a, b) -> b - a >= 2 })
        }
    }

    @Test
    fun rollingMinMatchesTheWindowMinimumAcrossGaps() {
        val d = LocalDate.of(2026, 1, 1)
        val random = java.util.Random(7)
        // Days with gaps between them, so the window holds a varying number of values.
        var date = d
        val values = List(400) {
            date = date.plusDays(1L + random.nextInt(4))
            date to (1000 + random.nextInt(500)).toDouble()
        }

        val fast = rollingMin(values, days = 7)

        values.forEachIndexed { i, (day, _) ->
            val from = day.minusDays(6)
            val expected = values.filter { !it.first.isBefore(from) && !it.first.isAfter(day) }.minOf { it.second }
            assertEquals(day to expected, fast[i])
        }
    }

    @Test
    fun statusIsAskedOncePerDayAndFitnessAgeOnSundaysAndToday() {
        val today = "2026-12-07" // a Monday
        val fetched = setOf("2026-12-05", "2026-12-06", today)

        // Already asked: only today is asked again.
        assertFalse(trainingRequestsFor("2026-12-05", today, fetched).status)
        assertFalse(trainingRequestsFor("2026-12-06", today, fetched).fitnessAge)
        assertTrue(trainingRequestsFor(today, today, fetched).status)
        assertTrue(trainingRequestsFor(today, today, fetched).fitnessAge)
        // Not asked yet: status every day, fitness age only on a Sunday.
        assertTrue(trainingRequestsFor("2026-12-04", today, fetched).status)
        assertFalse(trainingRequestsFor("2026-12-04", today, fetched).fitnessAge)
        assertTrue(trainingRequestsFor("2026-11-29", today, fetched).fitnessAge)
    }
}
