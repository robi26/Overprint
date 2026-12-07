package ch.steigis.overprint.data.remote.garmin

import ch.steigis.overprint.domain.model.DailyTraining
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * VO2 max over a range (`metrics-service/metrics/maxmet/daily/{start}/{end}`): one entry per day
 * Garmin updated it, with the running value under `generic` and the cycling one under `cycling`,
 * each carrying its own date.
 */
internal fun parseVo2MaxDaily(body: String): List<DailyTraining> {
    val byDate = linkedMapOf<String, DailyTraining>()
    fun add(day: DailyTraining) {
        val current = byDate[day.date]
        byDate[day.date] = if (current == null) day else mergeDailyTraining(current, day, overwrite = false)
    }
    body.jsonElements().forEach { el ->
        val o = el as? JsonObject ?: return@forEach
        o.obj("generic")?.let { generic ->
            val date = generic.date() ?: return@let
            generic.num("vo2MaxPreciseValue", "vo2MaxValue")?.let { add(DailyTraining(date, vo2Max = it)) }
        }
        o.obj("cycling")?.let { cycling ->
            val date = cycling.date() ?: return@let
            cycling.num("vo2MaxPreciseValue", "vo2MaxValue")?.let { add(DailyTraining(date, vo2MaxCycling = it)) }
        }
    }
    return byDate.values.toList()
}

/** Race predictions, one entry per day (`racepredictions/daily/...`) or the latest one alone. */
internal fun parseRacePredictions(body: String): List<DailyTraining> =
    body.jsonElements().ifEmpty { listOfNotNull(body.jsonObjectOrNull()) }.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val date = o.date() ?: return@mapNotNull null
        DailyTraining(
            date = date,
            race5k = o.num("time5K"),
            race10k = o.num("time10K"),
            raceHalf = o.num("timeHalfMarathon"),
            raceMarathon = o.num("timeMarathon"),
        ).takeUnless { it.isEmpty() }
    }

/**
 * Training status and load of one day, from `trainingstatus/daily/{date}` or, for today, the
 * `trainingstatus/aggregated/{date}` answer that also carries the load focus. Garmin keys both by
 * device; the primary training device wins. Filed under [date], the day that was asked for.
 */
internal fun parseTrainingStatus(body: String, date: String): DailyTraining? {
    val root = body.jsonObjectOrNull() ?: return null
    val statusRoot = root.obj("mostRecentTrainingStatus") ?: root
    val status = statusRoot.obj("latestTrainingStatusData")?.primaryDevice()
    val balanceRoot = root.obj("mostRecentTrainingLoadBalance") ?: root
    val balance = balanceRoot.obj("metricsTrainingLoadBalanceDTOMap")?.primaryDevice()
    val load = status?.obj("acuteTrainingLoadDTO")
    return DailyTraining(
        date = date,
        trainingStatus = status?.str("trainingStatusFeedbackPhrase")?.uppercase(),
        trainingStatusSince = status?.str("sinceDate"),
        acuteLoad = load?.num("dailyTrainingLoadAcute"),
        chronicLoad = load?.num("dailyTrainingLoadChronic"),
        optimalLoadMin = load?.num("minTrainingLoadChronic"),
        optimalLoadMax = load?.num("maxTrainingLoadChronic"),
        loadRatio = load?.num("dailyAcuteChronicWorkloadRatio"),
        loadRatioStatus = load?.str("acwrStatus")?.uppercase(),
        loadAerobicLow = balance?.num("monthlyLoadAerobicLow"),
        loadAerobicHigh = balance?.num("monthlyLoadAerobicHigh"),
        loadAnaerobic = balance?.num("monthlyLoadAnaerobic"),
        loadAerobicLowTargetMin = balance?.num("monthlyLoadAerobicLowTargetMin"),
        loadAerobicLowTargetMax = balance?.num("monthlyLoadAerobicLowTargetMax"),
        loadAerobicHighTargetMin = balance?.num("monthlyLoadAerobicHighTargetMin"),
        loadAerobicHighTargetMax = balance?.num("monthlyLoadAerobicHighTargetMax"),
        loadAnaerobicTargetMin = balance?.num("monthlyLoadAnaerobicTargetMin"),
        loadAnaerobicTargetMax = balance?.num("monthlyLoadAnaerobicTargetMax"),
        loadFocusFeedback = balance?.str("trainingBalanceFeedbackPhrase")?.uppercase(),
    ).takeUnless { it.isEmpty() }
}

/** Fitness age of one day (`fitnessage-service/fitnessage/{date}`), filed under [date]. */
internal fun parseFitnessAge(body: String, date: String): DailyTraining? {
    val o = body.jsonObjectOrNull() ?: return null
    return DailyTraining(
        date = date,
        fitnessAge = o.num("fitnessAge"),
        chronologicalAge = o.num("chronologicalAge"),
        achievableFitnessAge = o.num("achievableFitnessAge"),
    ).takeUnless { it.isEmpty() }
}

/** Fills [base]'s missing fields from [extra]; with [overwrite], [extra]'s values win. */
internal fun mergeDailyTraining(base: DailyTraining, extra: DailyTraining, overwrite: Boolean): DailyTraining {
    require(base.date == extra.date) { "Cannot merge ${base.date} with ${extra.date}" }
    fun <T> T?.pick(incoming: T?): T? = when {
        overwrite && incoming != null -> incoming
        this != null -> this
        else -> incoming
    }
    return DailyTraining(
        date = base.date,
        vo2Max = base.vo2Max.pick(extra.vo2Max),
        vo2MaxCycling = base.vo2MaxCycling.pick(extra.vo2MaxCycling),
        fitnessAge = base.fitnessAge.pick(extra.fitnessAge),
        chronologicalAge = base.chronologicalAge.pick(extra.chronologicalAge),
        achievableFitnessAge = base.achievableFitnessAge.pick(extra.achievableFitnessAge),
        trainingStatus = base.trainingStatus.pick(extra.trainingStatus),
        trainingStatusSince = base.trainingStatusSince.pick(extra.trainingStatusSince),
        acuteLoad = base.acuteLoad.pick(extra.acuteLoad),
        chronicLoad = base.chronicLoad.pick(extra.chronicLoad),
        optimalLoadMin = base.optimalLoadMin.pick(extra.optimalLoadMin),
        optimalLoadMax = base.optimalLoadMax.pick(extra.optimalLoadMax),
        loadRatio = base.loadRatio.pick(extra.loadRatio),
        loadRatioStatus = base.loadRatioStatus.pick(extra.loadRatioStatus),
        loadAerobicLow = base.loadAerobicLow.pick(extra.loadAerobicLow),
        loadAerobicHigh = base.loadAerobicHigh.pick(extra.loadAerobicHigh),
        loadAnaerobic = base.loadAnaerobic.pick(extra.loadAnaerobic),
        loadAerobicLowTargetMin = base.loadAerobicLowTargetMin.pick(extra.loadAerobicLowTargetMin),
        loadAerobicLowTargetMax = base.loadAerobicLowTargetMax.pick(extra.loadAerobicLowTargetMax),
        loadAerobicHighTargetMin = base.loadAerobicHighTargetMin.pick(extra.loadAerobicHighTargetMin),
        loadAerobicHighTargetMax = base.loadAerobicHighTargetMax.pick(extra.loadAerobicHighTargetMax),
        loadAnaerobicTargetMin = base.loadAnaerobicTargetMin.pick(extra.loadAnaerobicTargetMin),
        loadAnaerobicTargetMax = base.loadAnaerobicTargetMax.pick(extra.loadAnaerobicTargetMax),
        loadFocusFeedback = base.loadFocusFeedback.pick(extra.loadFocusFeedback),
        race5k = base.race5k.pick(extra.race5k),
        race10k = base.race10k.pick(extra.race10k),
        raceHalf = base.raceHalf.pick(extra.raceHalf),
        raceMarathon = base.raceMarathon.pick(extra.raceMarathon),
        dayFetched = base.dayFetched || extra.dayFetched,
        updatedAtMillis = maxOf(base.updatedAtMillis, extra.updatedAtMillis),
    )
}

/** The entry of a by-device map that Garmin marks as the primary training device, else the first. */
private fun JsonObject.primaryDevice(): JsonObject? {
    val devices = values.mapNotNull { it as? JsonObject }
    return devices.firstOrNull { device ->
        runCatching { device["primaryTrainingDevice"]?.jsonPrimitive?.booleanOrNull }.getOrNull() == true
    } ?: devices.firstOrNull()
}

private fun DailyTraining.isEmpty(): Boolean = listOf(
    vo2Max, vo2MaxCycling, fitnessAge, chronologicalAge, achievableFitnessAge, trainingStatus,
    trainingStatusSince, acuteLoad, chronicLoad, optimalLoadMin, optimalLoadMax, loadRatio,
    loadRatioStatus, loadAerobicLow, loadAerobicHigh, loadAnaerobic, loadAerobicLowTargetMin,
    loadAerobicLowTargetMax, loadAerobicHighTargetMin, loadAerobicHighTargetMax,
    loadAnaerobicTargetMin, loadAnaerobicTargetMax, loadFocusFeedback,
    race5k, race10k, raceHalf, raceMarathon,
).all { it == null }

/** Which per-day training requests a sync makes for one day. */
internal data class TrainingRequests(val status: Boolean, val fitnessAge: Boolean)

/**
 * Training status and load are asked for once per day ([fetched] holds the days already asked),
 * and for [today] on every sync, since it changes during the day. Fitness age moves slowly, so of
 * those days only Sundays and today: one value a week for the trend.
 */
internal fun trainingRequestsFor(date: String, today: String, fetched: Set<String>): TrainingRequests {
    val pending = date == today || date !in fetched
    val sunday = runCatching { LocalDate.parse(date).dayOfWeek == DayOfWeek.SUNDAY }.getOrDefault(false)
    return TrainingRequests(status = pending, fitnessAge = pending && (date == today || sunday))
}
