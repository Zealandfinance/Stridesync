package nz.stridesync.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import nz.stridesync.core.database.InsightCategory
import nz.stridesync.core.database.InsightSeverity
import nz.stridesync.core.database.PlannedWorkoutStatus
import nz.stridesync.core.database.WorkoutPhase

/**
 * 9. training_plans
 */
@Entity(tableName = "training_plans")
data class TrainingPlanEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "method_id")
    val methodId: String,
    @ColumnInfo(name = "phase_json")
    val phaseJson: String,
    @ColumnInfo(name = "start_local_date")
    val startLocalDate: String,
    @ColumnInfo(name = "end_local_date")
    val endLocalDate: String,
    @ColumnInfo(name = "microcycle_length_days")
    val microcycleLengthDays: Int,
    @ColumnInfo(name = "is_active", defaultValue = "1")
    val isActive: Boolean = true,
)

/**
 * 10. planned_workouts
 */
@Entity(
    tableName = "planned_workouts",
    foreignKeys = [
        ForeignKey(
            entity = TrainingPlanEntity::class,
            parentColumns = ["id"],
            childColumns = ["plan_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RaceEventEntity::class,
            parentColumns = ["id"],
            childColumns = ["linked_event_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(
            name = "idx_planned_status_date",
            value = ["plan_id", "status", "scheduled_local_date"],
        ),
        Index(
            name = "idx_planned_linked_event",
            value = ["linked_event_id"],
        ),
    ],
)
data class PlannedWorkoutEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "plan_id")
    val planId: String,
    @ColumnInfo(name = "microcycle_index")
    val microcycleIndex: Int,
    @ColumnInfo(name = "sequence_order")
    val sequenceOrder: Int,
    @ColumnInfo(name = "is_deload_cycle", defaultValue = "0")
    val isDeloadCycle: Boolean = false,
    @ColumnInfo(name = "phase")
    val phase: WorkoutPhase,
    @ColumnInfo(name = "scheduled_local_date")
    val scheduledLocalDate: String? = null,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "rationale_code")
    val rationaleCode: String,
    @ColumnInfo(name = "target_bucket")
    val targetBucket: String,
    @ColumnInfo(name = "target_system")
    val targetSystem: String,
    @ColumnInfo(name = "steps_json")
    val stepsJson: String,
    @ColumnInfo(name = "expected_engine_load")
    val expectedEngineLoad: Double,
    @ColumnInfo(name = "expected_chassis_load")
    val expectedChassisLoad: Double,
    @ColumnInfo(name = "status")
    val status: PlannedWorkoutStatus,
    @ColumnInfo(name = "pivoted_from_id")
    val pivotedFromId: String? = null,
    @ColumnInfo(name = "pivot_reason_code")
    val pivotReasonCode: String? = null,
    @ColumnInfo(name = "garmin_workout_id")
    val garminWorkoutId: String? = null,
    @ColumnInfo(name = "linked_activity_id")
    val linkedActivityId: String? = null,
    @ColumnInfo(name = "linked_event_id")
    val linkedEventId: String? = null,
)

/**
 * 11. insight_flashcards
 */
@Entity(tableName = "insight_flashcards")
data class InsightFlashcardEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "created_local_date")
    val createdLocalDate: String,
    @ColumnInfo(name = "persona_track")
    val personaTrack: String,
    @ColumnInfo(name = "category")
    val category: InsightCategory,
    @ColumnInfo(name = "severity")
    val severity: InsightSeverity,
    @ColumnInfo(name = "metric_snapshot_json")
    val metricSnapshotJson: String,
    @ColumnInfo(name = "template_headline")
    val templateHeadline: String,
    @ColumnInfo(name = "template_body")
    val templateBody: String,
    @ColumnInfo(name = "narrator_override_body")
    val narratorOverrideBody: String? = null,
    @ColumnInfo(name = "narrator_model_tag")
    val narratorModelTag: String? = null,
    @ColumnInfo(name = "dismissed", defaultValue = "0")
    val dismissed: Boolean = false,
)
