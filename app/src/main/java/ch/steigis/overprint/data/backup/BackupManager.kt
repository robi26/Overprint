package ch.steigis.overprint.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import ch.steigis.overprint.BuildConfig
import ch.steigis.overprint.data.local.AppDatabase
import ch.steigis.overprint.data.local.DATABASE_NAME
import ch.steigis.overprint.data.local.DATABASE_VERSION
import ch.steigis.overprint.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A checked backup waiting for the person to confirm the restore. */
data class StagedBackup(
    val manifest: BackupManifest,
    /** Counted in the backup's database itself, not taken from the manifest. */
    val contents: BackupContents,
    val settings: BackupSettings?,
)

/**
 * Writes and restores backups (see [BackupFormat]).
 *
 * A restore never swaps the database under the running app: [commit] parks the file in
 * [pendingFile], the app restarts, and [onAppStart] moves it into place before Room
 * opens anything. Every working file lives in noBackupFilesDir, so Android backup skips them.
 */
class BackupManager(
    private val context: Context,
    private val database: AppDatabase,
    private val settings: SettingsStore,
) {
    /** Writes a backup of everything to [target] and returns its manifest. */
    suspend fun export(target: OutputStream): BackupManifest = withContext(Dispatchers.IO) {
        val work = File(context.noBackupFilesDir, EXPORT_DIR).apply { deleteRecursively(); mkdirs() }
        try {
            val snapshot = File(work, BackupFormat.DATABASE)
            snapshotDatabase(snapshot)
            val manifest = openReadOnly(snapshot).use { db ->
                BackupManifest(
                    createdAt = Instant.now().toString(),
                    appVersionName = BuildConfig.VERSION_NAME,
                    appVersionCode = BuildConfig.VERSION_CODE,
                    schemaVersion = db.version,
                    contents = db.contents(),
                )
            }
            val prefs = BackupSettings.from(settings.settings.first())
            ZipOutputStream(target.buffered(BUFFER)).use { zip ->
                zip.putText(BackupFormat.MANIFEST, BackupFormat.json.encodeToString(BackupManifest.serializer(), manifest))
                zip.putText(BackupFormat.SETTINGS, BackupFormat.json.encodeToString(BackupSettings.serializer(), prefs))
                zip.putNextEntry(ZipEntry(BackupFormat.DATABASE))
                snapshot.inputStream().use { it.copyTo(zip, BUFFER) }
                zip.closeEntry()
            }
            manifest
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * Copies the live database to [target] as one self-contained file.
     *
     * Holding the write lock stops every commit, and with it every checkpoint, so neither the
     * database file nor its write-ahead log changes while both are copied: together they are a
     * consistent snapshot. The copy's log is then folded into the copy, outside the lock.
     */
    private suspend fun snapshotDatabase(target: File) {
        val live = context.getDatabasePath(DATABASE_NAME)
        val liveWal = File(live.path + WAL)
        val targetWal = File(target.path + WAL)
        database.withTransaction {
            live.copyTo(target, overwrite = true)
            if (liveWal.exists()) liveWal.copyTo(targetWal, overwrite = true)
        }
        SQLiteDatabase.openDatabase(
            target.path,
            null,
            SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
        ).use { db ->
            val mode = db.rawQuery("PRAGMA journal_mode=DELETE", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            if (!mode.equals("delete", ignoreCase = true)) {
                throw BackupException("Could not finish the database copy (journal mode $mode)")
            }
        }
        File(target.path + WAL).delete()
        File(target.path + SHM).delete()
    }

    /**
     * Reads a backup from [source] into a staging file and checks that this app can restore it.
     * Nothing the app uses changes until [commit].
     */
    suspend fun stage(source: InputStream): StagedBackup = withContext(Dispatchers.IO) {
        val dir = stagingDir(context).apply { deleteRecursively(); mkdirs() }
        try {
            val staged = File(dir, BackupFormat.DATABASE)
            var manifest: BackupManifest? = null
            var prefs: BackupSettings? = null
            var hasDatabase = false
            // Only the three known names are read, each into a fixed place, so a crafted entry
            // name cannot write anywhere else.
            ZipInputStream(source.buffered(BUFFER)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    when (entry.name) {
                        BackupFormat.MANIFEST -> manifest = decodeOrNull(zip, BackupManifest.serializer())
                        BackupFormat.SETTINGS -> prefs = decodeOrNull(zip, BackupSettings.serializer())
                        BackupFormat.DATABASE -> {
                            staged.outputStream().use { zip.copyTo(it, BUFFER) }
                            hasDatabase = true
                        }
                    }
                }
            }
            val found = if (hasDatabase) inspect(staged) else null
            restoreProblem(
                manifest = manifest,
                hasDatabase = hasDatabase,
                schemaVersion = found?.schemaVersion,
                identityHash = found?.identityHash,
                currentSchema = DATABASE_VERSION,
                currentIdentityHash = liveIdentityHash(),
            )?.let { throw BackupException(it) }
            StagedBackup(manifest!!, found!!.contents, prefs)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    /**
     * Commits the staged backup: applies its settings and parks its database for the next start.
     * The caller restarts the app right after.
     */
    suspend fun commit(staged: StagedBackup) = withContext(Dispatchers.IO) {
        val from = File(stagingDir(context), BackupFormat.DATABASE)
        if (!from.isFile) throw BackupException("The backup is no longer there. Choose it again.")
        val pending = pendingFile(context)
        pending.delete()
        if (!from.renameTo(pending)) throw BackupException("Could not prepare the restore.")
        staged.settings?.let { prefs -> settings.update { prefs.applyTo(it) } }
        stagingDir(context).deleteRecursively()
    }

    /** Drops a staged backup the person did not confirm. */
    suspend fun discard() = withContext(Dispatchers.IO) {
        stagingDir(context).deleteRecursively()
    }

    private class Inspection(val schemaVersion: Int, val identityHash: String?, val contents: BackupContents)

    private fun inspect(file: File): Inspection? = try {
        openReadOnly(file).use { db ->
            val check = db.rawQuery("PRAGMA quick_check", null).use { c -> if (c.moveToFirst()) c.getString(0) else null }
            if (check != "ok") {
                null
            } else {
                Inspection(db.version, db.identityHash(), db.contents())
            }
        }
    } catch (e: SQLiteException) {
        null
    }

    private fun liveIdentityHash(): String? = runCatching {
        database.openHelper.readableDatabase.query(IDENTITY_QUERY).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun <T> decodeOrNull(zip: ZipInputStream, serializer: kotlinx.serialization.KSerializer<T>): T? =
        runCatching { BackupFormat.json.decodeFromString(serializer, zip.readBytes().decodeToString()) }.getOrNull()

    companion object {
        private const val EXPORT_DIR = "backup-export"
        private const val STAGING_DIR = "backup-restore"
        private const val PENDING_FILE = "pending-restore.db"
        private const val WAL = "-wal"
        private const val SHM = "-shm"
        private const val BUFFER = 1 shl 16
        private const val IDENTITY_QUERY = "SELECT identity_hash FROM room_master_table WHERE id = 42"

        private fun stagingDir(context: Context) = File(context.noBackupFilesDir, STAGING_DIR)
        private fun pendingFile(context: Context) = File(context.noBackupFilesDir, PENDING_FILE)

        /**
         * Call from Application.onCreate, before Room opens the database.
         *
         * Drops what an earlier process left behind: a staged backup nobody confirmed (no screen
         * can reach it after a restart) and the snapshot of an export that was cut off. Both can be
         * as large as the database. Then moves a committed restore into place; if the process dies
         * part way, the pending file is still there and the next start finishes the job.
         */
        fun onAppStart(context: Context): Boolean {
            stagingDir(context).deleteRecursively()
            File(context.noBackupFilesDir, EXPORT_DIR).deleteRecursively()
            val pending = pendingFile(context)
            if (!pending.isFile) return false
            val db = context.getDatabasePath(DATABASE_NAME)
            db.parentFile?.mkdirs()
            listOf("", WAL, SHM, "-journal").forEach { File(db.path + it).delete() }
            if (!pending.renameTo(db)) {
                pending.copyTo(db, overwrite = true)
                pending.delete()
            }
            return true
        }

        private fun openReadOnly(file: File): SQLiteDatabase = SQLiteDatabase.openDatabase(
            file.path,
            null,
            SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
        )

        private fun SQLiteDatabase.identityHash(): String? = runCatching {
            rawQuery(IDENTITY_QUERY, null).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()

        /** Old schemas lack some tables; a missing table counts as empty. */
        private fun SQLiteDatabase.count(table: String, where: String = ""): Int = runCatching {
            rawQuery("SELECT COUNT(*) FROM $table $where", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        }.getOrDefault(0)

        private fun SQLiteDatabase.contents() = BackupContents(
            activities = count("activities", "WHERE deleted = 0"),
            deletedActivities = count("activities", "WHERE deleted = 1"),
            healthDays = count("daily_health"),
            trainingDays = count("daily_training"),
        )

        private fun ZipOutputStream.putText(name: String, text: String) {
            putNextEntry(ZipEntry(name))
            write(text.encodeToByteArray())
            closeEntry()
        }
    }
}
