package nz.stridesync.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import nz.stridesync.core.database.entity.DailyLoadSeriesEntity
import nz.stridesync.core.database.entity.DailyWellnessEntity

@Dao
interface WellnessAndLoadDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWellness(item: DailyWellnessEntity)

    @Query("SELECT * FROM daily_wellness WHERE local_date = :localDate")
    suspend fun getWellnessForDate(localDate: String): DailyWellnessEntity?

    @Query("SELECT * FROM daily_wellness WHERE local_date = :localDate")
    fun observeWellnessForDate(localDate: String): Flow<DailyWellnessEntity?>

    @Query("SELECT * FROM daily_wellness ORDER BY local_date DESC")
    fun observeAllWellness(): Flow<List<DailyWellnessEntity>>

    @Query("SELECT * FROM daily_wellness WHERE local_date BETWEEN :startLocalDate AND :endLocalDate ORDER BY local_date ASC")
    suspend fun getWellnessRange(startLocalDate: String, endLocalDate: String): List<DailyWellnessEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLoadSeries(items: List<DailyLoadSeriesEntity>)

    @Query("SELECT * FROM daily_load_series WHERE local_date = :localDate")
    suspend fun getLoadSeriesDay(localDate: String): DailyLoadSeriesEntity?

    @Query("SELECT * FROM daily_load_series WHERE local_date < :localDate ORDER BY local_date DESC LIMIT 1")
    suspend fun getLoadSeriesBefore(localDate: String): DailyLoadSeriesEntity?

    @Query("SELECT * FROM daily_load_series WHERE local_date >= :fromLocalDate ORDER BY local_date ASC")
    suspend fun getLoadSeriesFrom(fromLocalDate: String): List<DailyLoadSeriesEntity>

    @Query("SELECT * FROM daily_load_series ORDER BY local_date ASC")
    suspend fun getAllLoadSeries(): List<DailyLoadSeriesEntity>

    @Query("SELECT * FROM daily_load_series ORDER BY local_date ASC")
    fun observeAllLoadSeries(): Flow<List<DailyLoadSeriesEntity>>

    @Query("DELETE FROM daily_load_series WHERE local_date >= :fromLocalDate")
    suspend fun deleteLoadSeriesFrom(fromLocalDate: String)
}
