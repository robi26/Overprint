package ch.steigis.overprint.data.repo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import ch.steigis.overprint.data.local.ActivityDeviceEntity
import ch.steigis.overprint.data.local.ActivityEntity
import ch.steigis.overprint.data.local.AppDatabase
import ch.steigis.overprint.data.local.LapEntity
import ch.steigis.overprint.data.local.SplitEntity
import ch.steigis.overprint.data.local.TrackPointEntity
import ch.steigis.overprint.data.local.toEntity
import ch.steigis.overprint.data.local.toModel
import ch.steigis.overprint.data.parse.ActivityFileParser
import ch.steigis.overprint.data.prefs.AppSettings
import ch.steigis.overprint.data.prefs.SettingsStore
import ch.steigis.overprint.data.raw.FolderFile
import ch.steigis.overprint.data.raw.PARTIAL_SUFFIX
import ch.steigis.overprint.data.raw.RawFile
import ch.steigis.overprint.data.raw.RawFileStore
import ch.steigis.overprint.data.raw.RawFolder
import ch.steigis.overprint.data.raw.RawFormat
import ch.steigis.overprint.data.raw.activityIdFromMirrorName
import ch.steigis.overprint.data.raw.garminExternalId
import ch.steigis.overprint.data.raw.mirrorFileName
import ch.steigis.overprint.data.raw.rawFormatOf
import ch.steigis.overprint.data.raw.sha256Hex
import ch.steigis.overprint.data.remote.garmin.GarminApiException
import ch.steigis.overprint.data.remote.garmin.GarminClient
import ch.steigis.overprint.data.remote.garmin.GarminSyncProgress
import ch.steigis.overprint.data.remote.garmin.garminReachedKnownHistory
import ch.steigis.overprint.data.remote.garmin.HEALTH_RELOAD_LIMIT_HOURS
import ch.steigis.overprint.data.remote.garmin.HEALTH_RELOAD_READY_MINUTES
import ch.steigis.overprint.data.remote.garmin.HEALTH_DAY_PAUSE_MILLIS
import ch.steigis.overprint.data.remote.garmin.HEALTH_REFRESH_RUN_DAYS
import ch.steigis.overprint.data.remote.garmin.RateLimitBackoff
import ch.steigis.overprint.data.remote.garmin.SummaryTimes
import ch.steigis.overprint.data.remote.garmin.garminDetailFromFit
import ch.steigis.overprint.data.remote.garmin.garminPlaceholderName
import ch.steigis.overprint.data.remote.garmin.consecutiveRuns
import ch.steigis.overprint.data.remote.garmin.garminDataFinal
import ch.steigis.overprint.data.remote.garmin.healthChartsPresent
import ch.steigis.overprint.data.remote.garmin.healthDaysGarminCutShort
import ch.steigis.overprint.data.remote.garmin.healthDaysToRefresh
import ch.steigis.overprint.data.remote.garmin.incompleteHealthDays
import ch.steigis.overprint.data.remote.garmin.legacyHealthDayStatus
import ch.steigis.overprint.data.remote.garmin.healthDateChunks
import ch.steigis.overprint.data.remote.garmin.healthHistoryRange
import ch.steigis.overprint.data.remote.garmin.healthRecentRange
import ch.steigis.overprint.data.remote.garmin.healthReloadEligible
import ch.steigis.overprint.data.remote.garmin.healthReloadMessage
import ch.steigis.overprint.data.remote.garmin.healthSeriesToDownload
import ch.steigis.overprint.data.remote.garmin.mergeDailyHealth
import ch.steigis.overprint.data.remote.garmin.mergeDailyTraining
import ch.steigis.overprint.data.remote.garmin.refreshOutcomeMessage
import ch.steigis.overprint.data.remote.garmin.trainingRequestsFor
import ch.steigis.overprint.domain.model.Activity
import ch.steigis.overprint.domain.model.ActivityDetail
import ch.steigis.overprint.domain.model.ActivityDevice
import ch.steigis.overprint.domain.model.ActivityType
import ch.steigis.overprint.domain.model.DailyHealth
import ch.steigis.overprint.domain.model.DailyTraining
import ch.steigis.overprint.domain.model.HealthChartReload
import ch.steigis.overprint.domain.model.HealthDayStatus
import ch.steigis.overprint.domain.model.HealthReloadState
import ch.steigis.overprint.domain.model.DataSource
import ch.steigis.overprint.domain.model.DeviceConnection
import ch.steigis.overprint.domain.model.HealthSample
import ch.steigis.overprint.domain.model.HealthSeries
import ch.steigis.overprint.domain.model.GeoPoint
import ch.steigis.overprint.domain.model.GpsTrack
import ch.steigis.overprint.domain.model.Lap
import ch.steigis.overprint.domain.model.Split
import ch.steigis.overprint.domain.model.SplitKind
import ch.steigis.overprint.domain.model.TrackPoint
import ch.steigis.overprint.domain.stats.sanitizeActivity
import ch.steigis.overprint.domain.stats.sanitizeFitUnits
import ch.steigis.overprint.domain.stats.sanitizeLap
import ch.steigis.overprint.domain.stats.withDerivedTrackStats
import ch.steigis.overprint.domain.stats.withListExtras
import ch.steigis.overprint.domain.stats.withNormalizedElapsed
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min

class ActivityRepository(
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val rawStore: RawFileStore,
    /** Opens the shared folder from its stored URI. */
    private val openRawFolder: (String) -> RawFolder,
) {
    private val _rawFolderProblem = MutableStateFlow<String?>(null)

    /** Why the last copy to the shared folder failed, or null once a copy worked. */
    val rawFolderProblem: StateFlow<String?> = _rawFolderProblem

    private val _rawFileChanges = MutableStateFlow(0)

    /** Counts up whenever an original file is stored or removed, so counts of them can be redone. */
    val rawFileChanges: StateFlow<Int> = _rawFileChanges

    private fun storeRawFile(id: String, format: RawFormat, bytes: ByteArray) {
        rawStore.write(id, format, bytes)
        _rawFileChanges.update { it + 1 }
    }

    val activities: Flow<List<Activity>> = db.activities().observeActivities().map { list ->
        list.map { it.toModel() }
    }

    val deletedActivities: Flow<List<Activity>> = db.activities().observeDeleted().map { list ->
        list.map { it.toModel() }
    }

    val dailyHealth: Flow<List<DailyHealth>> = db.health().observeAll().map { list ->
        list.map { it.toModel() }
    }

    val dailyTraining: Flow<List<DailyTraining>> = db.training().observeAll().map { list ->
        list.map { it.toModel() }
    }

    suspend fun healthSamples(date: String): List<HealthSample> =
        db.healthSamples().forDate(date).map { it.toModel() }

    val healthReloads: Flow<List<HealthChartReload>> = db.healthReloads().observeAll().map { list ->
        list.map { it.toModel() }
    }

    val healthDayStatus: Flow<List<HealthDayStatus>> = db.healthStatus().observeAll().map { list ->
        list.map { it.toModel() }
    }

    /**
     * Gives every stored health day a status. Days stored before the app tracked completeness get
     * a best guess (see [legacyHealthDayStatus]); the doubtful ones are fetched again by the next
     * syncs. Local only, so it is cheap to call at start-up and before each sync.
     */
    suspend fun ensureHealthDayStatus() {
        db.healthStatus().datesWithoutStatus().forEach { date ->
            val day = db.health().byDate(date) ?: return@forEach
            val lastHeartRate = db.healthSamples().lastTimestamp(date, HealthSeries.HEART_RATE.name)
            db.healthStatus().upsert(legacyHealthDayStatus(date, day.updatedAtMillis, lastHeartRate).toEntity())
        }
    }

    /**
     * Records that a day's summary was asked for at [at], how far Garmin's data reached then, and
     * whether that was all Garmin will have ([garminDataFinal], judged by [latestUploadMillis]).
     */
    private suspend fun noteSummaryFetched(date: String, times: SummaryTimes?, at: Long, latestUploadMillis: Long?) {
        if (db.health().byDate(date) == null) return
        val existing = db.healthStatus().byDate(date)?.toModel() ?: HealthDayStatus(date)
        // Garmin's data for a day only ever grows, so an answer without the time keeps the old one.
        val dataEnd = listOfNotNull(existing.dataEndLocal, times?.dataEndLocal).maxOrNull()
        val grew = dataEnd != existing.dataEndLocal
        val finalAt = when {
            // Only a real answer says what Garmin has; a failed one leaves the marker as it was.
            times != null && garminDataFinal(date, at, latestUploadMillis) -> at
            grew -> null
            else -> existing.garminFinalAtMillis
        }
        db.healthStatus().upsert(
            existing.copy(
                dataEndLocal = dataEnd,
                summaryFetchedAtMillis = at,
                lastUploadMillis = times?.lastUploadMillis ?: existing.lastUploadMillis,
                garminFinalAtMillis = finalAt,
            ).toEntity(),
        )
    }

    /** The watch's latest known upload: stored, or from today's summary in [batch], whichever is newer. */
    private suspend fun latestUpload(batch: Map<String, SummaryTimes?>): Long? = listOfNotNull(
        db.healthStatus().latestUpload(),
        batch.values.mapNotNull { it?.lastUploadMillis }.maxOrNull(),
    ).maxOrNull()

    /** Records that all of a day's curves were fetched at [at], none of them failing. */
    private suspend fun noteSeriesFetched(date: String, at: Long) {
        if (db.health().byDate(date) == null) return
        val existing = db.healthStatus().byDate(date)?.toModel() ?: HealthDayStatus(date)
        db.healthStatus().upsert(existing.copy(seriesFetchedAtMillis = at).toEntity())
    }

    /**
     * Fetches one day's totals, curves and training again and replaces what is stored, for the
     * Refresh button on a Health day.
     */
    suspend fun refreshHealthDay(date: String, progress: (GarminSyncProgress) -> Unit = {}) {
        try {
            val prefs = settings.settings.first()
            if (!prefs.hasGarminCredentials) {
                error("Enter your Garmin Connect email and password in Settings")
            }
            val day = java.time.LocalDate.parse(date)
            val client = syncClient()
            authenticate(client, prefs, progress)
            val report: (String) -> Unit = { message -> progress(GarminSyncProgress(running = true, message = message)) }
            pullAndStoreHealth(client, day, day, refreshDates = setOf(date), onProgress = report)
            pullAndStoreTraining(client, day, day, report, refresh = setOf(date))
        } finally {
            activeSyncClient = null
        }
    }

    /**
     * Fetches again the past days whose stored copy is not complete (see [healthDaysToRefresh]),
     * in runs of consecutive days so the range requests are shared.
     */
    private suspend fun refreshIncompleteHealth(client: GarminClient, onProgress: (String) -> Unit) {
        val statuses = db.healthStatus().all().map { it.toModel() }
        val latestUpload = statuses.mapNotNull { it.lastUploadMillis }.maxOrNull()
        val dates = healthDaysToRefresh(statuses, java.time.LocalDate.now(), latestUpload)
        refreshHealthDates(client, dates, onRun = { from, to, _ -> onProgress("Completing health $from – $to") }, onProgress = onProgress)
    }

    /**
     * Fetches [dates] again and replaces what is stored, newest run first. Each run of consecutive
     * days is stored as it arrives, so a cancel or a rate limit keeps the runs already done.
     * [onRun] hears about each run before it starts, with how many days are already done.
     *
     * These are long runs of requests, so the client pauses before each day's curves and, when
     * Garmin answers 429, waits and asks again (see [RateLimitBackoff]) instead of giving up.
     */
    private suspend fun refreshHealthDates(
        client: GarminClient,
        dates: List<String>,
        onRun: (from: java.time.LocalDate, to: java.time.LocalDate, done: Int) -> Unit,
        onProgress: (String) -> Unit,
    ) {
        val previousBackoff = client.rateLimitBackoff
        val previousPause = client.dayPauseMillis
        client.rateLimitBackoff = RateLimitBackoff { seconds, attempt, maxWaits ->
            onProgress("Garmin asked to slow down. Continuing in $seconds s ($attempt of $maxWaits)")
        }
        client.dayPauseMillis = HEALTH_DAY_PAUSE_MILLIS
        try {
            var done = 0
            consecutiveRuns(dates, HEALTH_REFRESH_RUN_DAYS).asReversed().forEach { (from, to) ->
                val refresh = dates.filter { it in from.toString()..to.toString() }.toSet()
                onRun(from, to, done)
                pullAndStoreHealth(client, from, to, refreshDates = refresh, onProgress = onProgress)
                pullAndStoreTraining(client, from, to, onProgress, refresh = refresh)
                done += refresh.size
            }
        } finally {
            client.rateLimitBackoff = previousBackoff
            client.dayPauseMillis = previousPause
        }
    }

    /**
     * Settings → Refresh incomplete days: fetches every stored past day that is not complete and
     * that Garmin may have more of (see [incompleteHealthDays]), then says how it went (see
     * [refreshOutcomeMessage]). Days Garmin turns out to have no more data for drop off the list.
     */
    suspend fun refreshIncompleteHealthDays(progress: (GarminSyncProgress) -> Unit = {}) {
        try {
            val prefs = settings.settings.first()
            if (!prefs.hasGarminCredentials) {
                error("Enter your Garmin Connect email and password in Settings")
            }
            ensureHealthDayStatus()
            val today = java.time.LocalDate.now()
            val dates = incompleteHealthDays(db.healthStatus().all().map { it.toModel() }, today)
            if (dates.isEmpty()) {
                progress(GarminSyncProgress(running = false, message = "No earlier health day needs fetching again"))
                return
            }
            val client = syncClient()
            authenticate(client, prefs, progress)
            var done = 0
            try {
                refreshHealthDates(
                    client,
                    dates,
                    onRun = { from, to, finished ->
                        done = finished
                        val range = if (from == to) "$from" else "$from – $to"
                        progress(GarminSyncProgress(running = true, message = "Completing health $range", current = done, total = dates.size))
                    },
                    onProgress = { message ->
                        progress(GarminSyncProgress(running = true, message = message, current = done, total = dates.size))
                    },
                )
            } catch (err: GarminApiException) {
                if (err.httpCode != 429) throw err
                throw IllegalStateException(
                    "Garmin is still rate-limiting. Fetched $done of ${dates.size} days; " +
                        "tap Refresh incomplete days again later for the rest.",
                    err,
                )
            }
            val after = db.healthStatus().all().map { it.toModel() }
            val noMoreData = healthDaysGarminCutShort(after, today).count { it in dates }
            val notInFull = incompleteHealthDays(after, today).count { it in dates }
            progress(
                GarminSyncProgress(
                    running = false,
                    message = refreshOutcomeMessage(dates.size, noMoreData = noMoreData, notInFull = notInFull),
                    current = dates.size,
                    total = dates.size,
                ),
            )
        } finally {
            activeSyncClient = null
        }
    }

    /**
     * Download the day's missing detail curves. [force] asks for every metric again, which is
     * what a finished chart reload needs, and records whether Garmin actually had curves —
     * an older day usually has none until its charts are reloaded.
     */
    suspend fun syncHealthSeriesForDate(date: String, force: Boolean = false): Int {
        val prefs = settings.settings.first()
        if (!prefs.hasGarminCredentials) return 0
        val stored = db.healthSamples().metricsForDate(date)
            .mapNotNull { runCatching { HealthSeries.valueOf(it) }.getOrNull() }
            .toSet()
        val wanted = healthSeriesToDownload(
            stored,
            refreshAll = force,
            hasHrvSummary = db.health().byDate(date)?.hrvLastNight != null,
        )
        if (wanted.isEmpty()) return 0
        val day = java.time.LocalDate.parse(date)
        val client = GarminClient()
        authenticate(client, prefs) {}
        var failed = false
        val series = client.pullHealthSeries(
            day,
            day,
            metricsForDate = { if (it == date) wanted else emptySet() },
            onRequestFailed = { failed = true },
        )
        // Only a fetch of every curve, none of them failing, says anything about the whole day.
        if ((force || stored.isEmpty()) && !failed) noteSeriesFetched(date, System.currentTimeMillis())
        // A metric Garmin answers with nothing keeps whatever is already stored: a reload that
        // comes back short must not delete curves the day already had.
        storeHealthSeries(series, overwriteDates = if (force) setOf(date) else emptySet())
        noteHealthChartOutcome(date, stored + series.map { it.metric })
        return series.size
    }

    /**
     * Garmin's "Reload Chart": queue the restore of one offloaded day. The curves arrive a few
     * minutes later, so the caller has to come back and pull them with [syncHealthSeriesForDate].
     */
    suspend fun requestHealthChartReload(date: String): HealthChartReload {
        val prefs = settings.settings.first()
        if (!prefs.hasGarminCredentials) {
            error("Enter your Garmin Connect email and password in Settings")
        }
        val client = GarminClient()
        authenticate(client, prefs) {}
        val state = client.requestHealthChartReload(date)
        val now = System.currentTimeMillis()
        val row = HealthChartReload(
            date = date,
            state = state,
            requestedAtMillis = now,
            checkedAtMillis = now,
            message = healthReloadMessage(state),
        )
        db.healthReloads().upsert(row.toEntity())
        return row
    }

    /**
     * Remember why a day has no curves: offloaded by Garmin, waiting on a queued reload,
     * or stored for good. A queued reload keeps its clock until Garmin has had its minutes.
     */
    private suspend fun noteHealthChartOutcome(date: String, present: Set<HealthSeries>) {
        val day = runCatching { java.time.LocalDate.parse(date) }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        val existing = db.healthReloads().byDate(date)?.toModel()
        if (healthChartsPresent(present)) {
            db.healthReloads().upsert(
                HealthChartReload(
                    date = date,
                    state = HealthReloadState.LOADED,
                    requestedAtMillis = existing?.requestedAtMillis ?: 0L,
                    checkedAtMillis = now,
                ).toEntity(),
            )
            return
        }
        if (!healthReloadEligible(day)) return
        if (existing != null && healthReloadStillWaiting(existing, now)) {
            db.healthReloads().upsert(existing.copy(checkedAtMillis = now).toEntity())
            return
        }
        // A reload whose window has passed without curves means Garmin had nothing to send.
        val state = if (existing?.state == HealthReloadState.REQUESTED) {
            HealthReloadState.UNAVAILABLE
        } else {
            HealthReloadState.OFFLOADED
        }
        db.healthReloads().upsert(
            HealthChartReload(
                date = date,
                state = state,
                requestedAtMillis = existing?.requestedAtMillis ?: 0L,
                checkedAtMillis = now,
                message = healthReloadMessage(state),
            ).toEntity(),
        )
    }

    /** A queued reload, or a spent quota, keeps its state until its own clock runs out. */
    private fun healthReloadStillWaiting(row: HealthChartReload, nowMillis: Long): Boolean = when (row.state) {
        HealthReloadState.REQUESTED ->
            nowMillis - row.requestedAtMillis < HEALTH_RELOAD_READY_MINUTES * 60_000L
        HealthReloadState.LIMIT_REACHED ->
            nowMillis - row.requestedAtMillis < HEALTH_RELOAD_LIMIT_HOURS * 3_600_000L
        else -> false
    }

    /**
     * After a bulk pull, record which of the days that have totals are also missing their
     * curves, so the Health screen can offer the reload without another round trip.
     */
    private suspend fun noteHealthChartRange(start: java.time.LocalDate, end: java.time.LocalDate) {
        val byDate = db.healthSamples().presentMetrics(start.toString(), end.toString())
            .groupBy({ it.date }, { runCatching { HealthSeries.valueOf(it.metric) }.getOrNull() })
            .mapValues { (_, names) -> names.filterNotNull().toSet() }
        db.health().datesInRange(start.toString(), end.toString()).forEach { iso ->
            noteHealthChartOutcome(iso, byDate[iso].orEmpty())
        }
    }

    suspend fun syncDailyHealthForDate(date: String): DailyHealth? {
        val prefs = settings.settings.first()
        if (!prefs.hasGarminCredentials) return null
        val day = java.time.LocalDate.parse(date)
        val client = GarminClient()
        authenticate(client, prefs) {}
        val fetchedAt = System.currentTimeMillis()
        val times = mutableMapOf<String, SummaryTimes?>()
        val days = client.pullHealth(day, day, includeDailySummaries = true) { d, t -> times[d] = t }
        val now = System.currentTimeMillis()
        days.forEach { incoming ->
            val existing = db.health().byDate(incoming.date)?.toModel()
            val merged = if (existing == null) incoming else mergeDailyHealth(existing, incoming, overwrite = true)
            db.health().upsert(merged.copy(updatedAtMillis = now).toEntity())
        }
        val latestUpload = latestUpload(times)
        times.forEach { (d, t) -> noteSummaryFetched(d, t, fetchedAt, latestUpload) }
        return db.health().byDate(date)?.toModel()
    }

    suspend fun get(id: String): ActivityDetail? {
        val entity = db.activities().byId(id) ?: return null
        val track = withNormalizedElapsed(sanitizeFitUnits(db.tracks().forActivity(id).map { it.toModel() }))
        val laps = db.laps().forActivity(id).map { it.toModel() }
        val splits = db.splits().forActivity(id).mapNotNull { it.toModel() }
        val devices = db.devices().forActivity(id).map { it.toModel() }
        return ActivityDetail(entity.toModel().withDerivedTrackStats(track), track, laps, splits, devices)
    }

    suspend fun gpsTracks(
        activityIds: Collection<String>,
        maxPointsPerTrack: Int = 160,
    ): List<GpsTrack> {
        if (activityIds.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<String, MutableList<GeoPoint>>()
        for (chunk in activityIds.distinct().chunked(80)) {
            val samples = db.tracks().gpsSamplesFor(chunk, stride = 12)
            for (sample in samples) {
                val lat = sample.latitude ?: continue
                val lon = sample.longitude ?: continue
                grouped.getOrPut(sample.activityId) { mutableListOf() }
                    .add(GeoPoint(lat, lon))
            }
        }
        return grouped.mapNotNull { (id, pts) ->
            val slim = downsample(pts, maxPointsPerTrack)
            if (slim.size < 2) return@mapNotNull null
            GpsTrack(
                activityId = id,
                points = slim,
                minLat = slim.minOf { it.lat },
                maxLat = slim.maxOf { it.lat },
                minLon = slim.minOf { it.lon },
                maxLon = slim.maxOf { it.lon },
            )
        }
    }

    suspend fun search(query: String): List<Activity> =
        if (query.isBlank()) db.activities().all().map { it.toModel() }
        else db.activities().search(query).map { it.toModel() }

    /** Settings → Import: adds the file as an activity, unless Overprint already has it (see [importBytes]). */
    suspend fun importFile(bytes: ByteArray, fileName: String): ImportResult = importBytes(bytes, fileName)

    /**
     * Imports a file unless its activity is already there: the same file (same content, so the
     * same id, see [ActivityFileParser.idFor]) or the same activity in another file, one that
     * starts within a minute and lasts about as long (see [sameActivity]) — such as a FIT
     * downloaded from Garmin Connect for an activity the sync brought in, or the GPX of a FIT.
     * Then nothing is added; if that activity has no original file yet, this file becomes it
     * (for a Garmin activity only a FIT, so the better file is never shadowed), and an activity
     * stored without a track is parsed from it. [copyToFolder] false is for files that already
     * come from the shared folder; [forcedId] is the id a folder file's name gives (see
     * [mirrorFileName]), whose name then says nothing about the activity.
     */
    private suspend fun importBytes(
        bytes: ByteArray,
        fileName: String,
        copyToFolder: Boolean = true,
        forcedId: String? = null,
    ): ImportResult {
        val id = forcedId ?: ActivityFileParser.idFor(bytes)
        // The same file again: nothing to parse when it is complete already.
        db.activities().byId(id)?.toModel()?.let { same ->
            if (same.deleted) return ImportResult(same, ImportOutcome.IN_TRASH)
            if (same.hasTrack && rawFileFormat(same.id) != null) return ImportResult(same, ImportOutcome.ALREADY_THERE)
        }
        val format = rawFormatOf(bytes, fileName)
        val detail = if (format != null) {
            parseRawFile(id, RawFile(format, bytes), fileName.takeIf { forcedId == null })
        } else {
            withContext(Dispatchers.IO) { ActivityFileParser.parse(bytes, fileName, id) }
        }
        val same = db.activities().byId(id)?.toModel() ?: findSameActivity(detail.activity)
        if (same == null) {
            save(detail)
            format?.let { storeImported(detail.activity, it, bytes, copyToFolder) }
            return ImportResult(detail.activity, ImportOutcome.ADDED)
        }
        if (same.deleted) return ImportResult(same, ImportOutcome.IN_TRASH)
        val takesFile = format != null && rawFileFormat(same.id) == null &&
            (same.source != DataSource.GARMIN || format == RawFormat.FIT)
        if (!takesFile) return ImportResult(same, ImportOutcome.ALREADY_THERE)
        val raw = RawFile(format!!, bytes)
        // Parsed before it is stored, so a file that cannot be read leaves nothing behind.
        val parsed = if (same.hasTrack) null else parseRawFile(same.id, raw, fileName).keeping(same)
        storeImported(same, format, bytes, copyToFolder)
        parsed?.let { save(it) }
        return ImportResult(same, ImportOutcome.KEPT_AS_ORIGINAL)
    }

    private suspend fun storeImported(activity: Activity, format: RawFormat, bytes: ByteArray, copyToFolder: Boolean) {
        if (copyToFolder) keepRawFile(activity, format, bytes)
        else withContext(Dispatchers.IO) { storeRawFile(activity.id, format, bytes) }
    }

    /** A stored activity (trash included) that is [activity] by start time and duration. */
    private suspend fun findSameActivity(activity: Activity): Activity? {
        val start = activity.startTimeMillis
        return db.activities().startingBetween(start - SAME_START_MILLIS, start + SAME_START_MILLIS)
            .map { it.toModel() }
            .filter { sameActivity(it, activity) }
            .minByOrNull { kotlin.math.abs(it.startTimeMillis - start) }
    }

    suspend fun removeDemoActivities() {
        db.activities().idsBySource(DataSource.DEMO.name).forEach { delete(it) }
        settings.update { it.copy(demoLoaded = false) }
    }

    /**
     * The client of the sync, history load or activity download that holds the sync slot, while
     * it runs: each of those clears it when it ends, so a cancelled client never outlives its run.
     */
    @Volatile private var activeSyncClient: GarminClient? = null

    private fun syncClient(): GarminClient = GarminClient().also { activeSyncClient = it }

    /**
     * Aborts the Garmin request of the running sync. The caller cancels the coroutine too; this
     * only makes sure a download in flight does not hold it until it finishes.
     */
    fun cancelGarminSync() {
        activeSyncClient?.cancel()
        activeSyncClient = null
    }

    suspend fun syncGarmin(progress: (GarminSyncProgress) -> Unit = {}) {
        try {
            val prefs = settings.settings.first()
            if (!prefs.hasGarminCredentials) {
                error("Enter your Garmin Connect email and password in Settings")
            }
            val client = syncClient()
            authenticate(client, prefs, progress)
            val skipFetch = (
                db.activities().deletedIds() + db.activities().idsWithTrack()
                ).toHashSet()
            // Restored from folder files: the list walk goes on past known history to name them.
            val unnamed = db.activities().all()
                .filter { it.source == DataSource.GARMIN.name && it.name == garminPlaceholderName(it.externalId) }
                .mapTo(HashSet()) { it.id }
            val warnings = mutableListOf<String>()
            var imported = 0
            var listed = 0
            var start = 0
            val pageSize = 20
            progress(GarminSyncProgress(running = true, message = "Looking for new Garmin activities…"))
            while (true) {
                progress(
                    GarminSyncProgress(
                        running = true,
                        message = "Looking for new Garmin activities…",
                        current = imported,
                        warnings = warnings.toList(),
                    ),
                )
                val page = client.listActivities(start, pageSize)
                if (page.isEmpty()) break
                listed += page.size
                page.filter { it.id in skipFetch }.forEach { summary ->
                    mergeListExtras(summary)
                    unnamed -= summary.id
                }
                if (garminReachedKnownHistory(page.map { it.id }, skipFetch) && unnamed.isEmpty()) break
                val toFetch = page.filter { it.id !in skipFetch }
                val batchTotal = imported + toFetch.size
                toFetch.forEach { summary ->
                    progress(
                        GarminSyncProgress(
                            running = true,
                            message = "Downloading ${summary.name}",
                            current = imported,
                            total = batchTotal,
                            warnings = warnings.toList(),
                        ),
                    )
                    // A file kept from an earlier try is read again rather than downloaded.
                    var downloaded: ByteArray? = null
                    val detail = runCatching {
                        val kept = withContext(Dispatchers.IO) { rawStore.read(summary.id) }
                            ?.takeIf { it.format == RawFormat.FIT }?.bytes
                        val fit = kept ?: client.downloadFitBytes(summary.externalId).also { downloaded = it }
                        withContext(Dispatchers.IO) { garminDetailFromFit(fit, summary.externalId) }
                    }.getOrElse { err ->
                        if (err is CancellationException) throw err
                        warnings += "${summary.name}: ${err.message ?: err.javaClass.simpleName}"
                        ActivityDetail(summary.copy(hasTrack = false), emptyList(), emptyList())
                    }
                    val stored = detail.copy(
                        activity = detail.activity.withListExtras(summary).copy(
                            name = summary.name,
                            location = summary.location ?: detail.activity.location,
                        ),
                    )
                    save(stored)
                    unnamed -= summary.id
                    // Kept even when it could not be parsed: a later parser may read it.
                    downloaded?.let { keepRawFile(stored.activity, RawFormat.FIT, it) }
                    skipFetch += summary.id
                    imported++
                }
                if (page.size < pageSize) break
                start += pageSize
                if (start > 2000) break
            }
            if (listed == 0) {
                error("Garmin returned 0 activities (${client.lastListDiagnostic}).")
            }
            // The walk reached the end of the list (or its 2000-activity cap) without Garmin listing
            // these (deleted on Connect): name them by their sport, so later syncs stop walking.
            unnamed.forEach { id ->
                val left = db.activities().byId(id)?.toModel() ?: return@forEach
                db.activities().upsert(left.copy(name = "${left.type.displayName} activity").toEntity())
            }
            val summaryText = when {
                imported == 0 -> "No new Garmin activities"
                else -> buildString {
                    append("Imported $imported new Garmin ${if (imported == 1) "activity" else "activities"}")
                    if (warnings.isNotEmpty()) append(" (${warnings.size} without FIT track)")
                }
            }
            runCatching {
                progress(GarminSyncProgress(running = true, message = "Updating recent health…"))
                val (start, end) = healthRecentRange()
                val report: (String) -> Unit = { message ->
                    progress(GarminSyncProgress(running = true, message = message, warnings = warnings.toList()))
                }
                ensureHealthDayStatus()
                pullAndStoreHealth(client, start, end, refreshDates = setOf(end.toString()), onProgress = report)
                pullAndStoreTraining(client, start, end, report)
                // After today's summary, which says when the watch last uploaded.
                refreshIncompleteHealth(client, report)
                backfillOnce(start, { it.hrvBackfilled }, { it.copy(hrvBackfilled = true) }) { from, to ->
                    fillStoredHealth(client.pullHrvSummaries(from, to, report))
                }
                backfillOnce(start, { it.sleepBackfilled }, { it.copy(sleepBackfilled = true) }) { from, to ->
                    fillStoredHealth(client.pullSleepStats(from, to, report))
                }
                backfillOnce(start, { it.trainingBackfilled }, { it.copy(trainingBackfilled = true) }) { from, to ->
                    pullAndStoreTraining(client, from, to, report)
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                warnings += "Health: ${err.message ?: err.javaClass.simpleName}"
            }
            progress(
                GarminSyncProgress(
                    running = false,
                    message = if (warnings.any { it.startsWith("Health:") }) "$summaryText (${warnings.last()})" else summaryText,
                    current = imported,
                    total = imported,
                    warnings = warnings,
                ),
            )
        } finally {
            activeSyncClient = null
        }
    }

    /** Older months/years. Call from Health, not from the automatic activity sync. */
    suspend fun syncHealthHistory(progress: (GarminSyncProgress) -> Unit = {}) {
        try {
            val prefs = settings.settings.first()
            if (!prefs.hasGarminCredentials) {
                error("Enter your Garmin Connect email and password in Settings")
            }
            val client = syncClient()
            authenticate(client, prefs, progress)
            val (start, end) = healthHistoryRange(db.health().oldestDate(), prefs.healthHistoryOldest)
            if (end.isBefore(start)) {
                progress(GarminSyncProgress(running = false, message = "No older health window to load"))
                return
            }
            progress(GarminSyncProgress(running = true, message = "Loading health $start – $end"))
            val stored = pullAndStoreHealth(client, start, end, refreshDates = emptySet()) { message ->
                progress(GarminSyncProgress(running = true, message = message))
            }
            pullAndStoreTraining(client, start, end, onProgress = { message ->
                progress(GarminSyncProgress(running = true, message = message))
            })
            // Move the walk back even when Garmin had nothing for the window, otherwise the next
            // press would ask for the same empty range again and never reach further history.
            settings.update { it.copy(healthHistoryOldest = start.toString()) }
            progress(
                GarminSyncProgress(
                    running = false,
                    message = if (stored == 0) {
                        "No Garmin health for $start – $end. Load again to go further back."
                    } else {
                        "Stored $stored health ${if (stored == 1) "day" else "days"} ($start – $end)"
                    },
                    current = stored,
                    total = stored,
                ),
            )
        } finally {
            activeSyncClient = null
        }
    }

    /**
     * Training metrics for [start]..[end], fetched and stored four weeks at a time, newest first.
     * Status, load and fitness age cost one request per day (see [trainingRequestsFor]), so a long
     * history is many requests: storing each chunk as it arrives means a cancel or a rate limit
     * keeps what came, and the next run skips the days already marked fetched. Older values are
     * kept, today's and those of the [refresh] days are asked for again and replaced.
     */
    private suspend fun pullAndStoreTraining(
        client: GarminClient,
        start: java.time.LocalDate,
        end: java.time.LocalDate,
        onProgress: (String) -> Unit,
        refresh: Set<String> = emptySet(),
    ) {
        val today = java.time.LocalDate.now().toString()
        healthDateChunks(start, end).asReversed().forEach { (from, to) ->
            val fetched = db.training().fetchedDates(from.toString(), to.toString()).toSet() - refresh
            val days = client.pullTraining(
                from,
                to,
                statusFor = { trainingRequestsFor(it, today, fetched).status },
                fitnessAgeFor = { trainingRequestsFor(it, today, fetched).fitnessAge },
                onProgress = onProgress,
            )
            val now = System.currentTimeMillis()
            days.forEach { incoming ->
                val existing = db.training().byDate(incoming.date)?.toModel()
                val overwrite = incoming.date == today || incoming.date in refresh
                val merged = if (existing == null) incoming else mergeDailyTraining(existing, incoming, overwrite = overwrite)
                db.training().upsert(merged.copy(updatedAtMillis = now).toEntity())
            }
        }
    }

    /**
     * Fills what a newer app version reads into the days stored before it, once: [fill] gets the
     * stored days older than [before] (the recent sync covers the rest). The flag is set only after
     * [fill] returned, so a failed or cancelled run is tried again on the next sync.
     */
    private suspend fun backfillOnce(
        before: java.time.LocalDate,
        done: (AppSettings) -> Boolean,
        markDone: (AppSettings) -> AppSettings,
        fill: suspend (from: java.time.LocalDate, to: java.time.LocalDate) -> Unit,
    ) {
        if (done(settings.settings.first())) return
        val oldest = db.health().oldestDate()?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
        if (oldest != null && oldest.isBefore(before)) fill(oldest, before.minusDays(1))
        settings.update(markDone)
    }

    /** Merges [incoming] into the stored days it belongs to, filling only their empty fields. */
    private suspend fun fillStoredHealth(incoming: List<DailyHealth>) {
        val now = System.currentTimeMillis()
        incoming.forEach { day ->
            val existing = db.health().byDate(day.date)?.toModel() ?: return@forEach
            db.health().upsert(mergeDailyHealth(existing, day, overwrite = false).copy(updatedAtMillis = now).toEntity())
        }
    }

    /**
     * Stores [start]..[end]: days not stored yet in full, and the [refreshDates] fetched again with
     * their stored totals and curves replaced. Other stored days only get what they are missing.
     * Records in each day's [HealthDayStatus] what was fetched and how far Garmin's data reached.
     */
    private suspend fun pullAndStoreHealth(
        client: GarminClient,
        start: java.time.LocalDate,
        end: java.time.LocalDate,
        refreshDates: Set<String>,
        onProgress: (String) -> Unit,
    ): Int {
        val knownDates = db.health().datesInRange(start.toString(), end.toString()).toSet()
        val summaryDates = buildSet {
            var cursor = start
            while (!cursor.isAfter(end)) {
                val iso = cursor.toString()
                if (iso in refreshDates || iso !in knownDates) add(iso)
                cursor = cursor.plusDays(1)
            }
        }
        val summaryFetchedAt = System.currentTimeMillis()
        val summaryTimes = mutableMapOf<String, SummaryTimes?>()
        val days = client.pullHealth(
            start,
            end,
            includeDailySummaries = summaryDates.isNotEmpty(),
            summaryDates = summaryDates,
            onProgress = onProgress,
            onSummary = { date, times -> summaryTimes[date] = times },
        )
        val now = System.currentTimeMillis()
        days.forEach { incoming ->
            val existing = db.health().byDate(incoming.date)?.toModel()
            val overwrite = incoming.date in refreshDates
            val merged = if (existing == null) incoming else mergeDailyHealth(existing, incoming, overwrite)
            db.health().upsert(merged.copy(updatedAtMillis = now).toEntity())
        }
        val latestUpload = latestUpload(summaryTimes)
        summaryTimes.forEach { (date, times) -> noteSummaryFetched(date, times, summaryFetchedAt, latestUpload) }
        val storedMetrics = db.healthSamples().presentMetrics(start.toString(), end.toString())
            .groupBy({ it.date }, { it.metric })
            .mapValues { (_, names) ->
                names.mapNotNull { runCatching { HealthSeries.valueOf(it) }.getOrNull() }.toSet()
            }
        val hrvDates = db.health().datesWithHrv(start.toString(), end.toString()).toSet()
        // Days whose every curve is asked for: refreshed ones, and those with none stored yet.
        val fullSeriesDates = mutableSetOf<String>()
        // Days with a curve request Garmin failed: their curves are not known to be whole.
        val failedSeriesDates = mutableSetOf<String>()
        runCatching {
            val series = client.pullHealthSeries(
                start,
                end,
                metricsForDate = { date ->
                    val refreshAll = date in refreshDates
                    val stored = storedMetrics[date].orEmpty()
                    healthSeriesToDownload(stored, refreshAll = refreshAll, hasHrvSummary = date in hrvDates)
                        .also { if (it.isNotEmpty() && (refreshAll || stored.isEmpty())) fullSeriesDates += date }
                },
                onProgress = onProgress,
                onRequestFailed = { failedSeriesDates += it },
            )
            storeHealthSeries(series, overwriteDates = refreshDates)
            val seriesFetchedAt = System.currentTimeMillis()
            (fullSeriesDates - failedSeriesDates).forEach { noteSeriesFetched(it, seriesFetchedAt) }
            noteHealthChartRange(start, end)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            if (err is GarminApiException && (err.isAuthFailure || err.httpCode == 429)) throw err
        }
        return days.size
    }

    private suspend fun storeHealthSeries(samples: List<HealthSample>, overwriteDates: Set<String>) {
        samples.groupBy { it.date to it.metric }.forEach { (key, points) ->
            val (date, metric) = key
            if (date !in overwriteDates && db.healthSamples().countFor(date, metric.name) > 0) return@forEach
            db.healthSamples().replaceMetric(date, metric.name, points.map { it.toEntity() })
        }
    }

    /** The format of the activity's original file stored in the app, or null when none is. */
    suspend fun rawFileFormat(id: String): RawFormat? = withContext(Dispatchers.IO) { rawStore.format(id) }

    /**
     * Reads one activity's original file again and replaces its track, laps and splits, so data
     * the parser has learned to read since shows up. Uses the stored file; a Garmin activity
     * without one is downloaded (and the file kept). Name, location and notes stay as they are.
     */
    suspend fun rereadActivity(id: String, progress: (GarminSyncProgress) -> Unit = {}): ActivityDetail {
        try {
            val existing = db.activities().byId(id)?.toModel() ?: error("Activity not found")
            val stored = withContext(Dispatchers.IO) { rawStore.read(id) }
            val fresh = if (stored != null) {
                progress(GarminSyncProgress(running = true, message = "Reading ${existing.name}"))
                parseRawFile(id, stored)
            } else {
                val (_, client) = garminClientFor(id, progress)
                progress(GarminSyncProgress(running = true, message = "Downloading ${existing.name}"))
                val fit = client.downloadFitBytes(existing.externalId)
                keepRawFile(existing, RawFormat.FIT, fit)
                parseRawFile(id, RawFile(RawFormat.FIT, fit))
            }
            save(fresh.keeping(existing))
            return get(id) ?: error("Activity not found")
        } finally {
            activeSyncClient = null
        }
    }

    /** The activity's original file: the stored copy, or for a Garmin activity, from Garmin Connect. */
    suspend fun originalFile(id: String, progress: (GarminSyncProgress) -> Unit = {}): RawFile {
        try {
            withContext(Dispatchers.IO) { rawStore.read(id) }?.let { return it }
            val (existing, client) = garminClientFor(id, progress)
            progress(GarminSyncProgress(running = true, message = "Downloading FIT file"))
            val fit = client.downloadFitBytes(existing.externalId)
            keepRawFile(existing, RawFormat.FIT, fit)
            return RawFile(RawFormat.FIT, fit)
        } finally {
            activeSyncClient = null
        }
    }

    /** The ids of the activities whose original file is stored. */
    suspend fun rawFileIds(): Set<String> = withContext(Dispatchers.IO) { rawStore.ids() }

    /**
     * Settings → Download missing FIT files: fetches the FIT file of every Garmin activity that
     * has none stored, one at a time with a pause, waiting when Garmin answers 429. An activity
     * stored without a track is parsed from its file too.
     */
    suspend fun downloadMissingFitFiles(progress: (GarminSyncProgress) -> Unit = {}) {
        try {
            val prefs = settings.settings.first()
            if (!prefs.hasGarminCredentials) {
                error("Enter your Garmin Connect email and password in Settings")
            }
            val stored = withContext(Dispatchers.IO) { rawStore.ids() }
            val missing = db.activities().all().map { it.toModel() }
                .filter { it.source == DataSource.GARMIN && it.id !in stored && it.externalId.isNotBlank() }
            if (missing.isEmpty()) {
                progress(GarminSyncProgress(running = false, message = "Every Garmin activity has its FIT file"))
                return
            }
            val client = syncClient()
            authenticate(client, prefs, progress)
            var done = 0
            var fetched = 0
            val warnings = mutableListOf<String>()
            client.rateLimitBackoff = RateLimitBackoff { seconds, attempt, maxWaits ->
                progress(
                    GarminSyncProgress(
                        running = true,
                        message = "Garmin asked to slow down. Continuing in $seconds s ($attempt of $maxWaits)",
                        current = done,
                        total = missing.size,
                        warnings = warnings.toList(),
                    ),
                )
            }
            try {
                missing.forEach { activity ->
                    progress(
                        GarminSyncProgress(
                            running = true,
                            message = "Downloading ${activity.name}",
                            current = done,
                            total = missing.size,
                            warnings = warnings.toList(),
                        ),
                    )
                    try {
                        val fit = client.downloadFitBytes(activity.externalId)
                        keepRawFile(activity, RawFormat.FIT, fit)
                        fetched++
                        if (!activity.hasTrack) {
                            save(parseRawFile(activity.id, RawFile(RawFormat.FIT, fit)).keeping(activity))
                        }
                    } catch (err: CancellationException) {
                        throw err
                    } catch (err: GarminApiException) {
                        if (err.isAuthFailure || err.httpCode == 429) throw err
                        warnings += "${activity.name}: ${err.message}"
                    } catch (err: Exception) {
                        warnings += "${activity.name}: ${err.message ?: err.javaClass.simpleName}"
                    }
                    done++
                    delay(FIT_DOWNLOAD_PAUSE_MILLIS)
                }
            } catch (err: GarminApiException) {
                if (err.httpCode != 429) throw err
                throw IllegalStateException(
                    "Garmin is still rate-limiting. Went through $done of ${missing.size} activities; " +
                        "tap Download missing FIT files again later for the rest.",
                    err,
                )
            }
            progress(
                GarminSyncProgress(
                    running = false,
                    message = "Downloaded $fetched FIT ${if (fetched == 1) "file" else "files"}",
                    current = done,
                    total = missing.size,
                    warnings = warnings,
                ),
            )
        } finally {
            activeSyncClient = null
        }
    }

    /**
     * Puts a plain copy of every stored original file that the shared folder lacks into it, and
     * clears files a cancelled copy left half written. Returns how many files were copied.
     */
    suspend fun copyRawFilesToFolder(progress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int =
        withContext(Dispatchers.IO) {
            val folder = rawFolder() ?: error("Choose a folder first")
            val present = folder.list()
            // Only Overprint's own leftovers: other apps may be writing .part files there too.
            present.filterKeys { name ->
                name.endsWith(PARTIAL_SUFFIX) && activityIdFromMirrorName(name.removeSuffix(PARTIAL_SUFFIX)) != null
            }.values.forEach { runCatching { folder.delete(it.id) } }
            val inFolder = present.keys.mapNotNullTo(HashSet()) { activityIdFromMirrorName(it) }
            // Files put there by hand keep their names; their content says which ones are in.
            val handPlaced = present.filter { (name, _) -> isActivityFile(name) && activityIdFromMirrorName(name) == null }
                .values.mapNotNullTo(HashSet()) { runCatching { sha256Hex(folder.read(it.id)) }.getOrNull() }
            val todo = rawStore.ids().filter { it !in inFolder }.mapNotNull { id ->
                val activity = db.activities().byId(id)?.toModel() ?: return@mapNotNull null
                val format = rawStore.format(id) ?: return@mapNotNull null
                activity to format
            }
            var copied = 0
            todo.forEachIndexed { i, (activity, format) ->
                ensureActive()
                progress(i, todo.size)
                val raw = rawStore.read(activity.id) ?: return@forEachIndexed
                if (sha256Hex(raw.bytes) in handPlaced) return@forEachIndexed
                folder.write(mirrorFileName(activity.id, activity.startTimeMillis, format), raw.bytes)
                copied++
            }
            _rawFolderProblem.value = null
            copied
        }

    /**
     * Brings files from the shared folder into the app: a file named for an activity (see
     * [mirrorFileName]) becomes its stored original, and an activity that is missing, or stored
     * without a track, is parsed from it. Any other FIT, GPX or TCX file is imported as a new
     * activity. Activities in the trash, and ones already holding their file and a track, are
     * skipped.
     */
    suspend fun importRawFilesFromFolder(progress: (done: Int, total: Int) -> Unit = { _, _ -> }): FolderImport =
        withContext(Dispatchers.IO) {
            val folder = rawFolder() ?: error("Choose a folder first")
            val files = folder.list().filterKeys(::isActivityFile).toSortedMap()
            val deleted = db.activities().deletedIds().toHashSet()
            val counts = IntArray(FolderOutcome.entries.size)
            val failed = mutableListOf<String>()
            files.entries.forEachIndexed { i, (name, file) ->
                ensureActive()
                progress(i, files.size)
                try {
                    counts[importFolderFile(folder, name, file, deleted).ordinal]++
                } catch (err: CancellationException) {
                    throw err
                } catch (err: Exception) {
                    failed += "$name: ${err.message ?: err.javaClass.simpleName}"
                }
            }
            FolderImport(
                restored = counts[FolderOutcome.RESTORED.ordinal],
                added = counts[FolderOutcome.ADDED.ordinal],
                skipped = counts[FolderOutcome.SKIPPED.ordinal],
                failed = failed,
            )
        }

    private suspend fun importFolderFile(
        folder: RawFolder,
        name: String,
        file: FolderFile,
        deleted: Set<String>,
    ): FolderOutcome {
        val id = activityIdFromMirrorName(name)
            // Put there by hand: imported like any file, so a duplicate is caught the same way.
            ?: return importBytes(folder.read(file.id), name, copyToFolder = false).outcome.toFolderOutcome()
        if (alreadyComplete(id, deleted)) return FolderOutcome.SKIPPED
        val bytes = folder.read(file.id)
        val format = rawFormatOf(bytes, name) ?: return FolderOutcome.SKIPPED
        val existing = db.activities().byId(id)?.toModel()
            // Missing: recreated unless the same activity is there under another id.
            ?: return importBytes(bytes, name, copyToFolder = false, forcedId = id).outcome.toFolderOutcome()
        // Parsed before it is stored, so a file that cannot be read leaves nothing behind. The
        // name Overprint gave the file says nothing about the activity, so its content names it.
        val parsed = if (existing.hasTrack) null else parseRawFile(id, RawFile(format, bytes)).keeping(existing)
        withContext(Dispatchers.IO) { storeRawFile(id, format, bytes) }
        parsed?.let { save(it) }
        return FolderOutcome.RESTORED
    }

    /** Whether [id] needs nothing from the folder: in the trash, or stored with its file and a track. */
    private suspend fun alreadyComplete(id: String, deleted: Set<String>): Boolean {
        if (id in deleted) return true
        val existing = db.activities().byId(id) ?: return false
        return existing.hasTrack && rawStore.has(id)
    }

    /** A FIT, GPX or TCX file in the folder, not one still being written. */
    private fun isActivityFile(name: String): Boolean =
        !name.endsWith(PARTIAL_SUFFIX) && RawFormat.fromExtension(name.substringAfterLast('.', "")) != null

    private suspend fun rawFolder(): RawFolder? {
        val uri = settings.settings.first().rawFolderUri
        return if (uri.isBlank()) null else openRawFolder(uri)
    }

    /**
     * Stores [bytes] as [activity]'s original file and puts a plain copy in the shared folder, if
     * one is chosen. A failed folder copy is reported in [rawFolderProblem], not thrown: the
     * activity and its stored file are fine, and Settings can copy the rest later.
     */
    private suspend fun keepRawFile(activity: Activity, format: RawFormat, bytes: ByteArray) = withContext(Dispatchers.IO) {
        storeRawFile(activity.id, format, bytes)
        try {
            val folder = rawFolder() ?: return@withContext
            val name = mirrorFileName(activity.id, activity.startTimeMillis, format)
            folder.write(name, bytes, existingId = folder.list()[name]?.id)
            _rawFolderProblem.value = null
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            _rawFolderProblem.value =
                "Could not copy ${activity.name} to the folder: ${err.message ?: err.javaClass.simpleName}"
        }
    }

    /**
     * Parses a stored or folder file as [activityId]. [fileName] is a name the person gave the
     * file, which then names the activity; without one the file's content names it.
     */
    private suspend fun parseRawFile(activityId: String, raw: RawFile, fileName: String? = null): ActivityDetail =
        withContext(Dispatchers.IO) {
            val externalId = garminExternalId(activityId)
            if (externalId != null && raw.format == RawFormat.FIT) {
                garminDetailFromFit(raw.bytes, externalId)
            } else {
                ActivityFileParser.parse(
                    raw.bytes,
                    fileName ?: "activity.${raw.format.extension}",
                    activityId,
                    nameFromFile = fileName != null,
                )
            }
        }

    private suspend fun garminClientFor(
        id: String,
        progress: (GarminSyncProgress) -> Unit,
    ): Pair<Activity, GarminClient> {
        val existing = db.activities().byId(id)?.toModel() ?: error("Activity not found")
        if (existing.source != DataSource.GARMIN) error("Only activities downloaded from Garmin are available there")
        val prefs = settings.settings.first()
        if (!prefs.hasGarminCredentials) {
            error("Enter your Garmin Connect email and password in Settings")
        }
        val client = syncClient()
        authenticate(client, prefs, progress)
        return existing to client
    }

    /**
     * Prefer the stored DI session so the password is sent to Garmin only when there is
     * no usable access or refresh token left. A rejected session is dropped before SSO.
     */
    private suspend fun authenticate(
        client: GarminClient,
        prefs: AppSettings,
        progress: (GarminSyncProgress) -> Unit,
    ) {
        if (prefs.garminToken.isNotBlank()) {
            progress(GarminSyncProgress(running = true, message = "Resuming Garmin session…"))
            client.resumeSession(prefs.garminToken)
            if (client.probeSession()) return
            progress(GarminSyncProgress(running = true, message = "Refreshing Garmin session…"))
            if (client.refreshSession()) {
                settings.update { it.copy(garminToken = client.sessionToken) }
                if (client.probeSession()) return
            }
            client.resumeSession("")
            settings.update { it.copy(garminToken = "") }
        }
        progress(GarminSyncProgress(running = true, message = "Signing in to Garmin…"))
        client.login(prefs.garminUsername, prefs.garminPassword)
        settings.update { it.copy(garminEnabled = true, garminToken = client.sessionToken) }
    }

    private suspend fun mergeListExtras(summary: Activity) {
        val existing = db.activities().byId(summary.id) ?: return
        if (existing.deleted) return
        val merged = existing.toModel().withListExtras(summary)
        // Restored from a folder file, it carries the parser's placeholder until the list names it.
        val named = if (merged.name == garminPlaceholderName(merged.externalId)) {
            merged.copy(name = summary.name, location = merged.location ?: summary.location)
        } else merged
        db.activities().upsert(named.toEntity())
    }

    suspend fun save(detail: ActivityDetail) {
        val existing = db.activities().byId(detail.activity.id)
        if (existing?.deleted == true) return
        db.replaceDetail(
            activity = detail.activity.copy(deleted = false).toEntity(),
            track = detail.track.map { it.toEntity() },
            laps = detail.laps.map { it.toEntity() },
            splits = detail.splits.map { it.toEntity() },
            devices = detail.devices.mapIndexed { i, d -> d.toEntity(i) },
        )
    }

    suspend fun rename(id: String, name: String) {
        val current = db.activities().byId(id) ?: return
        db.activities().upsert(current.copy(name = name))
    }

    suspend fun markDeleted(id: String) {
        db.activities().markDeleted(id)
    }

    suspend fun restore(id: String) {
        db.activities().restore(id)
    }

    suspend fun delete(id: String) {
        withContext(Dispatchers.IO) { rawStore.delete(id) }
        _rawFileChanges.update { it + 1 }
        db.tracks().deleteFor(id)
        db.laps().deleteFor(id)
        db.splits().deleteFor(id)
        db.devices().deleteFor(id)
        db.activities().delete(id)
    }
}

/** Pause between FIT downloads in Download missing FIT files, to stay under Garmin's rate limit. */
private const val FIT_DOWNLOAD_PAUSE_MILLIS = 1_000L

data class RawFilesSummary(val stored: Int, val garminMissing: Int)

/** How far apart two starts may be for [sameActivity]. */
private const val SAME_START_MILLIS = 60_000L

/**
 * Whether [a] and [b] are one activity recorded in two files: they start within a minute and
 * their durations differ by at most 10 % (at least 2 minutes). The sport is not compared: a GPX
 * file's sport is only guessed from its name.
 */
internal fun sameActivity(a: Activity, b: Activity): Boolean {
    if (kotlin.math.abs(a.startTimeMillis - b.startTimeMillis) > SAME_START_MILLIS) return false
    val longer = maxOf(a.durationSeconds, b.durationSeconds)
    return kotlin.math.abs(a.durationSeconds - b.durationSeconds) <= maxOf(120.0, longer * 0.10)
}

/** What importing one file did, and the activity it concerns (the new one, or the one already there). */
data class ImportResult(val activity: Activity, val outcome: ImportOutcome)

enum class ImportOutcome {
    ADDED,

    /** Overprint already has this activity, with its own original file. */
    ALREADY_THERE,

    /** Overprint already has this activity, which had no original file: this file became it. */
    KEPT_AS_ORIGINAL,

    /** The activity is in the trash; it stays there. */
    IN_TRASH,
}

/** What Import from folder did: files that completed an activity, new activities, and files left alone. */
data class FolderImport(val restored: Int, val added: Int, val skipped: Int, val failed: List<String>)

private enum class FolderOutcome { RESTORED, ADDED, SKIPPED }

private fun ImportOutcome.toFolderOutcome() = when (this) {
    ImportOutcome.ADDED -> FolderOutcome.ADDED
    ImportOutcome.KEPT_AS_ORIGINAL -> FolderOutcome.RESTORED
    ImportOutcome.ALREADY_THERE, ImportOutcome.IN_TRASH -> FolderOutcome.SKIPPED
}

/**
 * A freshly parsed copy of [existing], for storing over it: the parsed track, laps, splits and
 * numbers, with the stored id, source, name, location and notes.
 */
private fun ActivityDetail.keeping(existing: Activity): ActivityDetail {
    val id = existing.id
    return ActivityDetail(
        activity = activity.withListExtras(existing).copy(
            id = id,
            externalId = existing.externalId,
            source = existing.source,
            name = existing.name,
            location = existing.location ?: activity.location,
            notes = existing.notes,
        ),
        track = track.map { it.copy(activityId = id) },
        laps = laps.map { it.copy(activityId = id) },
        splits = splits.map { it.copy(activityId = id) },
        devices = devices.map { it.copy(activityId = id) },
    )
}

private fun downsample(points: List<GeoPoint>, maxPoints: Int): List<GeoPoint> {
    if (points.size <= maxPoints) return points
    val last = points.lastIndex
    val step = last.toFloat() / (maxPoints - 1)
    return List(maxPoints) { i -> points[min(last, (i * step).toInt())] }
}

private fun ActivityEntity.toModel() = sanitizeActivity(
    Activity(
        id, externalId, DataSource.valueOf(source), name, ActivityType.fromKey(type),
        startTimeMillis, location, distanceMeters, durationSeconds, movingSeconds,
        elevationGainMeters, calories, avgHeartRate, maxHeartRate, avgSpeedMps, maxSpeedMps,
        avgCadence, avgPower, maxPower, avgGrade, startLatitude, startLongitude, deviceName, hasTrack,
        minHeartRate, maxCadence, elevationLossMeters, normalizedPower, trainingStressScore,
        intensityFactor, avgTemperatureC, avgVerticalOscillationMm, avgStanceTimeMs, avgVerticalRatio,
        avgStepLengthMm, avgRespirationRate, aerobicTrainingEffect, anaerobicTrainingEffect, notes, deleted,
    ),
)

private fun Activity.toEntity() = ActivityEntity(
    id, externalId, source.name, name, type.key, startTimeMillis, location, distanceMeters,
    durationSeconds, movingSeconds, elevationGainMeters, calories, avgHeartRate, maxHeartRate,
    avgSpeedMps, maxSpeedMps, avgCadence, avgPower, maxPower, avgGrade, startLatitude, startLongitude,
    deviceName, hasTrack, minHeartRate, maxCadence, elevationLossMeters, normalizedPower,
    trainingStressScore, intensityFactor, avgTemperatureC, avgVerticalOscillationMm, avgStanceTimeMs,
    avgVerticalRatio, avgStepLengthMm, avgRespirationRate, aerobicTrainingEffect,
    anaerobicTrainingEffect, notes, deleted,
)

private fun TrackPointEntity.toModel() = TrackPoint(
    activityId, timestampMillis, elapsedSeconds, latitude, longitude, altitudeMeters,
    distanceMeters, speedMps, heartRate, cadence, power, gradePercent, temperatureC,
    verticalOscillationMm, stanceTimeMs, verticalRatio, stepLengthMm, leftRightBalancePercent,
    respirationRate, stanceTimeBalancePercent,
)

private fun TrackPoint.toEntity() = TrackPointEntity(
    activityId = activityId,
    timestampMillis = timestampMillis,
    elapsedSeconds = elapsedSeconds,
    latitude = latitude,
    longitude = longitude,
    altitudeMeters = altitudeMeters,
    distanceMeters = distanceMeters,
    speedMps = speedMps,
    heartRate = heartRate,
    cadence = cadence,
    power = power,
    gradePercent = gradePercent,
    temperatureC = temperatureC,
    verticalOscillationMm = verticalOscillationMm,
    stanceTimeMs = stanceTimeMs,
    verticalRatio = verticalRatio,
    stepLengthMm = stepLengthMm,
    leftRightBalancePercent = leftRightBalancePercent,
    respirationRate = respirationRate,
    stanceTimeBalancePercent = stanceTimeBalancePercent,
)

private fun SplitEntity.toModel(): Split? = SplitKind.fromKey(kind)?.let { k ->
    Split(
        activityId, k, startTimeMillis, durationSeconds, movingSeconds, distanceMeters, ascentMeters,
        descentMeters, avgHeartRate, maxHeartRate, avgSpeedMps, avgCadence, avgPower, avgGradePercent,
    )
}

private fun Split.toEntity() = SplitEntity(
    activityId = activityId,
    kind = kind.key,
    startTimeMillis = startTimeMillis,
    durationSeconds = durationSeconds,
    movingSeconds = movingSeconds,
    distanceMeters = distanceMeters,
    ascentMeters = ascentMeters,
    descentMeters = descentMeters,
    avgHeartRate = avgHeartRate,
    maxHeartRate = maxHeartRate,
    avgSpeedMps = avgSpeedMps,
    avgCadence = avgCadence,
    avgPower = avgPower,
    avgGradePercent = avgGradePercent,
)

private fun ActivityDeviceEntity.toModel() = ActivityDevice(
    activityId = activityId,
    name = name,
    connection = DeviceConnection.fromKey(connection),
    manufacturer = manufacturer,
    kind = kind,
    serialNumber = serialNumber,
    softwareVersion = softwareVersion,
    batteryStatus = batteryStatus,
    batteryPercent = batteryPercent,
    batteryVoltage = batteryVoltage,
)

private fun ActivityDevice.toEntity(position: Int) = ActivityDeviceEntity(
    activityId = activityId,
    position = position,
    name = name,
    connection = connection.key,
    manufacturer = manufacturer,
    kind = kind,
    serialNumber = serialNumber,
    softwareVersion = softwareVersion,
    batteryStatus = batteryStatus,
    batteryPercent = batteryPercent,
    batteryVoltage = batteryVoltage,
)

private fun LapEntity.toModel() = sanitizeLap(
    Lap(
        activityId, index, startTimeMillis, durationSeconds, distanceMeters, avgHeartRate,
        maxHeartRate, avgSpeedMps, avgCadence, avgPower, elevationGainMeters, label,
    ),
)

private fun Lap.toEntity() = LapEntity(
    activityId = activityId,
    index = index,
    startTimeMillis = startTimeMillis,
    durationSeconds = durationSeconds,
    distanceMeters = distanceMeters,
    avgHeartRate = avgHeartRate,
    maxHeartRate = maxHeartRate,
    avgSpeedMps = avgSpeedMps,
    avgCadence = avgCadence,
    avgPower = avgPower,
    elevationGainMeters = elevationGainMeters,
    label = label,
)
