package ch.steigis.overprint.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import ch.steigis.overprint.domain.model.HealthDayStatus
import kotlinx.coroutines.flow.Flow

/** How complete one stored health day is. See [HealthDayStatus]. */
@Entity(tableName = "health_day_status")
data class HealthDayStatusEntity(
    @PrimaryKey val date: String,
    val dataEndLocal: Long?,
    val summaryFetchedAtMillis: Long?,
    val seriesFetchedAtMillis: Long?,
    val lastUploadMillis: Long?,
    val garminFinalAtMillis: Long?,
)

@Dao
interface HealthDayStatusDao {
    @Query("SELECT * FROM health_day_status ORDER BY date DESC")
    fun observeAll(): Flow<List<HealthDayStatusEntity>>

    @Query("SELECT * FROM health_day_status")
    suspend fun all(): List<HealthDayStatusEntity>

    @Query("SELECT * FROM health_day_status WHERE date = :date")
    suspend fun byDate(date: String): HealthDayStatusEntity?

    /** Stored health days that have no status yet: those stored before the app tracked it. */
    @Query("SELECT date FROM daily_health WHERE date NOT IN (SELECT date FROM health_day_status)")
    suspend fun datesWithoutStatus(): List<String>

    /** The watch's latest upload Garmin has reported, with any day's summary. */
    @Query("SELECT MAX(lastUploadMillis) FROM health_day_status")
    suspend fun latestUpload(): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: HealthDayStatusEntity)
}

internal fun HealthDayStatusEntity.toModel() = HealthDayStatus(
    date = date,
    dataEndLocal = dataEndLocal,
    summaryFetchedAtMillis = summaryFetchedAtMillis,
    seriesFetchedAtMillis = seriesFetchedAtMillis,
    lastUploadMillis = lastUploadMillis,
    garminFinalAtMillis = garminFinalAtMillis,
)

internal fun HealthDayStatus.toEntity() = HealthDayStatusEntity(
    date = date,
    dataEndLocal = dataEndLocal,
    summaryFetchedAtMillis = summaryFetchedAtMillis,
    seriesFetchedAtMillis = seriesFetchedAtMillis,
    lastUploadMillis = lastUploadMillis,
    garminFinalAtMillis = garminFinalAtMillis,
)
