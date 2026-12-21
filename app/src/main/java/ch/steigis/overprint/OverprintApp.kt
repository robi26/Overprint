package ch.steigis.overprint

import android.app.Application
import androidx.core.net.toUri
import androidx.room.Room
import ch.steigis.overprint.data.backup.BackupManager
import ch.steigis.overprint.data.local.AppDatabase
import ch.steigis.overprint.data.local.DATABASE_NAME
import ch.steigis.overprint.data.local.MIGRATION_1_2
import ch.steigis.overprint.data.local.MIGRATION_2_3
import ch.steigis.overprint.data.local.MIGRATION_3_4
import ch.steigis.overprint.data.local.MIGRATION_4_5
import ch.steigis.overprint.data.local.MIGRATION_5_6
import ch.steigis.overprint.data.local.MIGRATION_6_7
import ch.steigis.overprint.data.local.MIGRATION_7_8
import ch.steigis.overprint.data.local.MIGRATION_8_9
import ch.steigis.overprint.data.local.MIGRATION_9_10
import ch.steigis.overprint.data.local.MIGRATION_10_11
import ch.steigis.overprint.data.local.MIGRATION_11_12
import ch.steigis.overprint.data.local.MIGRATION_12_13
import ch.steigis.overprint.data.local.MIGRATION_13_14
import ch.steigis.overprint.data.local.MIGRATION_14_15
import ch.steigis.overprint.data.prefs.SettingsStore
import ch.steigis.overprint.data.raw.RawFileStore
import ch.steigis.overprint.data.raw.SafRawFolder
import ch.steigis.overprint.data.repo.ActivityRepository

class OverprintApp : Application() {
    lateinit var database: AppDatabase
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var repository: ActivityRepository
        private set
    lateinit var backups: BackupManager
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Clears stale backup files and puts a confirmed restore in place, before Room opens the database.
        BackupManager.onAppStart(this)
        database = Room.databaseBuilder(this, AppDatabase::class.java, DATABASE_NAME)
            .addMigrations(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
                MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
                MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15,
            )
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
        settings = SettingsStore(this)
        repository = ActivityRepository(
            database,
            settings,
            RawFileStore(java.io.File(filesDir, RAW_FILES_DIR)),
            openRawFolder = { uri -> SafRawFolder(this, uri.toUri()) },
        )
        backups = BackupManager(this, database, settings)
    }

    companion object {
        /** Under filesDir: the original activity files, gzipped. Never part of a backup. */
        const val RAW_FILES_DIR = "raw"

        lateinit var instance: OverprintApp
            private set
    }
}
