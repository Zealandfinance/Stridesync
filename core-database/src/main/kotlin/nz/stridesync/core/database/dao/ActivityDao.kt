package nz.stridesync.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.ActivityQuarterEntity
import nz.stridesync.core.database.entity.ActivityStreamBlobEntity

@Dao
interface ActivityDao {

    @Query("SELECT * FROM activities WHERE id = :id")
    suspend fun findById(id: String): ActivityEntity?

    @Query("SELECT * FROM activities WHERE garmin_activity_id = :garminActivityId LIMIT 1")
    suspend fun findByGarminActivityId(garminActivityId: String): ActivityEntity?

    @Query("SELECT * FROM activities WHERE fit_sha256 = :fitSha256 LIMIT 1")
    suspend fun findByFitSha256(fitSha256: String): ActivityEntity?

    @Query(
        """
        SELECT * FROM activities
        WHERE sport_key = :sportKey
          AND start_epoch_utc BETWEEN :minStartEpochUtc AND :maxStartEpochUtc
        """,
    )
    suspend fun findFuzzyCandidates(
        sportKey: String,
        minStartEpochUtc: Long,
        maxStartEpochUtc: Long,
    ): List<ActivityEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertActivity(activity: ActivityEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertActivities(activities: List<ActivityEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQuarters(quarters: List<ActivityQuarterEntity>)

    @Query("SELECT * FROM activity_quarters WHERE activity_id = :activityId ORDER BY quarter_index ASC")
    suspend fun getQuartersForActivity(activityId: String): List<ActivityQuarterEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStreamBlob(blob: ActivityStreamBlobEntity)

    @Query("SELECT * FROM activity_stream_blobs WHERE activity_id = :activityId")
    suspend fun getStreamBlob(activityId: String): ActivityStreamBlobEntity?

    @Query("SELECT * FROM activities WHERE local_date >= :fromLocalDate ORDER BY local_date ASC, start_epoch_utc ASC")
    suspend fun getActivitiesFromDate(fromLocalDate: String): List<ActivityEntity>

    @Query("SELECT * FROM activities ORDER BY local_date ASC, start_epoch_utc ASC")
    suspend fun getAllActivitiesOrdered(): List<ActivityEntity>

    @Query("SELECT * FROM activities ORDER BY local_date DESC, start_epoch_utc DESC")
    fun observeActivities(): Flow<List<ActivityEntity>>

    @Query(
        """
        SELECT aq.* FROM activity_quarters aq
        INNER JOIN activities a ON a.id = aq.activity_id
        WHERE a.duration_active_s >= 1800
        ORDER BY a.local_date DESC, a.start_epoch_utc DESC, aq.quarter_index ASC
        """,
    )
    fun observeQuartersForLongActivities(): Flow<List<ActivityQuarterEntity>>

    @Query("SELECT * FROM activity_stream_blobs WHERE activity_id IN (:activityIds)")
    suspend fun getStreamBlobsForActivities(activityIds: List<String>): List<ActivityStreamBlobEntity>

    @Query("DELETE FROM activities WHERE id = :id")
    suspend fun deleteActivityById(id: String)

    @Query(
        """
        SELECT COALESCE(SUM(a.distance_m), 0.0) / 1000.0
        FROM activities a
        INNER JOIN sport_multipliers sm ON sm.sport_key = a.sport_key
        WHERE sm.counts_as_run_km = 1
          AND a.local_date BETWEEN :startLocalDate AND :endLocalDate
        """,
    )
    suspend fun getRunKmInWindow(startLocalDate: String, endLocalDate: String): Double
}
