package nz.stridesync.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import nz.stridesync.core.database.entity.AthleteProfileEntity
import nz.stridesync.core.database.entity.HrZoneHistoryEntity
import nz.stridesync.core.database.entity.SportMultiplierEntity
import nz.stridesync.core.database.entity.SyncStateEntity

@Dao
interface AthleteAndSyncDao {

    @Query("SELECT * FROM athlete_profile WHERE id = 1")
    suspend fun getProfile(): AthleteProfileEntity?

    @Query("SELECT * FROM athlete_profile WHERE id = 1")
    fun observeProfile(): Flow<AthleteProfileEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: AthleteProfileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHrZoneHistory(entry: HrZoneHistoryEntity): Long

    @Query("SELECT * FROM hr_zone_history ORDER BY effective_from_local DESC, id DESC")
    suspend fun getAllHrZoneHistory(): List<HrZoneHistoryEntity>

    @Query("SELECT * FROM hr_zone_history ORDER BY effective_from_local DESC, id DESC")
    fun observeAllHrZoneHistory(): Flow<List<HrZoneHistoryEntity>>

    @Query(
        """
        SELECT * FROM hr_zone_history
        WHERE effective_from_local <= :localDate
        ORDER BY effective_from_local DESC, id DESC
        LIMIT 1
        """,
    )
    suspend fun getZoneAnchorForDate(localDate: String): HrZoneHistoryEntity?

    @Query("SELECT * FROM sport_multipliers ORDER BY sport_key ASC")
    suspend fun getAllSportMultipliers(): List<SportMultiplierEntity>

    @Query("SELECT * FROM sport_multipliers ORDER BY sport_key ASC")
    fun observeAllSportMultipliers(): Flow<List<SportMultiplierEntity>>

    @Query("SELECT * FROM sport_multipliers WHERE sport_key = :sportKey")
    suspend fun getSportMultiplier(sportKey: String): SportMultiplierEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSportMultipliers(items: List<SportMultiplierEntity>)

    @Query("SELECT * FROM sync_state WHERE id = 1")
    suspend fun getSyncState(): SyncStateEntity?

    @Query("SELECT * FROM sync_state WHERE id = 1")
    fun observeSyncState(): Flow<SyncStateEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncState(state: SyncStateEntity)

    @Query(
        """
        INSERT OR IGNORE INTO sync_state (id, imported_fit_count)
        VALUES (1, 0)
        """,
    )
    suspend fun ensureSyncStateRow()

    @Query(
        """
        UPDATE sync_state
        SET earliest_dirty_date = CASE
            WHEN earliest_dirty_date IS NULL OR :localDate < earliest_dirty_date THEN :localDate
            ELSE earliest_dirty_date
        END
        WHERE id = 1
        """,
    )
    suspend fun markDirtyDate(localDate: String)

    @Query(
        """
        UPDATE sync_state
        SET earliest_dirty_date = NULL,
            last_recompute_date = :recomputeDate,
            imported_fit_count = imported_fit_count + :importedDelta,
            last_pull_utc = COALESCE(:lastPullUtc, last_pull_utc)
        WHERE id = 1
        """,
    )
    suspend fun markRecomputed(
        recomputeDate: String,
        importedDelta: Int,
        lastPullUtc: Long?,
    )
}
