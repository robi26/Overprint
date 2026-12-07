package ch.steigis.overprint.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import ch.steigis.overprint.domain.model.DailyTraining
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "daily_training")
data class DailyTrainingEntity(
    @PrimaryKey val date: String,
    val vo2Max: Double?,
    val vo2MaxCycling: Double?,
    val fitnessAge: Double?,
    val chronologicalAge: Double?,
    val achievableFitnessAge: Double?,
    val trainingStatus: String?,
    val trainingStatusSince: String?,
    val acuteLoad: Double?,
    val chronicLoad: Double?,
    val optimalLoadMin: Double?,
    val optimalLoadMax: Double?,
    val loadRatio: Double?,
    val loadRatioStatus: String?,
    val loadAerobicLow: Double?,
    val loadAerobicHigh: Double?,
    val loadAnaerobic: Double?,
    val loadAerobicLowTargetMin: Double?,
    val loadAerobicLowTargetMax: Double?,
    val loadAerobicHighTargetMin: Double?,
    val loadAerobicHighTargetMax: Double?,
    val loadAnaerobicTargetMin: Double?,
    val loadAnaerobicTargetMax: Double?,
    val loadFocusFeedback: String?,
    val race5k: Double?,
    val race10k: Double?,
    val raceHalf: Double?,
    val raceMarathon: Double?,
    val dayFetched: Boolean,
    val updatedAtMillis: Long,
)

@Dao
interface DailyTrainingDao {
    @Query("SELECT * FROM daily_training ORDER BY date DESC")
    fun observeAll(): Flow<List<DailyTrainingEntity>>

    @Query("SELECT * FROM daily_training WHERE date = :date")
    suspend fun byDate(date: String): DailyTrainingEntity?

    @Query("SELECT date FROM daily_training WHERE date BETWEEN :start AND :end AND dayFetched = 1")
    suspend fun fetchedDates(start: String, end: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DailyTrainingEntity)
}

internal fun DailyTrainingEntity.toModel() = DailyTraining(
    date, vo2Max, vo2MaxCycling, fitnessAge, chronologicalAge, achievableFitnessAge,
    trainingStatus, trainingStatusSince, acuteLoad, chronicLoad, optimalLoadMin, optimalLoadMax,
    loadRatio, loadRatioStatus, loadAerobicLow, loadAerobicHigh, loadAnaerobic,
    loadAerobicLowTargetMin, loadAerobicLowTargetMax, loadAerobicHighTargetMin, loadAerobicHighTargetMax,
    loadAnaerobicTargetMin, loadAnaerobicTargetMax, loadFocusFeedback,
    race5k, race10k, raceHalf, raceMarathon, dayFetched, updatedAtMillis,
)

internal fun DailyTraining.toEntity() = DailyTrainingEntity(
    date, vo2Max, vo2MaxCycling, fitnessAge, chronologicalAge, achievableFitnessAge,
    trainingStatus, trainingStatusSince, acuteLoad, chronicLoad, optimalLoadMin, optimalLoadMax,
    loadRatio, loadRatioStatus, loadAerobicLow, loadAerobicHigh, loadAnaerobic,
    loadAerobicLowTargetMin, loadAerobicLowTargetMax, loadAerobicHighTargetMin, loadAerobicHighTargetMax,
    loadAnaerobicTargetMin, loadAnaerobicTargetMax, loadFocusFeedback,
    race5k, race10k, raceHalf, raceMarathon, dayFetched, updatedAtMillis,
)
