package nz.stridesync.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import nz.stridesync.core.database.entity.InsightFlashcardEntity
import nz.stridesync.core.database.entity.PlannedWorkoutEntity
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.core.database.entity.TrainingPlanEntity

@Dao
interface PlanningAndEventsDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrainingPlan(plan: TrainingPlanEntity)

    @Query("SELECT * FROM training_plans WHERE is_active = 1 LIMIT 1")
    suspend fun getActiveTrainingPlan(): TrainingPlanEntity?

    @Query("SELECT * FROM training_plans WHERE is_active = 1 LIMIT 1")
    fun observeActiveTrainingPlan(): Flow<TrainingPlanEntity?>

    @Query("UPDATE training_plans SET is_active = 0 WHERE is_active = 1 AND id != :activePlanId")
    suspend fun deactivateOtherPlans(activePlanId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlannedWorkouts(workouts: List<PlannedWorkoutEntity>)

    @Query("SELECT * FROM planned_workouts WHERE id = :id LIMIT 1")
    suspend fun getPlannedWorkoutById(id: String): PlannedWorkoutEntity?

    @Query("SELECT * FROM planned_workouts WHERE id = :id LIMIT 1")
    fun observePlannedWorkoutById(id: String): Flow<PlannedWorkoutEntity?>

    @Query(
        """
        SELECT * FROM planned_workouts
        WHERE plan_id = :planId
          AND (scheduled_local_date IS NULL OR scheduled_local_date >= :fromLocalDate)
        ORDER BY scheduled_local_date ASC, sequence_order ASC
        """,
    )
    suspend fun getPlannedWorkoutsFrom(planId: String, fromLocalDate: String): List<PlannedWorkoutEntity>

    @Query(
        """
        SELECT * FROM planned_workouts
        WHERE plan_id = :planId
        ORDER BY scheduled_local_date ASC, sequence_order ASC
        """,
    )
    fun observePlannedWorkoutsForPlan(planId: String): Flow<List<PlannedWorkoutEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInsightFlashcards(cards: List<InsightFlashcardEntity>)

    @Query("DELETE FROM insight_flashcards WHERE created_local_date >= :fromLocalDate")
    suspend fun deleteFlashcardsFromDate(fromLocalDate: String)

    @Query("SELECT * FROM insight_flashcards ORDER BY created_local_date DESC")
    suspend fun getInsightFlashcards(): List<InsightFlashcardEntity>

    @Query("SELECT * FROM insight_flashcards ORDER BY created_local_date DESC")
    fun observeInsightFlashcards(): Flow<List<InsightFlashcardEntity>>

    @Query("UPDATE insight_flashcards SET dismissed = :dismissed WHERE id = :id")
    suspend fun setFlashcardDismissed(id: String, dismissed: Boolean)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRaceEvent(event: RaceEventEntity)

    @Query("SELECT * FROM race_events WHERE id = :id LIMIT 1")
    suspend fun getRaceEventById(id: String): RaceEventEntity?

    @Query("SELECT * FROM race_events WHERE status = 'UPCOMING' ORDER BY event_date_local ASC")
    suspend fun getUpcomingRaceEvents(): List<RaceEventEntity>

    @Query("SELECT * FROM race_events WHERE status = 'UPCOMING' ORDER BY event_date_local ASC")
    fun observeUpcomingRaceEvents(): Flow<List<RaceEventEntity>>

    @Query("SELECT * FROM race_events WHERE status != 'CANCELLED' ORDER BY event_date_local ASC")
    fun observeAllActiveRaceEvents(): Flow<List<RaceEventEntity>>

    @Query("DELETE FROM race_events WHERE id = :id")
    suspend fun deleteRaceEventById(id: String)

    @Query(
        """
        DELETE FROM planned_workouts
        WHERE plan_id = :planId
          AND status = 'QUEUED'
          AND (scheduled_local_date IS NULL OR scheduled_local_date >= :fromLocalDate)
        """,
    )
    suspend fun deleteQueuedWorkoutsFrom(planId: String, fromLocalDate: String)

    @Query(
        """
        SELECT * FROM planned_workouts
        WHERE plan_id = :planId
        ORDER BY scheduled_local_date ASC, sequence_order ASC
        """,
    )
    suspend fun getAllWorkoutsForPlan(planId: String): List<PlannedWorkoutEntity>
}
