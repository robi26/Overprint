package ch.steigis.overprint.domain.model

/** One calendar day's wellness totals. All-day curves live in health_samples. */
data class DailyHealth(
    val date: String,
    val steps: Double? = null,
    val stepGoal: Double? = null,
    val distanceMeters: Double? = null,
    val caloriesTotal: Double? = null,
    val caloriesActive: Double? = null,
    val caloriesBmr: Double? = null,
    val restingHr: Double? = null,
    val minHr: Double? = null,
    val maxHr: Double? = null,
    val sleepSeconds: Double? = null,
    val sleepScore: Double? = null,
    val sleepDeepSeconds: Double? = null,
    val sleepLightSeconds: Double? = null,
    val sleepRemSeconds: Double? = null,
    val sleepAwakeSeconds: Double? = null,
    val intensityModerate: Double? = null,
    val intensityVigorous: Double? = null,
    val stressAvg: Double? = null,
    val stressMax: Double? = null,
    val bodyBatteryCharged: Double? = null,
    val bodyBatteryDrained: Double? = null,
    val bodyBatteryHigh: Double? = null,
    val bodyBatteryLow: Double? = null,
    val bodyBatteryLatest: Double? = null,
    val floorsUp: Double? = null,
    val floorsDown: Double? = null,
    val floorsGoal: Double? = null,
    val spo2Avg: Double? = null,
    val spo2Min: Double? = null,
    val respirationAvg: Double? = null,
    val respirationMin: Double? = null,
    val respirationMax: Double? = null,
    /** Overnight HRV average (ms) from Garmin's HRV status. */
    val hrvLastNight: Double? = null,
    /** Highest 5-minute HRV reading of the night (ms). */
    val hrvLastNightHigh: Double? = null,
    /** Garmin's rolling 7-day HRV average (ms). */
    val hrvWeeklyAvg: Double? = null,
    /** Lower and upper edge of the personal "balanced" HRV baseline range (ms). */
    val hrvBaselineLow: Double? = null,
    val hrvBaselineHigh: Double? = null,
    /** Garmin's HRV status: BALANCED, UNBALANCED, LOW, POOR or NONE (no baseline yet). */
    val hrvStatus: String? = null,
    /**
     * Bedtime and wake time of the night ending on [date], as local wall-clock time in epoch
     * millis read as if UTC (Garmin's "local" timestamps), so the clock time needs no zone.
     */
    val sleepStartLocal: Long? = null,
    val sleepEndLocal: Long? = null,
    /** Garmin's sleep score rating: EXCELLENT, GOOD, FAIR or POOR. */
    val sleepQuality: String? = null,
    /** Body battery gained (or lost) over the night. */
    val sleepBodyBatteryChange: Double? = null,
    /** Garmin's weekly intensity-minutes goal as of this day. */
    val intensityMinutesGoal: Double? = null,
    val updatedAtMillis: Long = 0L,
)
