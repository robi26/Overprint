package ch.steigis.overprint.domain.model

/** The value a track point carries for [metric], or null when the record does not have it. */
fun TrackPoint.mapValue(metric: MapMetric): Double? = when (metric) {
    MapMetric.HEART_RATE -> heartRate
    MapMetric.SPEED -> speedMps
    MapMetric.POWER -> power
    MapMetric.CADENCE -> cadence
    MapMetric.ELEVATION -> altitudeMeters
    MapMetric.GRADE -> gradePercent
    MapMetric.TEMPERATURE -> temperatureC
    MapMetric.RESPIRATION -> respirationRate
    MapMetric.STEP_LENGTH -> stepLengthMm
    MapMetric.VERTICAL_OSC -> verticalOscillationMm
    MapMetric.GROUND_CONTACT -> stanceTimeMs
    MapMetric.VERTICAL_RATIO -> verticalRatio
    MapMetric.BALANCE -> leftRightBalancePercent
}

/** The metrics this track can colour a map by: those it has values for at a GPS point. */
fun List<TrackPoint>.availableMapMetrics(): List<MapMetric> =
    MapMetric.entries.filter { metric -> any { it.latitude != null && it.mapValue(metric) != null } }

/** What a map of this track opens with: its first available metric, heart rate when it has none. */
fun List<TrackPoint>.defaultMapMetric(): MapMetric =
    availableMapMetrics().firstOrNull() ?: MapMetric.HEART_RATE
