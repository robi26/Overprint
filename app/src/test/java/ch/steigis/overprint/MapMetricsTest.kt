package ch.steigis.overprint

import ch.steigis.overprint.domain.model.MapMetric
import ch.steigis.overprint.domain.model.TrackPoint
import ch.steigis.overprint.domain.model.availableMapMetrics
import ch.steigis.overprint.domain.model.defaultMapMetric
import ch.steigis.overprint.domain.model.mapValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapMetricsTest {
    private fun point(
        lat: Double? = 47.0,
        lon: Double? = 8.0,
        heartRate: Double? = null,
        speed: Double? = null,
        power: Double? = null,
        elevation: Double? = null,
        balance: Double? = null,
    ) = TrackPoint(
        activityId = "t",
        timestampMillis = 0L,
        elapsedSeconds = 0.0,
        latitude = lat,
        longitude = lon,
        altitudeMeters = elevation,
        distanceMeters = 0.0,
        speedMps = speed,
        heartRate = heartRate,
        cadence = null,
        power = power,
        gradePercent = null,
        temperatureC = null,
        leftRightBalancePercent = balance,
    )

    @Test
    fun mapValueReadsTheMetricThePointCarries() {
        val p = point(heartRate = 142.0, power = 210.0)

        assertEquals(142.0, p.mapValue(MapMetric.HEART_RATE)!!, 1e-9)
        assertEquals(210.0, p.mapValue(MapMetric.POWER)!!, 1e-9)
        assertNull(p.mapValue(MapMetric.SPEED))
        assertNull(p.mapValue(MapMetric.RESPIRATION))
    }

    @Test
    fun availableMapMetricsListsOnlyMetricsTheTrackHas() {
        val track = listOf(point(heartRate = 140.0), point(heartRate = 141.0, speed = 3.0))

        assertEquals(listOf(MapMetric.HEART_RATE, MapMetric.SPEED), track.availableMapMetrics())
    }

    @Test
    fun theMapStartsAtTheFirstMetricTheTrackHas() {
        assertEquals(MapMetric.HEART_RATE, listOf(point(heartRate = 140.0), point(power = 200.0)).defaultMapMetric())
        assertEquals(MapMetric.POWER, listOf(point(power = 200.0)).defaultMapMetric())
        assertEquals(MapMetric.BALANCE, listOf(point(balance = 50.0)).defaultMapMetric())
    }

    @Test
    fun metricsAtPointsWithoutGpsDoNotCount() {
        val offTrack = listOf(point(lat = null, lon = null, power = 200.0))

        assertEquals(emptyList<MapMetric>(), offTrack.availableMapMetrics())
        assertEquals(MapMetric.HEART_RATE, offTrack.defaultMapMetric())
    }

    @Test
    fun anEmptyTrackFallsBackToHeartRate() {
        assertEquals(emptyList<MapMetric>(), emptyList<TrackPoint>().availableMapMetrics())
        assertEquals(MapMetric.HEART_RATE, emptyList<TrackPoint>().defaultMapMetric())
    }
}
