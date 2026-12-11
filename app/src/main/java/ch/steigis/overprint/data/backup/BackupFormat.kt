package ch.steigis.overprint.data.backup

import ch.steigis.overprint.data.prefs.AppSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A backup is a zip holding three entries: [MANIFEST], [SETTINGS] and [DATABASE].
 * The database is a self-contained SQLite file (no write-ahead log), so any SQLite tool opens it.
 */
object BackupFormat {
    const val FORMAT = "overprint-backup"

    /** Raise when the zip's layout changes in a way older apps cannot read. */
    const val VERSION = 1

    const val MANIFEST = "manifest.json"
    const val SETTINGS = "settings.json"
    const val DATABASE = "overprint.db"

    const val MIME_TYPE = "application/zip"

    /** What the system file picker may offer for a restore; providers label zips differently. */
    val OPEN_MIME_TYPES = arrayOf(MIME_TYPE, "application/x-zip-compressed", "application/octet-stream")

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun fileName(date: java.time.LocalDate): String = "overprint-backup-$date.zip"
}

@Serializable
data class BackupManifest(
    val format: String = BackupFormat.FORMAT,
    val formatVersion: Int = BackupFormat.VERSION,
    /** ISO-8601 instant, e.g. 2026-12-11T13:05:00Z. */
    val createdAt: String,
    val appVersionName: String,
    val appVersionCode: Int,
    /** Room schema version of the database inside the zip. */
    val schemaVersion: Int,
    val contents: BackupContents = BackupContents(),
)

/** Row counts, shown before a restore so the person can tell backups apart. */
@Serializable
data class BackupContents(
    val activities: Int = 0,
    val deletedActivities: Int = 0,
    val healthDays: Int = 0,
    val trainingDays: Int = 0,
) {
    /** "11 activities, 1 day of health data and 0 days of training data", for messages. */
    fun summary(): String {
        val deleted = if (deletedActivities > 0) " (plus $deletedActivities deleted)" else ""
        return "${counted(activities, "activity", "activities")}$deleted, " +
            "${counted(healthDays, "day", "days")} of health data and " +
            "${counted(trainingDays, "day", "days")} of training data"
    }

    private fun counted(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
}

/**
 * The settings a backup carries. The Garmin account (email, password, token and whether it is
 * connected) is left out on purpose: a restore keeps whatever login the phone has now.
 */
@Serializable
data class BackupSettings(
    val metric: Boolean = true,
    val themeMode: String = AppSettings.THEME_SYSTEM,
    val maxHeartRate: Double = 190.0,
    val ftpWatts: Double = 250.0,
    // These describe what the database already holds, so they travel with it.
    val healthHistoryOldest: String = "",
    val hrvBackfilled: Boolean = false,
    val sleepBackfilled: Boolean = false,
    val trainingBackfilled: Boolean = false,
) {
    fun applyTo(current: AppSettings): AppSettings = current.copy(
        metric = metric,
        themeMode = themeMode,
        maxHeartRate = maxHeartRate,
        ftpWatts = ftpWatts,
        healthHistoryOldest = healthHistoryOldest,
        hrvBackfilled = hrvBackfilled,
        sleepBackfilled = sleepBackfilled,
        trainingBackfilled = trainingBackfilled,
    )

    companion object {
        fun from(settings: AppSettings) = BackupSettings(
            metric = settings.metric,
            themeMode = settings.themeMode,
            maxHeartRate = settings.maxHeartRate,
            ftpWatts = settings.ftpWatts,
            healthHistoryOldest = settings.healthHistoryOldest,
            hrvBackfilled = settings.hrvBackfilled,
            sleepBackfilled = settings.sleepBackfilled,
            trainingBackfilled = settings.trainingBackfilled,
        )
    }
}

/** A backup that cannot be read or restored, with a message fit to show as is. */
class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Why a backup cannot be restored into this app, or null when it can.
 *
 * [schemaVersion] and [identityHash] come from the database inside the backup; [currentSchema]
 * and [currentIdentityHash] from the app's own. An older schema is fine: Room migrates it on the
 * next start. The same version must also have the same Room identity hash, or Room refuses to
 * open the file and the app could not start.
 */
internal fun restoreProblem(
    manifest: BackupManifest?,
    hasDatabase: Boolean,
    schemaVersion: Int?,
    identityHash: String?,
    currentSchema: Int,
    currentIdentityHash: String?,
): String? {
    val newer = "This backup was made by a newer version of Overprint. Update the app, then restore it."
    return when {
        manifest == null || manifest.format != BackupFormat.FORMAT -> "This file is not an Overprint backup."
        manifest.formatVersion > BackupFormat.VERSION -> newer
        !hasDatabase -> "The backup has no database in it."
        schemaVersion == null || schemaVersion < 1 || identityHash.isNullOrBlank() ->
            "The database in this backup is damaged or was not made by Overprint."
        schemaVersion > currentSchema -> newer
        schemaVersion == currentSchema && identityHash != currentIdentityHash ->
            "The database in this backup does not match this version of Overprint."
        else -> null
    }
}
