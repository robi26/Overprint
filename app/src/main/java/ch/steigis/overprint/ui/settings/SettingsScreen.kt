package ch.steigis.overprint.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ch.steigis.overprint.BackupState
import ch.steigis.overprint.RawFilesState
import ch.steigis.overprint.data.prefs.AppSettings
import ch.steigis.overprint.data.remote.garmin.GarminSyncProgress
import ch.steigis.overprint.domain.model.Activity

@Composable
fun SettingsScreen(
    settings: AppSettings,
    status: String?,
    garminSync: GarminSyncProgress,
    onMetric: (Boolean) -> Unit,
    onThemeMode: (String) -> Unit,
    onGarminUsername: (String) -> Unit,
    onGarminPassword: (String) -> Unit,
    onImport: () -> Unit,
    onSyncGarmin: (String, String) -> Unit,
    onCancelSync: () -> Unit,
    onClearGarmin: () -> Unit,
    onMaxHr: (String) -> Unit,
    onFtp: (String) -> Unit,
    deletedActivities: List<Activity> = emptyList(),
    onRestore: (String) -> Unit = {},
    backup: BackupState = BackupState(),
    onExportBackup: () -> Unit = {},
    onRestoreBackup: () -> Unit = {},
    incompleteHealthDays: Int = 0,
    garminCutShortDays: Int = 0,
    onRefreshIncompleteHealth: () -> Unit = {},
    rawFiles: RawFilesState = RawFilesState(),
    onChooseRawFolder: () -> Unit = {},
    onClearRawFolder: () -> Unit = {},
    onCopyRawFiles: () -> Unit = {},
    onImportRawFiles: () -> Unit = {},
    onCancelRawTask: () -> Unit = {},
    onDownloadMissingFit: () -> Unit = {},
) {
    var username by remember { mutableStateOf(settings.garminUsername) }
    var password by remember { mutableStateOf(settings.garminPassword) }
    var emailFocused by remember { mutableStateOf(false) }
    var passwordFocused by remember { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val latestUser = rememberUpdatedState(username)
    val latestPass = rememberUpdatedState(password)
    LaunchedEffect(settings.garminUsername) {
        if (!emailFocused) username = settings.garminUsername
    }
    LaunchedEffect(settings.garminPassword) {
        if (!passwordFocused) password = settings.garminPassword
    }
    DisposableEffect(Unit) {
        onDispose {
            onGarminUsername(latestUser.value)
            onGarminPassword(latestPass.value)
        }
    }
    val canSync = username.isNotBlank() && password.isNotBlank() && !garminSync.running
    val hasStoredGarmin = settings.garminUsername.isNotBlank() ||
        settings.garminPassword.isNotBlank() ||
        settings.garminToken.isNotBlank() ||
        username.isNotBlank() ||
        password.isNotBlank()
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Metric units", fontWeight = FontWeight.SemiBold)
                Text("km, pace /km, metres")
            }
            Switch(checked = settings.metric, onCheckedChange = onMetric)
        }

        Text("Appearance", style = MaterialTheme.typography.titleMedium)
        Text("Charts and screens follow this choice. System matches your phone setting.")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = settings.themeMode == AppSettings.THEME_SYSTEM,
                onClick = { onThemeMode(AppSettings.THEME_SYSTEM) },
                label = { Text("System") },
            )
            FilterChip(
                selected = settings.themeMode == AppSettings.THEME_LIGHT,
                onClick = { onThemeMode(AppSettings.THEME_LIGHT) },
                label = { Text("Light") },
            )
            FilterChip(
                selected = settings.themeMode == AppSettings.THEME_DARK,
                onClick = { onThemeMode(AppSettings.THEME_DARK) },
                label = { Text("Dark") },
            )
        }

        Text("Garmin Connect", style = MaterialTheme.typography.titleMedium)
        Text("Sign in with your Garmin email and password. Overprint downloads your activities from Garmin Connect.")
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Garmin email") },
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentType = ContentType.EmailAddress + ContentType.Username }
                .onFocusChanged { focus ->
                    emailFocused = focus.isFocused
                    if (!focus.isFocused) onGarminUsername(username)
                },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
            keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Garmin password") },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(passwordFocus)
                .semantics { contentType = ContentType.Password }
                .onFocusChanged { focus ->
                    passwordFocused = focus.isFocused
                    if (!focus.isFocused) onGarminPassword(password)
                },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    onGarminPassword(password)
                    focusManager.clearFocus()
                },
            ),
        )
        Button(
            onClick = { onSyncGarmin(username, password) },
            enabled = canSync,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (garminSync.running) "Syncing from Garmin…" else "Refresh from Garmin")
        }
        GarminSyncStatus(garminSync, onCancel = onCancelSync)
        if (hasStoredGarmin) {
            OutlinedButton(
                onClick = {
                    username = ""
                    password = ""
                    onClearGarmin()
                },
                enabled = !garminSync.running,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Forget Garmin credentials")
            }
        }
        if (settings.hasGarminCredentials) {
            Text("Health days", style = MaterialTheme.typography.titleMedium)
            Text(healthDaysSummary(incompleteHealthDays, garminCutShortDays))
            OutlinedButton(
                onClick = onRefreshIncompleteHealth,
                enabled = incompleteHealthDays > 0 && !garminSync.running && !backup.running,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Refresh incomplete days")
            }
        }
        OriginalFilesSection(
            rawFiles = rawFiles,
            canDownload = settings.hasGarminCredentials,
            busy = garminSync.running || backup.running,
            onChooseFolder = onChooseRawFolder,
            onClearFolder = onClearRawFolder,
            onCopy = onCopyRawFiles,
            onImport = onImportRawFiles,
            onCancel = onCancelRawTask,
            onDownloadMissing = onDownloadMissingFit,
        )
        Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("Import FIT / GPX / TCX") }

        Text("Backup", style = MaterialTheme.typography.titleMedium)
        Text(
            "Save all activities, health data and settings to one file, or restore them from one. " +
                "Your Garmin login is not included and stays as it is on a restore.",
        )
        val backupIdle = !backup.running && !garminSync.running
        Button(onClick = onExportBackup, enabled = backupIdle, modifier = Modifier.fillMaxWidth()) {
            Text("Export backup")
        }
        OutlinedButton(onClick = onRestoreBackup, enabled = backupIdle, modifier = Modifier.fillMaxWidth()) {
            Text("Restore from backup")
        }
        if (backup.running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (backup.message.isNotBlank()) {
            Text(
                backup.message,
                color = if (backup.running) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
            )
        }

        if (deletedActivities.isNotEmpty()) {
            Text("Deleted activities", style = MaterialTheme.typography.titleMedium)
            Text("Hidden from lists, stats, and Garmin refresh. Restore to show them again.")
            deletedActivities.forEach { act ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(act.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            act.type.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { onRestore(act.id) }) { Text("Restore") }
                }
            }
        }

        Text("Training zones", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            settings.maxHeartRate.toInt().toString(),
            onMaxHr,
            label = { Text("Max heart rate") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            settings.ftpWatts.toInt().toString(),
            onFtp,
            label = { Text("FTP (watts)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        if (!status.isNullOrBlank() && status != garminSync.message && status != garminSync.error) {
            Text(status, color = MaterialTheme.colorScheme.primary)
        }

        Text("About", style = MaterialTheme.typography.titleMedium)
        Text("Overprint shows activities you import or download from Garmin Connect. It does not record workouts. Not affiliated with Garmin.")
    }
}

/**
 * Settings → Original files: how many original activity files are stored, the shared folder that
 * gets a plain copy of each, and the actions that fill the store or the folder.
 */
@Composable
private fun OriginalFilesSection(
    rawFiles: RawFilesState,
    canDownload: Boolean,
    busy: Boolean,
    onChooseFolder: () -> Unit,
    onClearFolder: () -> Unit,
    onCopy: () -> Unit,
    onImport: () -> Unit,
    onCancel: () -> Unit,
    onDownloadMissing: () -> Unit,
) {
    val idle = !busy && !rawFiles.running
    val folderUsable = rawFiles.folderName != null && rawFiles.folderAccess
    Text("Original files", style = MaterialTheme.typography.titleMedium)
    Text(originalFilesSummary(rawFiles.summary.stored, if (canDownload) rawFiles.summary.garminMissing else 0))
    Text(
        "Choose a folder, for example one Syncthing shares, and Overprint puts a plain copy of " +
            "each file there (.fit, .gpx or .tcx). Import from folder brings them back, for " +
            "example on a new phone. The files are not part of the backup.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(rawFiles.folderName?.let { "Folder: $it" } ?: "No folder chosen", fontWeight = FontWeight.SemiBold)
            if (rawFiles.folderName != null && !rawFiles.folderAccess) {
                Text(
                    "Overprint can no longer open this folder. Choose it again.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (rawFiles.folderName != null) {
            TextButton(onClick = onClearFolder, enabled = idle) { Text("Stop copying") }
        }
    }
    OutlinedButton(onClick = onChooseFolder, enabled = idle, modifier = Modifier.fillMaxWidth()) {
        Text(if (rawFiles.folderName == null) "Choose folder" else "Change folder")
    }
    if (folderUsable) {
        OutlinedButton(onClick = onCopy, enabled = idle, modifier = Modifier.fillMaxWidth()) {
            Text("Copy missing files to folder")
        }
        OutlinedButton(onClick = onImport, enabled = idle, modifier = Modifier.fillMaxWidth()) {
            Text("Import from folder")
        }
    }
    if (canDownload && rawFiles.summary.garminMissing > 0) {
        OutlinedButton(onClick = onDownloadMissing, enabled = idle, modifier = Modifier.fillMaxWidth()) {
            Text("Download missing FIT files")
        }
    }
    if (rawFiles.running) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(modifier = Modifier.weight(1f))
            TextButton(onClick = onCancel, modifier = Modifier.padding(start = 8.dp)) { Text("Cancel") }
        }
    }
    if (rawFiles.message.isNotBlank()) {
        Text(
            rawFiles.message,
            color = if (rawFiles.running) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
        )
    }
    rawFiles.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

/** The Original files section's first line: [stored] files kept, [garminMissing] Garmin activities without one. */
internal fun originalFilesSummary(stored: Int, garminMissing: Int): String {
    val kept = when (stored) {
        0 -> "No original activity file is stored yet."
        1 -> "Overprint keeps the original file of 1 activity."
        else -> "Overprint keeps the original files of $stored activities."
    }
    val missing = when (garminMissing) {
        0 -> null
        1 -> "1 Garmin activity has none yet."
        else -> "$garminMissing Garmin activities have none yet."
    }
    return listOfNotNull(kept, missing).joinToString(" ")
}

@Composable
fun GarminSyncStatus(
    progress: GarminSyncProgress,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
) {
    val hasContent = progress.running || progress.message.isNotBlank() ||
        !progress.error.isNullOrBlank() || progress.warnings.isNotEmpty()
    if (!hasContent) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (progress.running) {
            val fraction = progress.fraction
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (fraction != null) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "${progress.current} / ${progress.total}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                if (onCancel != null) {
                    TextButton(onClick = onCancel, modifier = Modifier.padding(start = 8.dp)) {
                        Text("Cancel")
                    }
                }
            }
        }
        if (progress.error != null) {
            Text(progress.error, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
        } else if (progress.message.isNotBlank()) {
            Text(
                progress.message,
                color = if (progress.running) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
            )
        }
        if (progress.warnings.isNotEmpty()) {
            Text(
                "${progress.warnings.size} FIT file(s) could not be downloaded:",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
            )
            progress.warnings.take(8).forEach { warning ->
                Text("• $warning", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (progress.warnings.size > 8) {
                Text(
                    "…and ${progress.warnings.size - 8} more",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * The Health days section's text: [toFetch] earlier days may be incomplete and are fetched by the
 * button; [garminCutShort] are incomplete because Garmin itself has no more data for them.
 */
internal fun healthDaysSummary(toFetch: Int, garminCutShort: Int): String {
    if (toFetch == 0 && garminCutShort == 0) return "No earlier health day is incomplete."
    val fetch = when (toFetch) {
        0 -> "No earlier health day needs fetching again."
        1 -> "1 earlier health day may be incomplete. Refresh fetches it again from Garmin."
        else -> "$toFetch earlier health days may be incomplete. Refresh fetches them again from Garmin, newest first."
    }
    val short = when (garminCutShort) {
        0 -> null
        1 -> "Garmin has no more data for 1 incomplete day, so it is not fetched again."
        else -> "Garmin has no more data for $garminCutShort incomplete days, so they are not fetched again."
    }
    return listOfNotNull(fetch, short).joinToString(" ")
}
