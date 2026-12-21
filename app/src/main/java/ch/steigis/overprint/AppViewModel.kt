package ch.steigis.overprint

import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ch.steigis.overprint.data.backup.BackupException
import ch.steigis.overprint.data.backup.BackupManager
import ch.steigis.overprint.data.backup.StagedBackup
import ch.steigis.overprint.data.prefs.AppSettings
import ch.steigis.overprint.data.prefs.SettingsStore
import ch.steigis.overprint.data.raw.RawFormat
import ch.steigis.overprint.data.raw.SafRawFolder
import ch.steigis.overprint.data.remote.garmin.GarminSyncProgress
import ch.steigis.overprint.data.remote.garmin.HEALTH_RELOAD_POLL_DELAYS_MILLIS
import ch.steigis.overprint.data.remote.garmin.healthChartsPresent
import ch.steigis.overprint.data.remote.garmin.healthSeriesToDownload
import ch.steigis.overprint.data.repo.ActivityRepository
import ch.steigis.overprint.data.repo.FolderImport
import ch.steigis.overprint.data.repo.ImportOutcome
import ch.steigis.overprint.data.repo.ImportResult
import ch.steigis.overprint.data.repo.RawFilesSummary
import ch.steigis.overprint.domain.format.Formatters
import ch.steigis.overprint.domain.model.Activity
import ch.steigis.overprint.domain.model.ActivityDetail
import ch.steigis.overprint.domain.model.ActivityType
import ch.steigis.overprint.domain.model.DailyHealth
import ch.steigis.overprint.domain.model.DailyTraining
import ch.steigis.overprint.domain.model.DataSource
import ch.steigis.overprint.domain.model.HealthChartReload
import ch.steigis.overprint.domain.model.HealthDayStatus
import ch.steigis.overprint.domain.model.HealthReloadState
import ch.steigis.overprint.domain.model.HealthSample
import ch.steigis.overprint.domain.model.GpsTrack
import java.time.LocalDate
import java.util.Calendar

data class UiState(
    val activities: List<Activity> = emptyList(),
    val filtered: List<Activity> = emptyList(),
    val query: String = "",
    val typeFilter: ActivityType? = null,
    val yearFilter: Int? = null,
    val settings: AppSettings = AppSettings(),
    val fmt: Formatters = Formatters(true),
    val refreshing: Boolean = false,
    val garminSync: GarminSyncProgress = GarminSyncProgress(),
    val status: String? = null,
    val selected: ActivityDetail? = null,
    /** The open activity's stored original file's format, or null when none is stored. */
    val selectedRawFormat: RawFormat? = null,
    val calYear: Int = Calendar.getInstance().get(Calendar.YEAR),
    val calMonth: Int = Calendar.getInstance().get(Calendar.MONTH),
    val calDay: Int? = Calendar.getInstance().get(Calendar.DAY_OF_MONTH),
    val gpsTracks: List<GpsTrack> = emptyList(),
    val gpsTracksLoading: Boolean = false,
    val deletedActivities: List<Activity> = emptyList(),
    val dailyHealth: List<DailyHealth> = emptyList(),
    val dailyTraining: List<DailyTraining> = emptyList(),
    val healthSamples: List<HealthSample> = emptyList(),
    val healthSamplesDate: String? = null,
    val healthSeriesLoading: Boolean = false,
    val healthSummaryLoading: Boolean = false,
    val healthSummaryDate: String? = null,
    val healthDate: String? = null,
    val healthReloads: Map<String, HealthChartReload> = emptyMap(),
    /** How complete each stored health day is, by date. */
    val healthDayStatus: Map<String, HealthDayStatus> = emptyMap(),
    val healthReloadPending: String? = null,
    val healthReloadStatus: String? = null,
    val actionError: ActionError? = null,
    val backup: BackupState = BackupState(),
    val rawFiles: RawFilesState = RawFilesState(),
)

/**
 * Original activity files and the shared folder that gets a copy of each. [folderName] is null
 * when no folder is chosen; [folderAccess] is false when Android no longer lets the app in.
 */
data class RawFilesState(
    val summary: RawFilesSummary = RawFilesSummary(0, 0),
    val folderName: String? = null,
    val folderAccess: Boolean = true,
    val running: Boolean = false,
    val message: String = "",
    val problem: String? = null,
)

/** Backup export and restore. [staged] is a checked backup waiting for the person to confirm. */
data class BackupState(
    val running: Boolean = false,
    val message: String = "",
    val staged: StagedBackup? = null,
)

/** A failed action on the open activity, shown as a dialog. */
data class ActionError(val title: String, val message: String)

class AppViewModel(
    private val repo: ActivityRepository,
    private val settingsStore: SettingsStore,
    private val backups: BackupManager,
    private val syncWakeLock: SyncWakeLock = SyncWakeLock(OverprintApp.instance),
) : ViewModel() {

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state
    private var gpsLoadJob: Job? = null
    private var healthSampleJob: Job? = null
    private var healthSummaryJob: Job? = null
    private var healthReloadJob: Job? = null

    /** The job holding the Garmin sync slot (sync, history load, re-sync or FIT download). */
    private var garminJob: Job? = null
    private val seriesFetchedDates = mutableSetOf<String>()
    private val summaryFetchedDates = mutableSetOf<String>()
    private val healthSummaryMutex = Mutex()
    private var rawFolderJob: Job? = null

    init {
        viewModelScope.launch {
            runCatching { repo.removeDemoActivities() }
        }
        viewModelScope.launch {
            repo.activities.collect { acts ->
                _state.update { it.copy(activities = acts).withFilter() }
            }
        }
        viewModelScope.launch {
            repo.deletedActivities.collect { acts ->
                _state.update { it.copy(deletedActivities = acts) }
            }
        }
        viewModelScope.launch {
            settingsStore.settings.collect { s ->
                _state.update { it.copy(settings = s, fmt = Formatters(s.metric)) }
            }
        }
        viewModelScope.launch {
            // Counted from the list already in memory: a sync saving many activities costs one
            // folder listing each, no query.
            combine(repo.activities, repo.rawFileChanges) { acts, _ -> acts }.collectLatest { acts ->
                val ids = runCatching { repo.rawFileIds() }.getOrNull() ?: return@collectLatest
                val summary = RawFilesSummary(
                    stored = acts.count { it.id in ids },
                    garminMissing = acts.count { it.source == DataSource.GARMIN && it.id !in ids },
                )
                _state.update { it.copy(rawFiles = it.rawFiles.copy(summary = summary)) }
            }
        }
        viewModelScope.launch {
            repo.rawFolderProblem.collect { problem ->
                _state.update { it.copy(rawFiles = it.rawFiles.copy(problem = problem)) }
            }
        }
        viewModelScope.launch {
            var lastUri: String? = null
            settingsStore.settings.collect { s ->
                if (s.rawFolderUri == lastUri) return@collect
                lastUri = s.rawFolderUri
                val (name, access) = withContext(Dispatchers.IO) { describeFolder(s.rawFolderUri) }
                _state.update { it.copy(rawFiles = it.rawFiles.copy(folderName = name, folderAccess = access)) }
            }
        }
        viewModelScope.launch {
            repo.dailyTraining.collect { days ->
                _state.update { it.copy(dailyTraining = days) }
            }
        }
        viewModelScope.launch {
            repo.dailyHealth.collect { days ->
                _state.update { it.copy(dailyHealth = days) }
            }
        }
        viewModelScope.launch {
            repo.healthReloads.collect { reloads ->
                _state.update { it.copy(healthReloads = reloads.associateBy { row -> row.date }) }
            }
        }
        viewModelScope.launch {
            runCatching { repo.ensureHealthDayStatus() }
            repo.healthDayStatus.collect { statuses ->
                _state.update { it.copy(healthDayStatus = statuses.associateBy { row -> row.date }) }
            }
        }
    }

    fun setQuery(value: String) {
        _state.update { it.copy(query = value).withFilter() }
    }

    fun setType(type: ActivityType?) {
        _state.update { it.copy(typeFilter = type).withFilter() }
    }

    fun setYear(year: Int?) {
        _state.update { it.copy(yearFilter = year).withFilter() }
    }

    fun setMonth(year: Int, month: Int) {
        _state.update { it.copy(calYear = year, calMonth = month) }
    }

    fun setDay(day: Int) {
        _state.update { it.copy(calDay = day) }
    }

    fun setHealthDate(date: String?) {
        _state.update {
            if (it.healthDate == date) it else it.copy(healthDate = date, healthReloadStatus = null)
        }
    }

    fun ensureDailyHealth(date: String?) {
        if (date.isNullOrBlank()) {
            _state.update { it.copy(healthSummaryLoading = false, healthSummaryDate = null) }
            return
        }
        if (_state.value.dailyHealth.any { it.date == date }) {
            _state.update { it.copy(healthSummaryLoading = false, healthSummaryDate = date) }
            return
        }
        if (healthSummaryJob?.isActive == true && _state.value.healthSummaryDate == date) return
        healthSummaryJob?.cancel()
        healthSummaryJob = viewModelScope.launch { fetchDailyHealthIfMissing(date) }
    }

    fun open(activity: Activity) {
        viewModelScope.launch {
            val detail = repo.get(activity.id)
            val format = repo.rawFileFormat(activity.id)
            _state.update { it.copy(selected = detail, selectedRawFormat = format) }
        }
    }

    fun closeDetail() {
        _state.update { it.copy(selected = null) }
    }

    fun markDeleted(id: String) {
        viewModelScope.launch {
            repo.markDeleted(id)
            _state.update { it.copy(selected = null, status = "Activity removed") }
        }
    }

    /**
     * Reads the open activity's original file again (downloading it from Garmin first when it is
     * not stored); the detail refreshes when it is stored.
     */
    fun rereadActivity(id: String) {
        val local = _state.value.selectedRawFormat != null
        runGarminAction("Reading the file failed", "Reading activity file…", "Cancelled", keepAwake = !local) {
            val detail = repo.rereadActivity(id) { update -> _state.update { it.copy(garminSync = update) } }
            val format = repo.rawFileFormat(id)
            _state.update { st ->
                val open = st.selected?.activity?.id == id
                st.copy(
                    selected = if (open) detail else st.selected,
                    selectedRawFormat = if (open) format else st.selectedRawFormat,
                    status = "Read ${detail.activity.name} again",
                )
            }
        }
    }

    /** Writes the activity's original file to [target]: the stored copy, or downloaded from Garmin. */
    fun exportOriginalFile(id: String, target: Uri) {
        val app = OverprintApp.instance
        val local = _state.value.selectedRawFormat != null
        runGarminAction("Saving the file failed", "Getting the original file…", "Cancelled", keepAwake = !local, onFailure = {
            runCatching { DocumentsContract.deleteDocument(app.contentResolver, target) }
        }) {
            val raw = repo.originalFile(id) { update -> _state.update { it.copy(garminSync = update) } }
            withContext(Dispatchers.IO) {
                app.contentResolver.openOutputStream(target)?.use { it.write(raw.bytes) }
                    ?: error("Could not open the chosen file")
            }
            _state.update { st -> if (st.selected?.activity?.id == id) st.copy(selectedRawFormat = raw.format) else st }
            Toast.makeText(app, "File saved", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Settings → Original files → Choose folder: keeps access to [tree] across restarts, lets go
     * of the folder chosen before, and copies every stored file there.
     */
    fun setRawFolder(tree: Uri) {
        val app = OverprintApp.instance
        viewModelScope.launch {
            val previous = _state.value.settings.rawFolderUri
            val granted = runCatching {
                app.contentResolver.takePersistableUriPermission(tree, SafRawFolder.PERMISSION_FLAGS)
            }.isSuccess
            if (!granted) {
                _state.update { it.copy(rawFiles = it.rawFiles.copy(message = "Android did not allow access to that folder.")) }
                return@launch
            }
            if (previous.isNotBlank() && previous != tree.toString()) releaseFolder(previous)
            settingsStore.update { it.copy(rawFolderUri = tree.toString()) }
            copyRawFilesToFolder()
        }
    }

    /** Stops copying original files to the folder. The files already there stay. */
    fun clearRawFolder() {
        rawFolderJob?.cancel()
        viewModelScope.launch {
            val previous = _state.value.settings.rawFolderUri
            settingsStore.update { it.copy(rawFolderUri = "") }
            if (previous.isNotBlank()) releaseFolder(previous)
            _state.update { it.copy(rawFiles = it.rawFiles.copy(message = "", problem = null)) }
        }
    }

    /** Copies every stored original file the folder lacks into it. */
    fun copyRawFilesToFolder() {
        runFolderTask("Copying files to the folder…") { report ->
            val copied = repo.copyRawFilesToFolder(report)
            when (copied) {
                0 -> "The folder already has every original file."
                1 -> "Copied 1 file to the folder."
                else -> "Copied $copied files to the folder."
            }
        }
    }

    /** Brings original files from the folder into the app, adding activities it does not have. */
    fun importRawFilesFromFolder() {
        runFolderTask("Reading files from the folder…") { report ->
            folderImportMessage(repo.importRawFilesFromFolder(report))
        }
    }

    fun cancelRawFolderTask() {
        rawFolderJob?.cancel()
    }

    /** Settings → Download missing FIT files: fetches the FIT file of each Garmin activity without one. */
    fun downloadMissingFitFiles() {
        if (_state.value.rawFiles.running) return
        launchGarmin {
            runHealthTask(
                failureMessage = "Download failed",
                startMessage = "Looking for activities without a FIT file…",
                cancelledMessage = "Download cancelled",
            ) { report ->
                repo.downloadMissingFitFiles(report)
            }
        }
    }

    private fun runFolderTask(startMessage: String, block: suspend (report: (Int, Int) -> Unit) -> String) {
        if (_state.value.rawFiles.running || _state.value.garminSync.running) return
        _state.update { it.copy(rawFiles = it.rawFiles.copy(running = true, message = startMessage)) }
        rawFolderJob = viewModelScope.launch {
            val message = try {
                block { done, total ->
                    _state.update { it.copy(rawFiles = it.rawFiles.copy(message = "$startMessage $done / $total")) }
                }
            } catch (err: CancellationException) {
                withContext(NonCancellable) {
                    _state.update { it.copy(rawFiles = it.rawFiles.copy(running = false, message = "Cancelled")) }
                }
                throw err
            } catch (err: Exception) {
                err.message ?: "The folder could not be used"
            }
            _state.update { it.copy(rawFiles = it.rawFiles.copy(running = false, message = message)) }
        }
    }

    private fun releaseFolder(uri: String) {
        runCatching {
            OverprintApp.instance.contentResolver.releasePersistableUriPermission(uri.toUri(), SafRawFolder.PERMISSION_FLAGS)
        }
    }

    /** The chosen folder's name and whether the app may still use it; no name when none is chosen. */
    private fun describeFolder(uri: String): Pair<String?, Boolean> {
        if (uri.isBlank()) return null to true
        val app = OverprintApp.instance
        val tree = uri.toUri()
        if (!SafRawFolder.hasAccess(app, tree)) return (tree.lastPathSegment ?: uri) to false
        val name = runCatching { SafRawFolder(app, tree).displayName() }.getOrNull()
        return (name ?: tree.lastPathSegment ?: uri) to true
    }

    /**
     * Runs a Garmin request for the open activity in the shared sync slot, so a full sync can't
     * overlap. [keepAwake] false skips the wake lock and its service, for work done on the phone.
     */
    private fun runGarminAction(
        failureTitle: String,
        startMessage: String,
        cancelledMessage: String,
        keepAwake: Boolean = true,
        onFailure: suspend () -> Unit = {},
        block: suspend () -> Unit,
    ) {
        // Claim the slot before suspending, so a double tap cannot start two requests.
        if (_state.value.garminSync.running) return
        _state.update {
            it.copy(actionError = null, garminSync = GarminSyncProgress(running = true, message = startMessage))
        }
        garminJob = viewModelScope.launch {
            if (keepAwake) syncWakeLock.acquire()
            var cancelled = false
            try {
                runCatching { block() }.onFailure { err ->
                    // Clean up even when cancelled, so an export never leaves a half-written file.
                    withContext(NonCancellable + Dispatchers.IO) { onFailure() }
                    // A cancelled request can surface as another error; it is still a cancel.
                    if (err is CancellationException || !currentCoroutineContext().isActive) {
                        cancelled = true
                        currentCoroutineContext().ensureActive()
                        throw err
                    }
                    _state.update { it.copy(actionError = ActionError(failureTitle, err.message ?: failureTitle)) }
                }
            } finally {
                if (keepAwake) syncWakeLock.release()
                // The detail screen shows no progress row, so a cancel is also confirmed with a toast.
                if (cancelled) Toast.makeText(OverprintApp.instance, cancelledMessage, Toast.LENGTH_SHORT).show()
                _state.update {
                    it.copy(
                        garminSync = if (cancelled) GarminSyncProgress(message = cancelledMessage) else GarminSyncProgress(),
                        status = if (cancelled) cancelledMessage else it.status,
                    )
                }
            }
        }
    }

    /** Writes a backup of all data and settings to [target], a file the person just created. */
    fun exportBackup(target: Uri) {
        if (!claimBackupSlot("Writing backup…")) {
            runCatching { DocumentsContract.deleteDocument(OverprintApp.instance.contentResolver, target) }
            return
        }
        viewModelScope.launch {
            val app = OverprintApp.instance
            try {
                // claimBackupSlot replaced the state, so a restore staged before is gone from the
                // screen: drop its file too rather than leave a copy of a database behind.
                backups.discard()
                val manifest = withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(target)?.use { backups.export(it) }
                        ?: throw BackupException("Could not open the chosen file.")
                }
                _state.update {
                    it.copy(backup = BackupState(message = "Backup saved: ${manifest.contents.summary()}."))
                }
            } catch (e: Exception) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { DocumentsContract.deleteDocument(app.contentResolver, target) }
                }
                failBackup("Backup failed", e)
                if (e is CancellationException) throw e
            }
        }
    }

    /** Reads and checks the backup at [source]; on success the screen asks to confirm the restore. */
    fun stageRestore(source: Uri) {
        if (!claimBackupSlot("Checking backup…")) return
        viewModelScope.launch {
            try {
                val staged = withContext(Dispatchers.IO) {
                    OverprintApp.instance.contentResolver.openInputStream(source)?.use { backups.stage(it) }
                        ?: throw BackupException("Could not open the chosen file.")
                }
                _state.update { it.copy(backup = BackupState(staged = staged)) }
            } catch (e: Exception) {
                failBackup("Can't restore this backup", e)
                if (e is CancellationException) throw e
            }
        }
    }

    /** Replaces all data with the staged backup and restarts the app to load it. */
    fun confirmRestore() {
        val staged = _state.value.backup.staged ?: return
        if (_state.value.garminSync.running) {
            _state.update {
                it.copy(actionError = ActionError("Can't restore yet", "Wait for the Garmin sync to finish, then try again."))
            }
            return
        }
        _state.update { it.copy(backup = BackupState(running = true, message = "Restoring…")) }
        viewModelScope.launch {
            try {
                backups.commit(staged)
                restartApp()
            } catch (e: Exception) {
                failBackup("Restore failed", e)
                if (e is CancellationException) throw e
            }
        }
    }

    fun cancelRestore() {
        _state.update { it.copy(backup = BackupState()) }
        viewModelScope.launch { runCatching { backups.discard() } }
    }

    /** Marks a backup task as running unless a sync or another backup task holds the app. */
    private fun claimBackupSlot(message: String): Boolean {
        val current = _state.value
        if (current.backup.running) return false
        if (current.garminSync.running) {
            _state.update {
                it.copy(actionError = ActionError("Garmin sync is running", "Wait for the sync to finish, then try again."))
            }
            return false
        }
        _state.update { it.copy(backup = BackupState(running = true, message = message)) }
        return true
    }

    private fun failBackup(title: String, error: Exception) {
        val message = (error as? BackupException)?.message
            ?: error.message?.let { "Something went wrong: $it" }
            ?: title
        _state.update { it.copy(backup = BackupState(), actionError = ActionError(title, message)) }
    }

    /**
     * Starts the app again in a fresh process, where [BackupManager.onAppStart] puts the
     * restored database in place. If the relaunch fails, the restore still happens on the next start.
     */
    private fun restartApp() {
        val app = OverprintApp.instance
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)
        if (launch?.component != null) app.startActivity(Intent.makeRestartActivityTask(launch.component))
        Runtime.getRuntime().exit(0)
    }

    /** Fetches one Health day again from Garmin and replaces its totals, curves and training. */
    fun refreshHealthDay(date: String) {
        runGarminAction("Refresh failed", "Refreshing ${date}…", "Refresh cancelled") {
            repo.refreshHealthDay(date) { update -> _state.update { it.copy(garminSync = update) } }
            val samples = withContext(Dispatchers.IO) { repo.healthSamples(date) }
            _state.update { st ->
                st.copy(
                    healthSamples = if (st.healthSamplesDate == date) samples else st.healthSamples,
                    status = "Refreshed health for $date",
                )
            }
        }
    }

    fun dismissActionError() {
        _state.update { it.copy(actionError = null) }
    }

    fun restoreDeleted(id: String) {
        viewModelScope.launch { repo.restore(id) }
    }

    fun loadGpsTracks(activityIds: List<String>) {
        gpsLoadJob?.cancel()
        gpsLoadJob = viewModelScope.launch {
            if (activityIds.isEmpty()) {
                _state.update { it.copy(gpsTracks = emptyList(), gpsTracksLoading = false) }
                return@launch
            }
            _state.update { it.copy(gpsTracksLoading = true) }
            try {
                val tracks = withContext(Dispatchers.IO) { repo.gpsTracks(activityIds) }
                _state.update { it.copy(gpsTracks = tracks, gpsTracksLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(gpsTracks = emptyList(), gpsTracksLoading = false) }
            }
        }
    }

    fun refresh() {
        launchGarmin { runGarminSync() }
    }

    fun syncGarmin() {
        launchGarmin { runGarminSync() }
    }

    fun loadHealthHistory() {
        launchGarmin { runHealthHistorySync() }
    }

    /** Starts [block] in the sync slot unless something already holds it, and remembers its job for [cancelGarminSync]. */
    private fun launchGarmin(block: suspend () -> Unit) {
        // The job check covers the moment before [block] has marked the slot as running.
        if (_state.value.garminSync.running || garminJob?.isActive == true) return
        garminJob = viewModelScope.launch { block() }
    }

    /** Stops the running Garmin sync, history load or download. What was stored so far stays. */
    fun cancelGarminSync() {
        if (!_state.value.garminSync.running) return
        repo.cancelGarminSync()
        garminJob?.cancel()
    }

    fun loadHealthSamples(date: String?) {
        healthSampleJob?.cancel()
        if (date.isNullOrBlank()) {
            _state.update {
                it.copy(healthSamples = emptyList(), healthSamplesDate = null, healthSeriesLoading = false)
            }
            return
        }
        healthSampleJob = viewModelScope.launch {
            fetchDailyHealthIfMissing(date)
            val samples = withContext(Dispatchers.IO) { repo.healthSamples(date) }
            _state.update { it.copy(healthSamples = samples, healthSamplesDate = date, healthSeriesLoading = false) }
            val hasHrv = _state.value.dailyHealth.find { it.date == date }?.hrvLastNight != null
            val missingSeries = healthSeriesToDownload(emptySet(), refreshAll = false, hasHrvSummary = hasHrv)
                .any { metric -> samples.none { it.metric == metric } }
            val canFetch = missingSeries &&
                date !in seriesFetchedDates &&
                _state.value.settings.hasGarminCredentials &&
                !_state.value.garminSync.running
            if (!canFetch) return@launch
            seriesFetchedDates += date
            _state.update { it.copy(healthSeriesLoading = true) }
            try {
                withContext(Dispatchers.IO) { repo.syncHealthSeriesForDate(date) }
                val fetched = withContext(Dispatchers.IO) { repo.healthSamples(date) }
                _state.update { st ->
                    if (st.healthSamplesDate == date) {
                        st.copy(healthSamples = fetched, healthSeriesLoading = false)
                    } else {
                        st.copy(healthSeriesLoading = false)
                    }
                }
            } catch (e: CancellationException) {
                seriesFetchedDates.remove(date)
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(healthSeriesLoading = false) }
            }
        }
    }

    /**
     * Garmin's "Reload Chart" for one offloaded day: queue the reload, then keep looking for
     * the curves, because Garmin restores them in the background over the next few minutes.
     */
    fun reloadHealthCharts(date: String) {
        if (date.isBlank() || _state.value.healthReloadPending != null) return
        // Claim the slot before suspending, so a double tap cannot spend two reloads.
        _state.update {
            it.copy(healthReloadPending = date, healthReloadStatus = "Asking Garmin to reload $date…")
        }
        healthReloadJob = viewModelScope.launch {
            try {
                val row = withContext(Dispatchers.IO) { repo.requestHealthChartReload(date) }
                _state.update { it.copy(healthReloadStatus = row.message) }
                if (row.state == HealthReloadState.REQUESTED) awaitReloadedCharts(date)
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                val message = err.message ?: "Garmin chart reload failed"
                _state.update { it.copy(healthReloadStatus = message) }
            } finally {
                _state.update { it.copy(healthReloadPending = null) }
            }
        }
    }

    /** Look for the curves now, without spending another reload on Garmin's daily quota. */
    fun checkHealthCharts(date: String) {
        if (date.isBlank() || _state.value.healthReloadPending != null) return
        _state.update { it.copy(healthReloadPending = date, healthReloadStatus = null) }
        healthReloadJob = viewModelScope.launch {
            try {
                if (!fetchReloadedCharts(date)) {
                    _state.update { it.copy(healthReloadStatus = "Garmin has not sent this day's charts yet.") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                _state.update { it.copy(healthReloadStatus = err.message ?: "Could not load the charts") }
            } finally {
                _state.update { it.copy(healthReloadPending = null) }
            }
        }
    }

    private suspend fun awaitReloadedCharts(date: String) {
        HEALTH_RELOAD_POLL_DELAYS_MILLIS.forEach { wait ->
            delay(wait)
            if (fetchReloadedCharts(date)) return
        }
        _state.update {
            it.copy(healthReloadStatus = "Garmin is still working on this day. Check again in a few minutes.")
        }
    }

    /**
     * Re-asks for every metric, because a reload replaces the day. Reports whether the day's
     * own curves arrived rather than how many points landed: a day can already carry a curve
     * Garmin rebuilds from the totals while the reloaded ones are still missing.
     */
    private suspend fun fetchReloadedCharts(date: String): Boolean {
        seriesFetchedDates.remove(date)
        withContext(Dispatchers.IO) { repo.syncHealthSeriesForDate(date, force = true) }
        val samples = withContext(Dispatchers.IO) { repo.healthSamples(date) }
        val arrived = healthChartsPresent(samples.map { it.metric })
        _state.update { st ->
            val next = if (st.healthSamplesDate == date) st.copy(healthSamples = samples) else st
            if (arrived) next.copy(healthReloadStatus = "Garmin sent this day's charts.") else next
        }
        if (arrived) seriesFetchedDates += date
        return arrived
    }

    private suspend fun fetchDailyHealthIfMissing(date: String) {
        healthSummaryMutex.withLock {
            if (_state.value.dailyHealth.any { it.date == date }) {
                _state.update { it.copy(healthSummaryLoading = false, healthSummaryDate = date) }
                return
            }
            val parsed = runCatching { LocalDate.parse(date) }.getOrNull()
            val cannotDownload = parsed == null ||
                parsed.isAfter(LocalDate.now()) ||
                !_state.value.settings.hasGarminCredentials
            if (cannotDownload || date in summaryFetchedDates) {
                _state.update { it.copy(healthSummaryLoading = false, healthSummaryDate = date) }
                return
            }
            if (_state.value.garminSync.running) {
                _state.update { it.copy(healthSummaryLoading = true, healthSummaryDate = date) }
                return
            }
            _state.update { it.copy(healthSummaryLoading = true, healthSummaryDate = date) }
            try {
                val stored = withContext(Dispatchers.IO) { repo.syncDailyHealthForDate(date) }
                summaryFetchedDates += date
                if (stored == null) {
                    _state.update { st ->
                        if (st.healthSummaryDate == date) st.copy(healthSummaryLoading = false) else st
                    }
                } else {
                    _state.update { st ->
                        val days = if (st.dailyHealth.any { it.date == stored.date }) st.dailyHealth
                        else (st.dailyHealth + stored).sortedByDescending { it.date }
                        if (st.healthSummaryDate == date) {
                            st.copy(dailyHealth = days, healthSummaryLoading = false)
                        } else {
                            st.copy(dailyHealth = days)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { st ->
                    if (st.healthSummaryDate == date) st.copy(healthSummaryLoading = false) else st
                }
            }
        }
    }

    private suspend fun runGarminSync() {
        if (_state.value.garminSync.running) return
        val settings = _state.value.settings
        if (!settings.hasGarminCredentials) {
            _state.update {
                it.copy(
                    garminSync = GarminSyncProgress(
                        error = "Enter your Garmin email and password in Settings.",
                    ),
                    status = "Enter your Garmin email and password in Settings.",
                )
            }
            return
        }
        _state.update {
            it.copy(
                refreshing = true,
                status = null,
                garminSync = GarminSyncProgress(running = true, message = "Starting Garmin sync…"),
            )
        }
        syncWakeLock.acquire()
        try {
            runCatching {
                repo.syncGarmin { update ->
                    _state.update { it.copy(garminSync = update, status = update.message) }
                }
            }.onFailure { err ->
                if (err is CancellationException || !currentCoroutineContext().isActive) {
                    _state.update { it.copy(garminSync = GarminSyncProgress(message = "Sync cancelled"), status = "Sync cancelled") }
                    currentCoroutineContext().ensureActive()
                    throw err
                }
                val message = err.message ?: "Garmin sync failed"
                _state.update {
                    it.copy(
                        garminSync = it.garminSync.copy(running = false, error = message),
                        status = message,
                    )
                }
            }
        } finally {
            syncWakeLock.release()
            _state.update { it.copy(refreshing = false, garminSync = it.garminSync.copy(running = false)) }
        }
    }

    /** Settings → Refresh incomplete days: fetches every earlier Health day that may have more at Garmin. */
    fun refreshIncompleteHealthDays() {
        launchGarmin {
            runHealthTask(
                failureMessage = "Refresh failed",
                startMessage = "Checking incomplete days…",
                cancelledMessage = "Refresh cancelled",
            ) { report ->
                repo.refreshIncompleteHealthDays(report)
            }
            // The open day may be one of those fetched again.
            _state.value.healthSamplesDate?.let { date ->
                val samples = withContext(Dispatchers.IO) { repo.healthSamples(date) }
                _state.update { st -> if (st.healthSamplesDate == date) st.copy(healthSamples = samples) else st }
            }
        }
    }

    private suspend fun runHealthHistorySync() {
        runHealthTask(
            failureMessage = "Health history failed",
            startMessage = "Loading older health…",
            cancelledMessage = "Loading cancelled",
        ) { report ->
            repo.syncHealthHistory(report)
        }
    }

    /**
     * Runs a long Health task from Garmin in the sync slot, with its progress in the sync bar, the
     * CPU kept awake, and a cancel or a failure reported there. The messages come in the same
     * order as [runGarminAction]'s: failure, start, cancelled.
     */
    private suspend fun runHealthTask(
        failureMessage: String,
        startMessage: String,
        cancelledMessage: String,
        block: suspend (report: (GarminSyncProgress) -> Unit) -> Unit,
    ) {
        if (_state.value.garminSync.running) return
        val settings = _state.value.settings
        if (!settings.hasGarminCredentials) {
            _state.update {
                it.copy(
                    garminSync = GarminSyncProgress(
                        error = "Enter your Garmin email and password in Settings.",
                    ),
                    status = "Enter your Garmin email and password in Settings.",
                )
            }
            return
        }
        _state.update {
            it.copy(
                status = null,
                garminSync = GarminSyncProgress(running = true, message = startMessage),
            )
        }
        syncWakeLock.acquire()
        try {
            runCatching {
                block { update -> _state.update { it.copy(garminSync = update, status = update.message) } }
            }.onFailure { err ->
                if (err is CancellationException || !currentCoroutineContext().isActive) {
                    _state.update { it.copy(garminSync = GarminSyncProgress(message = cancelledMessage), status = cancelledMessage) }
                    currentCoroutineContext().ensureActive()
                    throw err
                }
                val message = err.message ?: failureMessage
                _state.update {
                    it.copy(
                        garminSync = it.garminSync.copy(running = false, error = message),
                        status = message,
                    )
                }
            }
        } finally {
            syncWakeLock.release()
            _state.update { it.copy(garminSync = it.garminSync.copy(running = false)) }
        }
    }

    fun importFile(bytes: ByteArray, name: String) {
        viewModelScope.launch {
            runCatching {
                val result = repo.importFile(bytes, name)
                _state.update { it.copy(status = importMessage(result)) }
            }.onFailure { err -> _state.update { it.copy(status = "Import failed: ${err.message}") } }
        }
    }

    fun setMetric(metric: Boolean) {
        viewModelScope.launch { settingsStore.update { it.copy(metric = metric) } }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { settingsStore.update { it.copy(themeMode = mode) } }
    }

    fun setGarminUsername(value: String) {
        val trimmed = value.trim()
        viewModelScope.launch {
            settingsStore.update { current ->
                if (current.garminUsername == trimmed) current
                else current.copy(
                    garminUsername = trimmed,
                    garminEnabled = trimmed.isNotBlank() && current.garminPassword.isNotBlank(),
                    garminToken = "",
                )
            }
        }
    }

    fun setGarminPassword(value: String) {
        viewModelScope.launch {
            settingsStore.update { current ->
                if (current.garminPassword == value) current
                else current.copy(
                    garminPassword = value,
                    garminEnabled = current.garminUsername.isNotBlank() && value.isNotBlank(),
                    garminToken = "",
                )
            }
        }
    }

    fun saveGarminAndSync(username: String, password: String) {
        launchGarmin {
            val trimmed = username.trim()
            settingsStore.update { current ->
                current.copy(
                    garminUsername = trimmed,
                    garminPassword = password,
                    garminEnabled = trimmed.isNotBlank() && password.isNotBlank(),
                    garminToken = if (trimmed != current.garminUsername || password != current.garminPassword) {
                        ""
                    } else current.garminToken,
                )
            }
            runGarminSync()
        }
    }

    fun clearGarminCredentials() {
        viewModelScope.launch {
            settingsStore.clearGarminCredentials()
            _state.update {
                it.copy(garminSync = GarminSyncProgress(), status = "Garmin credentials cleared")
            }
        }
    }

    fun setMaxHr(raw: String) {
        val v = raw.toDoubleOrNull() ?: return
        viewModelScope.launch { settingsStore.update { it.copy(maxHeartRate = v) } }
    }

    fun setFtp(raw: String) {
        val v = raw.toDoubleOrNull() ?: return
        viewModelScope.launch { settingsStore.update { it.copy(ftpWatts = v) } }
    }

    private fun importMessage(result: ImportResult): String {
        val act = result.activity
        val what = "${act.name} (${_state.value.fmt.date(act.startTimeMillis)})"
        return when (result.outcome) {
            ImportOutcome.ADDED -> "Imported ${act.name}"
            ImportOutcome.ALREADY_THERE -> "Already there: $what. Nothing imported."
            ImportOutcome.KEPT_AS_ORIGINAL -> "Already there: $what. Kept this file as its original."
            ImportOutcome.IN_TRASH -> "$what is in the trash. Restore it in Settings to see it again."
        }
    }

    private fun folderImportMessage(result: FolderImport): String {
        val parts = buildList {
            if (result.added > 0) add("added ${result.added} ${if (result.added == 1) "activity" else "activities"}")
            if (result.restored > 0) add("stored ${result.restored} original ${if (result.restored == 1) "file" else "files"}")
            if (result.skipped > 0) add("${result.skipped} already up to date")
            if (result.failed.isNotEmpty()) add("${result.failed.size} could not be read (${result.failed.first()})")
        }
        return if (parts.isEmpty()) "The folder has no activity files." else "From the folder: ${parts.joinToString(", ")}."
    }

    private fun UiState.withFilter(): UiState {
        val filtered = activities.filter { a ->
            (typeFilter == null || a.type == typeFilter) &&
                (yearFilter == null || activityYear(a.startTimeMillis) == yearFilter) &&
                (query.isBlank() ||
                    a.name.contains(query, true) ||
                    a.location.orEmpty().contains(query, true) ||
                    a.type.displayName.contains(query, true))
        }
        return copy(filtered = filtered)
    }

    override fun onCleared() {
        syncWakeLock.release()
        super.onCleared()
    }

    companion object {
        fun factory(): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val app = OverprintApp.instance
                return AppViewModel(app.repository, app.settings, app.backups) as T
            }
        }

        private fun activityYear(millis: Long): Int {
            val cal = Calendar.getInstance()
            cal.timeInMillis = millis
            return cal.get(Calendar.YEAR)
        }
    }
}
