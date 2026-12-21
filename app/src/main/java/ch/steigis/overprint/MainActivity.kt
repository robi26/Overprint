package ch.steigis.overprint

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import ch.steigis.overprint.data.backup.BackupFormat
import ch.steigis.overprint.data.backup.StagedBackup
import ch.steigis.overprint.data.raw.RawFormat
import ch.steigis.overprint.data.remote.garmin.healthDaysGarminCutShort
import ch.steigis.overprint.data.remote.garmin.incompleteHealthDays
import ch.steigis.overprint.domain.model.DataSource
import ch.steigis.overprint.domain.model.MapMetric
import ch.steigis.overprint.domain.model.defaultMapMetric
import ch.steigis.overprint.ui.activities.ActivitiesScreen
import ch.steigis.overprint.ui.calendar.CalendarScreen
import ch.steigis.overprint.ui.detail.ActivityDetailScreen
import ch.steigis.overprint.ui.detail.ActivityMapScreen
import ch.steigis.overprint.ui.health.HealthScreen
import ch.steigis.overprint.ui.heatmap.HeatmapScreen
import ch.steigis.overprint.ui.more.MoreScreen
import ch.steigis.overprint.ui.settings.SettingsScreen
import ch.steigis.overprint.ui.stats.StatsScreen
import ch.steigis.overprint.ui.theme.OverprintTheme
import ch.steigis.overprint.ui.theme.DarkWindowArgb
import ch.steigis.overprint.ui.theme.LightWindowArgb
import ch.steigis.overprint.ui.theme.resolvedDarkTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels { AppViewModel.factory() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(DarkWindowArgb))
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            val dark = state.settings.resolvedDarkTheme(isSystemInDarkTheme())
            SideEffect {
                window.setBackgroundDrawable(ColorDrawable(if (dark) DarkWindowArgb else LightWindowArgb))
            }
            OverprintTheme(darkTheme = dark) {
                OverprintNav(viewModel) { bytes, name -> viewModel.importFile(bytes, name) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OverprintNav(
    viewModel: AppViewModel,
    onImportBytes: (ByteArray, String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route ?: "activities"
    val openDetail = state.selected
    // The metric a map colours the track by: one choice for the card on the overview and for the
    // full-screen map, starting at the first metric the activity's GPS points actually carry.
    var mapMetric by rememberSaveable(openDetail?.activity?.id) {
        mutableStateOf(openDetail?.track.orEmpty().defaultMapMetric())
    }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // The name the file manager shows: the URI's last segment depends on which root the
        // file was picked from (for example "msf:31" from Downloads).
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: uri.lastPathSegment?.substringAfterLast('/') ?: "activity.fit"
        context.contentResolver.openInputStream(uri)?.use { stream ->
            onImportBytes(stream.readBytes(), name)
        }
    }

    val titles = mapOf(
        "activities" to "Activities",
        "calendar" to "Calendar",
        "stats" to "Activity statistics",
        "more" to "More",
        "health" to "Health",
        "heatmap" to "Heatmap",
        "settings" to "Settings",
        "detail" to (state.selected?.activity?.name ?: "Activity"),
    )
    val moreRoutes = setOf("more", "heatmap", "settings")
    val showBack = route == "detail" || route == "heatmap" || route == "settings"
    var confirmDelete by remember { mutableStateOf(false) }
    var detailMenu by remember { mutableStateOf(false) }
    var fitExportId by rememberSaveable { mutableStateOf<String?>(null) }
    val fitSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val id = fitExportId
        fitExportId = null
        if (uri != null && id != null) viewModel.exportOriginalFile(id, uri)
    }
    val rawFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.setRawFolder(uri)
    }
    val backupSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupFormat.MIME_TYPE)) { uri ->
        if (uri != null) viewModel.exportBackup(uri)
    }
    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.stageRestore(uri)
    }
    KeepAwakeWhileSyncing(state.garminSync.running)

    Scaffold(
        topBar = {
            // The map screen is full screen: no app bar, its overlay carries the back button.
            if (route != "map") {
                TopAppBar(
                    title = {
                        if (route == "health") {
                            val oldest = state.dailyHealth.minOfOrNull { it.date }
                            Column {
                                Text("Health")
                                Text(
                                    if (oldest != null) "Since ${formatHealthSince(oldest)}" else "Not synced yet",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            Text(titles[route] ?: "Overprint")
                        }
                    },
                    navigationIcon = {
                        if (showBack) {
                            IconButton(onClick = {
                                if (route == "detail") viewModel.closeDetail()
                                nav.popBackStack()
                            }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                            }
                        }
                    },
                    actions = {
                        if (route == "activities") {
                            IconButton(
                                onClick = viewModel::refresh,
                                enabled = !state.garminSync.running,
                            ) {
                                if (state.garminSync.running) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh from Garmin")
                                }
                            }
                        }
                        if (route == "health") {
                            TextButton(
                                onClick = viewModel::loadHealthHistory,
                                enabled = state.settings.hasGarminCredentials && !state.garminSync.running,
                            ) {
                                if (state.garminSync.running) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Load 90 days")
                                }
                            }
                        }
                        val selected = state.selected?.activity
                        if (route == "detail" && selected != null) {
                            val fromGarmin = selected.source == DataSource.GARMIN
                            if (state.garminSync.running) {
                                CircularProgressIndicator(
                                    modifier = Modifier.padding(horizontal = 8.dp).size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                            Box {
                                IconButton(onClick = { detailMenu = true }) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = "More actions")
                                }
                                DropdownMenu(expanded = detailMenu, onDismissRequest = { detailMenu = false }) {
                                    // With the original file stored, both work without Garmin.
                                    val rawFormat = state.selectedRawFormat
                                    if (rawFormat != null || fromGarmin) {
                                        DropdownMenuItem(
                                            text = { Text(if (rawFormat != null) "Read file again" else "Re-sync from Garmin") },
                                            leadingIcon = { Icon(Icons.Outlined.Sync, contentDescription = null) },
                                            enabled = !state.garminSync.running,
                                            onClick = {
                                                detailMenu = false
                                                viewModel.rereadActivity(selected.id)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(if (rawFormat != null) "Save original file" else "Download FIT file") },
                                            leadingIcon = { Icon(Icons.Outlined.FileDownload, contentDescription = null) },
                                            enabled = !state.garminSync.running,
                                            onClick = {
                                                detailMenu = false
                                                fitExportId = selected.id
                                                fitSaver.launch(originalFileName(selected, rawFormat ?: RawFormat.FIT))
                                            },
                                        )
                                    }
                                    if (state.garminSync.running) {
                                        DropdownMenuItem(
                                            text = { Text("Cancel Garmin download") },
                                            leadingIcon = { Icon(Icons.Outlined.Close, contentDescription = null) },
                                            onClick = {
                                                detailMenu = false
                                                viewModel.cancelGarminSync()
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Delete activity") },
                                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                                        onClick = {
                                            detailMenu = false
                                            confirmDelete = true
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (route != "detail" && route != "map") {
                NavigationBar {
                    NavigationBarItem(
                        selected = route == "activities",
                        onClick = { nav.navigate("activities") { launchSingleTop = true } },
                        icon = { Icon(Icons.AutoMirrored.Outlined.List, contentDescription = null) },
                        label = { Text("Activities") },
                    )
                    NavigationBarItem(
                        selected = route == "calendar",
                        onClick = { nav.navigate("calendar") { launchSingleTop = true } },
                        icon = { Icon(Icons.Outlined.CalendarMonth, contentDescription = null) },
                        label = { Text("Calendar") },
                    )
                    NavigationBarItem(
                        selected = route == "health",
                        onClick = { nav.navigate("health") { launchSingleTop = true } },
                        icon = { Icon(Icons.Outlined.Favorite, contentDescription = null) },
                        label = { Text("Health") },
                    )
                    NavigationBarItem(
                        selected = route == "stats",
                        onClick = { nav.navigate("stats") { launchSingleTop = true } },
                        icon = { Icon(Icons.Outlined.Insights, contentDescription = null) },
                        label = { Text("Stats") },
                    )
                    NavigationBarItem(
                        selected = route in moreRoutes,
                        onClick = { nav.navigate("more") { launchSingleTop = true } },
                        icon = { Icon(Icons.Outlined.MoreHoriz, contentDescription = null) },
                        label = { Text("More") },
                    )
                }
            }
        },
    ) { padding ->
        state.actionError?.let { error ->
            AlertDialog(
                onDismissRequest = viewModel::dismissActionError,
                title = { Text(error.title) },
                text = { Text(error.message) },
                confirmButton = {
                    TextButton(onClick = viewModel::dismissActionError) { Text("OK") }
                },
            )
        }
        state.backup.staged?.let { staged ->
            AlertDialog(
                onDismissRequest = viewModel::cancelRestore,
                title = { Text("Replace all data?") },
                text = { Text(restoreSummary(staged)) },
                confirmButton = {
                    TextButton(onClick = viewModel::confirmRestore) { Text("Replace and restart") }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::cancelRestore) { Text("Cancel") }
                },
            )
        }
        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("Delete activity?") },
                text = {
                    Text("It will disappear from lists, stats, and maps. Garmin sync will not bring it back. You can restore it in Settings.")
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            state.selected?.activity?.id?.let(viewModel::markDeleted)
                            confirmDelete = false
                            nav.popBackStack()
                        },
                    ) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
                },
            )
        }
        NavHost(nav, startDestination = "activities", modifier = Modifier.padding(padding)) {
            composable("activities") {
                ActivitiesScreen(
                    allActivities = state.activities,
                    activities = state.filtered,
                    query = state.query,
                    typeFilter = state.typeFilter,
                    yearFilter = state.yearFilter,
                    garminSync = state.garminSync,
                    fmt = state.fmt,
                    onQuery = viewModel::setQuery,
                    onType = viewModel::setType,
                    onYear = viewModel::setYear,
                    onOpen = {
                        viewModel.open(it)
                        nav.navigate("detail")
                    },
                    onCancelSync = viewModel::cancelGarminSync,
                )
            }
            composable("calendar") {
                CalendarScreen(
                    activities = state.activities,
                    dailyHealth = state.dailyHealth,
                    year = state.calYear,
                    month = state.calMonth,
                    selectedDay = state.calDay,
                    fmt = state.fmt,
                    healthLoading = state.healthSummaryLoading,
                    healthLoadingDate = state.healthSummaryDate,
                    syncRunning = state.garminSync.running,
                    onMonthChange = viewModel::setMonth,
                    onSelectDay = viewModel::setDay,
                    onOpen = {
                        viewModel.open(it)
                        nav.navigate("detail")
                    },
                    onOpenHealth = { iso ->
                        viewModel.setHealthDate(iso)
                        nav.navigate("health")
                    },
                    onEnsureHealth = viewModel::ensureDailyHealth,
                )
            }
            composable("stats") {
                StatsScreen(state.activities, state.fmt)
            }
            composable("more") {
                MoreScreen(
                    onHeatmap = { nav.navigate("heatmap") },
                    onSettings = { nav.navigate("settings") },
                )
            }
            composable("health") {
                HealthScreen(
                    days = state.dailyHealth,
                    training = state.dailyTraining,
                    samples = state.healthSamples,
                    samplesDate = state.healthSamplesDate,
                    seriesLoading = state.healthSeriesLoading,
                    summaryLoading = state.healthSummaryLoading,
                    healthDate = state.healthDate,
                    garminSync = state.garminSync,
                    reloads = state.healthReloads,
                    reloadPending = state.healthReloadPending,
                    reloadStatus = state.healthReloadStatus,
                    canReload = state.settings.hasGarminCredentials,
                    fmt = state.fmt,
                    onLoadSamples = viewModel::loadHealthSamples,
                    onHealthDate = viewModel::setHealthDate,
                    onReloadCharts = viewModel::reloadHealthCharts,
                    onCheckCharts = viewModel::checkHealthCharts,
                    onCancelSync = viewModel::cancelGarminSync,
                    dayStatus = state.healthDayStatus,
                    onRefreshDay = viewModel::refreshHealthDay,
                )
            }
            composable("heatmap") {
                HeatmapScreen(
                    activities = state.activities,
                    tracks = state.gpsTracks,
                    loading = state.gpsTracksLoading,
                    fmt = state.fmt,
                    onLoadTracks = viewModel::loadGpsTracks,
                    onOpen = {
                        viewModel.open(it)
                        nav.navigate("detail")
                    },
                )
            }
            composable("settings") {
                SettingsScreen(
                    settings = state.settings,
                    status = state.status,
                    garminSync = state.garminSync,
                    onMetric = viewModel::setMetric,
                    onThemeMode = viewModel::setThemeMode,
                    onGarminUsername = viewModel::setGarminUsername,
                    onGarminPassword = viewModel::setGarminPassword,
                    onImport = { picker.launch(arrayOf("*/*")) },
                    onSyncGarmin = viewModel::saveGarminAndSync,
                    onCancelSync = viewModel::cancelGarminSync,
                    onClearGarmin = viewModel::clearGarminCredentials,
                    onMaxHr = viewModel::setMaxHr,
                    onFtp = viewModel::setFtp,
                    deletedActivities = state.deletedActivities,
                    onRestore = viewModel::restoreDeleted,
                    backup = state.backup,
                    onExportBackup = { backupSaver.launch(BackupFormat.fileName(LocalDate.now())) },
                    onRestoreBackup = { backupPicker.launch(BackupFormat.OPEN_MIME_TYPES) },
                    incompleteHealthDays = remember(state.healthDayStatus) {
                        incompleteHealthDays(state.healthDayStatus.values, LocalDate.now()).size
                    },
                    garminCutShortDays = remember(state.healthDayStatus) {
                        healthDaysGarminCutShort(state.healthDayStatus.values, LocalDate.now()).size
                    },
                    onRefreshIncompleteHealth = viewModel::refreshIncompleteHealthDays,
                    rawFiles = state.rawFiles,
                    onChooseRawFolder = { rawFolderPicker.launch(null) },
                    onClearRawFolder = viewModel::clearRawFolder,
                    onCopyRawFiles = viewModel::copyRawFilesToFolder,
                    onImportRawFiles = viewModel::importRawFilesFromFolder,
                    onCancelRawTask = viewModel::cancelRawFolderTask,
                    onDownloadMissingFit = viewModel::downloadMissingFitFiles,
                )
            }
            composable("detail") {
                ActivityDetailScreen(
                    detail = state.selected,
                    fmt = state.fmt,
                    maxHr = state.settings.maxHeartRate,
                    ftp = state.settings.ftpWatts,
                    mapMetric = mapMetric,
                    onMapMetric = { mapMetric = it },
                    onOpenMap = { nav.navigate("map") { launchSingleTop = true } },
                )
            }
            composable("map") {
                ActivityMapScreen(
                    title = state.selected?.activity?.name.orEmpty(),
                    track = state.selected?.track.orEmpty(),
                    metric = mapMetric,
                    onMetric = { mapMetric = it },
                    onBack = { nav.popBackStack() },
                )
            }
        }
    }
}

private val healthSinceFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())

private fun formatHealthSince(iso: String): String =
    runCatching { LocalDate.parse(iso).format(healthSinceFmt) }.getOrDefault(iso)

@Composable
private fun KeepAwakeWhileSyncing(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        val window = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()
            ?.window
        val previousKeepOn = view.keepScreenOn
        if (enabled) {
            view.keepScreenOn = true
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            view.keepScreenOn = previousKeepOn
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

/** "Morning Run 2026-09-28.fit", without characters file systems reject. */
private fun originalFileName(activity: ch.steigis.overprint.domain.model.Activity, format: RawFormat): String {
    val date = java.time.Instant.ofEpochMilli(activity.startTimeMillis)
        .atZone(java.time.ZoneId.systemDefault())
        .toLocalDate()
    val name = activity.name.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifEmpty { "Activity" }
    return "$name $date.${format.extension}"
}

/** What a restore brings in and what it replaces, for the confirm dialog. */
private fun restoreSummary(staged: StagedBackup): String {
    val made = runCatching {
        java.time.Instant.parse(staged.manifest.createdAt)
            .atZone(java.time.ZoneId.systemDefault())
            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
    }.getOrDefault(staged.manifest.createdAt)
    return "The backup from $made has ${staged.contents.summary()}.\n\n" +
        "Everything Overprint has on this phone now is replaced. Your Garmin login stays. " +
        "Overprint restarts to load the backup."
}
