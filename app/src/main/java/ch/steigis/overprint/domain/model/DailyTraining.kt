package ch.steigis.overprint.domain.model

/**
 * One day's training metrics from Garmin: VO2 max, fitness age, training status and load, the
 * monthly load focus and race predictions. Any field may be missing — a watch measures only some
 * of them, and VO2 max and the load focus change only on some days.
 */
data class DailyTraining(
    val date: String,
    /** Running VO2 max (Garmin's precise value, ml/kg/min). */
    val vo2Max: Double? = null,
    val vo2MaxCycling: Double? = null,
    val fitnessAge: Double? = null,
    val chronologicalAge: Double? = null,
    val achievableFitnessAge: Double? = null,
    /** Garmin's training status phrase, e.g. PRODUCTIVE_1, STRAINED_3, MAINTAINING_2. */
    val trainingStatus: String? = null,
    /** First day of the current training status. */
    val trainingStatusSince: String? = null,
    /** 7-day (acute) and 28-day (chronic) training load, and the acute load's optimal range. */
    val acuteLoad: Double? = null,
    val chronicLoad: Double? = null,
    val optimalLoadMin: Double? = null,
    val optimalLoadMax: Double? = null,
    /** Acute:chronic workload ratio and Garmin's rating of it (LOW, OPTIMAL, HIGH, VERY_HIGH). */
    val loadRatio: Double? = null,
    val loadRatioStatus: String? = null,
    /** The last four weeks' load per focus, with Garmin's target range for each. */
    val loadAerobicLow: Double? = null,
    val loadAerobicHigh: Double? = null,
    val loadAnaerobic: Double? = null,
    val loadAerobicLowTargetMin: Double? = null,
    val loadAerobicLowTargetMax: Double? = null,
    val loadAerobicHighTargetMin: Double? = null,
    val loadAerobicHighTargetMax: Double? = null,
    val loadAnaerobicTargetMin: Double? = null,
    val loadAnaerobicTargetMax: Double? = null,
    /** e.g. BALANCED, AEROBIC_HIGH_SHORTAGE. */
    val loadFocusFeedback: String? = null,
    /** Predicted race times in seconds. */
    val race5k: Double? = null,
    val race10k: Double? = null,
    val raceHalf: Double? = null,
    val raceMarathon: Double? = null,
    /** Whether the per-day status and fitness-age requests have been made for this day. */
    val dayFetched: Boolean = false,
    val updatedAtMillis: Long = 0L,
)
