package ch.steigis.overprint

import ch.steigis.overprint.data.backup.BackupContents
import ch.steigis.overprint.data.backup.BackupFormat
import ch.steigis.overprint.data.backup.BackupManifest
import ch.steigis.overprint.data.backup.BackupSettings
import ch.steigis.overprint.data.backup.restoreProblem
import ch.steigis.overprint.data.prefs.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BackupFormatTest {
    private val manifest = BackupManifest(
        createdAt = "2026-12-11T13:05:00Z",
        appVersionName = "0.9.0",
        appVersionCode = 900,
        schemaVersion = 13,
    )

    private fun problem(
        manifest: BackupManifest? = this.manifest,
        hasDatabase: Boolean = true,
        schemaVersion: Int? = 13,
        identityHash: String? = "abc",
        currentSchema: Int = 13,
        currentIdentityHash: String? = "abc",
    ) = restoreProblem(manifest, hasDatabase, schemaVersion, identityHash, currentSchema, currentIdentityHash)

    @Test
    fun sameSchemaAndHashRestores() {
        assertNull(problem())
    }

    @Test
    fun olderSchemaRestoresBecauseRoomMigratesIt() {
        assertNull(problem(schemaVersion = 9, identityHash = "older"))
    }

    @Test
    fun newerSchemaIsRefused() {
        assertEquals(
            "This backup was made by a newer version of Overprint. Update the app, then restore it.",
            problem(schemaVersion = 14),
        )
    }

    @Test
    fun newerFormatIsRefused() {
        assertNotNull(problem(manifest = manifest.copy(formatVersion = BackupFormat.VERSION + 1)))
    }

    @Test
    fun sameSchemaWithOtherHashIsRefused() {
        // Room would refuse to open it and the app could not start.
        assertEquals(
            "The database in this backup does not match this version of Overprint.",
            problem(identityHash = "other"),
        )
    }

    @Test
    fun missingOrForeignManifestIsNotABackup() {
        assertEquals("This file is not an Overprint backup.", problem(manifest = null))
        assertEquals("This file is not an Overprint backup.", problem(manifest = manifest.copy(format = "other")))
    }

    @Test
    fun missingOrUnreadableDatabaseIsRefused() {
        assertEquals("The backup has no database in it.", problem(hasDatabase = false, schemaVersion = null))
        assertNotNull(problem(schemaVersion = null, identityHash = null))
        assertNotNull(problem(identityHash = null))
        assertNotNull(problem(schemaVersion = 0))
    }

    @Test
    fun summaryCountsInWords() {
        assertEquals(
            "1 activity, 1 day of health data and 0 days of training data",
            BackupContents(activities = 1, healthDays = 1).summary(),
        )
        assertEquals(
            "412 activities (plus 3 deleted), 380 days of health data and 2 days of training data",
            BackupContents(activities = 412, deletedActivities = 3, healthDays = 380, trainingDays = 2).summary(),
        )
    }

    @Test
    fun manifestRoundTripsAndIgnoresUnknownKeys() {
        val text = BackupFormat.json.encodeToString(BackupManifest.serializer(), manifest)
        assertEquals(manifest, BackupFormat.json.decodeFromString(BackupManifest.serializer(), text))
        val withExtra = text.replaceFirst("{", "{\"addedLater\": 1,")
        assertEquals(manifest, BackupFormat.json.decodeFromString(BackupManifest.serializer(), withExtra))
    }

    @Test
    fun settingsCarryNoGarminAccountAndRestoreKeepsTheCurrentOne() {
        val source = AppSettings(
            metric = false,
            garminEnabled = true,
            garminUsername = "old@example.com",
            garminPassword = "old-secret",
            garminToken = "old-token",
            maxHeartRate = 185.0,
            ftpWatts = 280.0,
            themeMode = AppSettings.THEME_DARK,
            healthHistoryOldest = "2024-01-01",
            hrvBackfilled = true,
            sleepBackfilled = true,
            trainingBackfilled = false,
        )
        val text = BackupFormat.json.encodeToString(BackupSettings.serializer(), BackupSettings.from(source))
        listOf("old@example.com", "old-secret", "old-token").forEach { secret ->
            assert(secret !in text) { "settings.json leaks $secret" }
        }

        val current = AppSettings(garminEnabled = true, garminUsername = "now@example.com", garminPassword = "pw", garminToken = "tok")
        val restored = BackupFormat.json.decodeFromString(BackupSettings.serializer(), text).applyTo(current)
        assertEquals(
            source.copy(garminEnabled = true, garminUsername = "now@example.com", garminPassword = "pw", garminToken = "tok"),
            restored,
        )
    }
}
