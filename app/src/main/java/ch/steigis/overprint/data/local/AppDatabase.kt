package ch.steigis.overprint.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "activities")
data class ActivityEntity(
    @PrimaryKey val id: String,
    val externalId: String,
    val source: String,
    val name: String,
    val type: String,
    val startTimeMillis: Long,
    val location: String?,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val movingSeconds: Double,
    val elevationGainMeters: Double?,
    val calories: Double?,
    val avgHeartRate: Double?,
    val maxHeartRate: Double?,
    val avgSpeedMps: Double?,
    val maxSpeedMps: Double?,
    val avgCadence: Double?,
    val avgPower: Double?,
    val maxPower: Double?,
    val avgGrade: Double?,
    val startLatitude: Double?,
    val startLongitude: Double?,
    val deviceName: String?,
    val hasTrack: Boolean,
    val minHeartRate: Double? = null,
    val maxCadence: Double? = null,
    val elevationLossMeters: Double? = null,
    val normalizedPower: Double? = null,
    val trainingStressScore: Double? = null,
    val intensityFactor: Double? = null,
    val avgTemperatureC: Double? = null,
    val avgVerticalOscillationMm: Double? = null,
    val avgStanceTimeMs: Double? = null,
    val avgVerticalRatio: Double? = null,
    val avgStepLengthMm: Double? = null,
    val avgRespirationRate: Double? = null,
    val aerobicTrainingEffect: Double? = null,
    val anaerobicTrainingEffect: Double? = null,
    val notes: String?,
    val deleted: Boolean = false,
)

@Entity(
    tableName = "track_points",
    indices = [Index("activityId")],
)
data class TrackPointEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val activityId: String,
    val timestampMillis: Long,
    val elapsedSeconds: Double,
    val latitude: Double?,
    val longitude: Double?,
    val altitudeMeters: Double?,
    val distanceMeters: Double?,
    val speedMps: Double?,
    val heartRate: Double?,
    val cadence: Double?,
    val power: Double?,
    val gradePercent: Double?,
    val temperatureC: Double?,
    val verticalOscillationMm: Double? = null,
    val stanceTimeMs: Double? = null,
    val verticalRatio: Double? = null,
    val stepLengthMm: Double? = null,
    val leftRightBalancePercent: Double? = null,
    val respirationRate: Double? = null,
    val stanceTimeBalancePercent: Double? = null,
)

@Entity(
    tableName = "splits",
    indices = [Index("activityId")],
)
data class SplitEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val activityId: String,
    val kind: String,
    val startTimeMillis: Long,
    val durationSeconds: Double,
    val movingSeconds: Double?,
    val distanceMeters: Double?,
    val ascentMeters: Double?,
    val descentMeters: Double?,
    val avgHeartRate: Double?,
    val maxHeartRate: Double?,
    val avgSpeedMps: Double?,
    val avgCadence: Double?,
    val avgPower: Double?,
    val avgGradePercent: Double?,
)

@Entity(
    tableName = "activity_devices",
    indices = [Index("activityId")],
)
data class ActivityDeviceEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val activityId: String,
    val position: Int,
    val name: String,
    val connection: String,
    val manufacturer: String?,
    val kind: String?,
    val serialNumber: Long?,
    val softwareVersion: String?,
    val batteryStatus: String?,
    val batteryPercent: Int?,
    val batteryVoltage: Double?,
)

@Entity(
    tableName = "laps",
    indices = [Index("activityId")],
)
data class LapEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val activityId: String,
    val index: Int,
    val startTimeMillis: Long,
    val durationSeconds: Double,
    val distanceMeters: Double,
    val avgHeartRate: Double?,
    val maxHeartRate: Double?,
    val avgSpeedMps: Double?,
    val avgCadence: Double?,
    val avgPower: Double?,
    val elevationGainMeters: Double?,
    val label: String,
)

@Dao
interface ActivityDao {
    @Query("SELECT * FROM activities WHERE deleted = 0 ORDER BY startTimeMillis DESC")
    fun observeActivities(): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM activities WHERE deleted = 1 ORDER BY startTimeMillis DESC")
    fun observeDeleted(): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM activities WHERE deleted = 0 ORDER BY startTimeMillis DESC")
    suspend fun all(): List<ActivityEntity>

    @Query("SELECT * FROM activities WHERE id = :id")
    suspend fun byId(id: String): ActivityEntity?

    @Query("SELECT * FROM activities WHERE deleted = 0 AND (name LIKE '%' || :q || '%' OR location LIKE '%' || :q || '%' OR type LIKE '%' || :q || '%') ORDER BY startTimeMillis DESC")
    suspend fun search(q: String): List<ActivityEntity>

    @Query("SELECT id FROM activities WHERE deleted = 1")
    suspend fun deletedIds(): List<String>

    /** Activities starting in [from]..[to] (epoch millis), trash included. */
    @Query("SELECT * FROM activities WHERE startTimeMillis BETWEEN :from AND :to")
    suspend fun startingBetween(from: Long, to: Long): List<ActivityEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ActivityEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ActivityEntity>)

    @Query("UPDATE activities SET deleted = 1 WHERE id = :id")
    suspend fun markDeleted(id: String): Int

    @Query("UPDATE activities SET deleted = 0 WHERE id = :id")
    suspend fun restore(id: String): Int

    @Query("DELETE FROM activities WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("SELECT id FROM activities WHERE source = :source")
    suspend fun idsBySource(source: String): List<String>

    @Query("SELECT id FROM activities WHERE hasTrack = 1")
    suspend fun idsWithTrack(): List<String>

    @Query("DELETE FROM activities")
    suspend fun clear(): Int

    @Query("SELECT COUNT(*) FROM activities")
    suspend fun count(): Int
}

data class GpsSample(
    val activityId: String,
    val latitude: Double?,
    val longitude: Double?,
)

@Dao
interface TrackDao {
    @Query("SELECT * FROM track_points WHERE activityId = :id ORDER BY elapsedSeconds ASC")
    suspend fun forActivity(id: String): List<TrackPointEntity>

    @Query(
        """
        SELECT activityId, latitude, longitude FROM track_points
        WHERE activityId IN (:activityIds)
          AND latitude IS NOT NULL AND longitude IS NOT NULL
          AND (elapsedSeconds < 1.0 OR CAST(elapsedSeconds AS INTEGER) % :stride = 0)
        ORDER BY activityId ASC, elapsedSeconds ASC
        """,
    )
    suspend fun gpsSamplesFor(activityIds: List<String>, stride: Int): List<GpsSample>

    @Insert
    suspend fun insertAll(points: List<TrackPointEntity>)

    @Query("DELETE FROM track_points WHERE activityId = :id")
    suspend fun deleteFor(id: String): Int

    @Query("DELETE FROM track_points")
    suspend fun clear(): Int
}

@Dao
interface LapDao {
    @Query("SELECT * FROM laps WHERE activityId = :id ORDER BY `index` ASC")
    suspend fun forActivity(id: String): List<LapEntity>

    @Insert
    suspend fun insertAll(laps: List<LapEntity>)

    @Query("DELETE FROM laps WHERE activityId = :id")
    suspend fun deleteFor(id: String): Int

    @Query("DELETE FROM laps")
    suspend fun clear(): Int
}

@Dao
interface SplitDao {
    @Query("SELECT * FROM splits WHERE activityId = :id ORDER BY startTimeMillis ASC")
    suspend fun forActivity(id: String): List<SplitEntity>

    @Insert
    suspend fun insertAll(splits: List<SplitEntity>)

    @Query("DELETE FROM splits WHERE activityId = :id")
    suspend fun deleteFor(id: String): Int
}

@Dao
interface ActivityDeviceDao {
    @Query("SELECT * FROM activity_devices WHERE activityId = :id ORDER BY position ASC")
    suspend fun forActivity(id: String): List<ActivityDeviceEntity>

    @Insert
    suspend fun insertAll(devices: List<ActivityDeviceEntity>)

    @Query("DELETE FROM activity_devices WHERE activityId = :id")
    suspend fun deleteFor(id: String): Int
}

/** File name of the Room database under the app's databases folder. */
const val DATABASE_NAME = "connectstats.db"

/** Room schema version. Bump it together with a new migration. */
const val DATABASE_VERSION = 15

@Database(
    entities = [
        ActivityEntity::class, TrackPointEntity::class, LapEntity::class,
        DailyHealthEntity::class, HealthSampleEntity::class, HealthReloadEntity::class,
        SplitEntity::class, ActivityDeviceEntity::class, DailyTrainingEntity::class,
        HealthDayStatusEntity::class,
    ],
    version = DATABASE_VERSION,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun activities(): ActivityDao
    abstract fun tracks(): TrackDao
    abstract fun laps(): LapDao
    abstract fun splits(): SplitDao
    abstract fun devices(): ActivityDeviceDao
    abstract fun health(): DailyHealthDao
    abstract fun training(): DailyTrainingDao
    abstract fun healthSamples(): HealthSampleDao
    abstract fun healthReloads(): HealthReloadDao
    abstract fun healthStatus(): HealthDayStatusDao

    @Transaction
    suspend fun replaceDetail(
        activity: ActivityEntity,
        track: List<TrackPointEntity>,
        laps: List<LapEntity>,
        splits: List<SplitEntity> = emptyList(),
        devices: List<ActivityDeviceEntity> = emptyList(),
    ) {
        activities().upsert(activity)
        tracks().deleteFor(activity.id)
        laps().deleteFor(activity.id)
        splits().deleteFor(activity.id)
        devices().deleteFor(activity.id)
        if (track.isNotEmpty()) tracks().insertAll(track)
        if (laps.isNotEmpty()) laps().insertAll(laps)
        if (splits.isNotEmpty()) splits().insertAll(splits)
        if (devices.isNotEmpty()) devices().insertAll(devices)
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE activities ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS daily_health (
                date TEXT NOT NULL PRIMARY KEY,
                steps REAL, stepGoal REAL, distanceMeters REAL,
                caloriesTotal REAL, caloriesActive REAL, caloriesBmr REAL,
                restingHr REAL, minHr REAL, maxHr REAL,
                sleepSeconds REAL, sleepScore REAL, sleepDeepSeconds REAL,
                sleepLightSeconds REAL, sleepRemSeconds REAL, sleepAwakeSeconds REAL,
                intensityModerate REAL, intensityVigorous REAL,
                stressAvg REAL, stressMax REAL,
                bodyBatteryCharged REAL, bodyBatteryDrained REAL,
                bodyBatteryHigh REAL, bodyBatteryLow REAL, bodyBatteryLatest REAL,
                floorsUp REAL, floorsDown REAL,
                spo2Avg REAL, spo2Min REAL,
                respirationAvg REAL, respirationMin REAL, respirationMax REAL,
                updatedAtMillis INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS health_samples (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                date TEXT NOT NULL,
                metric TEXT NOT NULL,
                timestampMillis INTEGER NOT NULL,
                value REAL NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_health_samples_date_metric ON health_samples(date, metric)")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            "minHeartRate", "maxCadence", "elevationLossMeters", "normalizedPower",
            "trainingStressScore", "intensityFactor", "avgTemperatureC",
            "avgVerticalOscillationMm", "avgStanceTimeMs", "avgVerticalRatio",
            "avgStepLengthMm", "avgRespirationRate", "aerobicTrainingEffect",
            "anaerobicTrainingEffect",
        ).forEach { column ->
            db.execSQL("ALTER TABLE activities ADD COLUMN $column REAL")
        }
        listOf(
            "verticalOscillationMm", "stanceTimeMs", "verticalRatio", "stepLengthMm",
            "leftRightBalancePercent", "respirationRate",
        ).forEach { column ->
            db.execSQL("ALTER TABLE track_points ADD COLUMN $column REAL")
        }
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE daily_health ADD COLUMN floorsGoal REAL")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS health_reload (
                date TEXT NOT NULL PRIMARY KEY,
                state TEXT NOT NULL,
                requestedAtMillis INTEGER NOT NULL,
                checkedAtMillis INTEGER NOT NULL,
                message TEXT
            )
            """.trimIndent(),
        )
    }
}

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE track_points ADD COLUMN stanceTimeBalancePercent REAL")
    }
}

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS splits (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                activityId TEXT NOT NULL,
                kind TEXT NOT NULL,
                startTimeMillis INTEGER NOT NULL,
                durationSeconds REAL NOT NULL,
                movingSeconds REAL,
                distanceMeters REAL,
                ascentMeters REAL,
                descentMeters REAL,
                avgHeartRate REAL,
                maxHeartRate REAL,
                avgSpeedMps REAL,
                avgCadence REAL,
                avgPower REAL,
                avgGradePercent REAL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_splits_activityId ON splits(activityId)")
    }
}

val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS activity_devices (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                activityId TEXT NOT NULL,
                position INTEGER NOT NULL,
                name TEXT NOT NULL,
                connection TEXT NOT NULL,
                manufacturer TEXT,
                kind TEXT,
                serialNumber INTEGER,
                softwareVersion TEXT,
                batteryStatus TEXT,
                batteryPercent INTEGER,
                batteryVoltage REAL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_activity_devices_activityId ON activity_devices(activityId)")
    }
}

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf("hrvLastNight", "hrvLastNightHigh", "hrvWeeklyAvg", "hrvBaselineLow", "hrvBaselineHigh").forEach { column ->
            db.execSQL("ALTER TABLE daily_health ADD COLUMN $column REAL")
        }
        db.execSQL("ALTER TABLE daily_health ADD COLUMN hrvStatus TEXT")
    }
}

val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE daily_health ADD COLUMN sleepStartLocal INTEGER")
        db.execSQL("ALTER TABLE daily_health ADD COLUMN sleepEndLocal INTEGER")
        db.execSQL("ALTER TABLE daily_health ADD COLUMN sleepQuality TEXT")
        db.execSQL("ALTER TABLE daily_health ADD COLUMN sleepBodyBatteryChange REAL")
    }
}

val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `daily_training` (`date` TEXT NOT NULL, " +
                "`vo2Max` REAL, `vo2MaxCycling` REAL, `fitnessAge` REAL, " +
                "`chronologicalAge` REAL, `achievableFitnessAge` REAL, `trainingStatus` TEXT, " +
                "`trainingStatusSince` TEXT, `acuteLoad` REAL, `chronicLoad` REAL, " +
                "`optimalLoadMin` REAL, `optimalLoadMax` REAL, `loadRatio` REAL, " +
                "`loadRatioStatus` TEXT, `loadAerobicLow` REAL, `loadAerobicHigh` REAL, " +
                "`loadAnaerobic` REAL, `loadAerobicLowTargetMin` REAL, `loadAerobicLowTargetMax` REAL, " +
                "`loadAerobicHighTargetMin` REAL, `loadAerobicHighTargetMax` REAL, `loadAnaerobicTargetMin` REAL, " +
                "`loadAnaerobicTargetMax` REAL, `loadFocusFeedback` TEXT, `race5k` REAL, " +
                "`race10k` REAL, `raceHalf` REAL, `raceMarathon` REAL, " +
                "`dayFetched` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`date`))",
        )
        db.execSQL("ALTER TABLE daily_health ADD COLUMN intensityMinutesGoal REAL")
    }
}

val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `health_day_status` (`date` TEXT NOT NULL, " +
                "`dataEndLocal` INTEGER, `summaryFetchedAtMillis` INTEGER, " +
                "`seriesFetchedAtMillis` INTEGER, `lastUploadMillis` INTEGER, PRIMARY KEY(`date`))",
        )
    }
}

/** When Garmin was asked for a short day at a time it should have had all of it. */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `health_day_status` ADD COLUMN `garminFinalAtMillis` INTEGER")
    }
}
