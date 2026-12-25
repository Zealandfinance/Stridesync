package nz.stridesync.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import nz.stridesync.core.database.DbDatePrecision
import nz.stridesync.core.database.PersonalRecordEntryKind
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.RaceEventSource
import nz.stridesync.core.database.RaceEventStatus

/**
 * 13. race_events
 */
@Entity(
    tableName = "race_events",
    foreignKeys = [
        ForeignKey(
            entity = TrainingPlanEntity::class,
            parentColumns = ["id"],
            childColumns = ["plan_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = SportMultiplierEntity::class,
            parentColumns = ["sport_key"],
            childColumns = ["sport_key"],
        ),
    ],
    indices = [
        Index(name = "idx_race_events_date", value = ["status", "event_date_local"]),
        Index(name = "idx_race_events_plan", value = ["plan_id"]),
        Index(name = "idx_race_events_sport", value = ["sport_key"]),
    ],
)
data class RaceEventEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "plan_id")
    val planId: String? = null,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "event_date_local")
    val eventDateLocal: String,
    @ColumnInfo(name = "distance_m")
    val distanceM: Int,
    @ColumnInfo(name = "elevation_gain_m")
    val elevationGainM: Double? = null,
    @ColumnInfo(name = "sport_key", defaultValue = "'ROAD_RUN'")
    val sportKey: String = "ROAD_RUN",
    @ColumnInfo(name = "priority")
    val priority: String,
    @ColumnInfo(name = "b_mode")
    val bMode: String? = null,
    @ColumnInfo(name = "goal_time_s")
    val goalTimeS: Int? = null,
    @ColumnInfo(name = "source", defaultValue = "'MANUAL'")
    val source: RaceEventSource = RaceEventSource.MANUAL,
    @ColumnInfo(name = "garmin_event_ref")
    val garminEventRef: String? = null,
    @ColumnInfo(name = "taper_days_computed")
    val taperDaysComputed: Int,
    @ColumnInfo(name = "taper_days_override")
    val taperDaysOverride: Int? = null,
    @ColumnInfo(name = "recovery_days_computed")
    val recoveryDaysComputed: Int,
    @ColumnInfo(name = "recovery_days_override")
    val recoveryDaysOverride: Int? = null,
    @ColumnInfo(name = "status", defaultValue = "'UPCOMING'")
    val status: RaceEventStatus = RaceEventStatus.UPCOMING,
    @ColumnInfo(name = "linked_activity_id")
    val linkedActivityId: String? = null,
    @ColumnInfo(name = "post_race_recal_flag", defaultValue = "0")
    val postRaceRecalFlag: Boolean = false,
)

/**
 * 14. fitness_test_results
 */
@Entity(
    tableName = "fitness_test_results",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["linked_activity_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(
            name = "idx_tests_type_date",
            value = ["test_type", "performed_local_date"],
            orders = [Index.Order.ASC, Index.Order.DESC],
        ),
        Index(name = "idx_tests_activity", value = ["linked_activity_id"]),
    ],
)
data class FitnessTestResultEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "test_type")
    val testType: String,
    @ColumnInfo(name = "performed_local_date")
    val performedLocalDate: String,
    @ColumnInfo(name = "linked_activity_id")
    val linkedActivityId: String? = null,
    @ColumnInfo(name = "finish_time_s")
    val finishTimeS: Double? = null,
    @ColumnInfo(name = "distance_m")
    val distanceM: Double? = null,
    @ColumnInfo(name = "beep_level")
    val beepLevel: Int? = null,
    @ColumnInfo(name = "beep_shuttle")
    val beepShuttle: Int? = null,
    @ColumnInfo(name = "avg_hr_bpm")
    val avgHrBpm: Double? = null,
    @ColumnInfo(name = "splits_json")
    val splitsJson: String? = null,
    @ColumnInfo(name = "estimated_vo2max")
    val estimatedVo2max: Double? = null,
    @ColumnInfo(name = "estimated_vdot")
    val estimatedVdot: Double? = null,
    @ColumnInfo(name = "turn_adjusted_speed_mps")
    val turnAdjustedSpeedMps: Double? = null,
    @ColumnInfo(name = "noise_flag", defaultValue = "0")
    val noiseFlag: Boolean = false,
    @ColumnInfo(name = "surface", defaultValue = "'ROAD'")
    val surface: String = "ROAD",
    @ColumnInfo(name = "footwear_note")
    val footwearNote: String? = null,
    @ColumnInfo(name = "temp_c")
    val tempC: Double? = null,
    @ColumnInfo(name = "wind_note")
    val windNote: String? = null,
    @ColumnInfo(name = "notes")
    val notes: String? = null,
)

/**
 * 15. personal_records
 */
@Entity(
    tableName = "personal_records",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["linked_activity_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(
            name = "idx_records_key_status",
            value = ["record_key", "status", "value_numeric"],
            orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.ASC],
        ),
        Index(name = "idx_records_activity", value = ["linked_activity_id"]),
    ],
)
data class PersonalRecordEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "record_key")
    val recordKey: PersonalRecordKey,
    @ColumnInfo(name = "custom_distance_m")
    val customDistanceM: Double? = null,
    @ColumnInfo(name = "value_numeric")
    val valueNumeric: Double,
    @ColumnInfo(name = "date_precision", defaultValue = "'EXACT'")
    val datePrecision: DbDatePrecision = DbDatePrecision.EXACT,
    @ColumnInfo(name = "date_label")
    val dateLabel: String,
    @ColumnInfo(name = "sort_epoch_utc")
    val sortEpochUtc: Long,
    @ColumnInfo(name = "entry_kind")
    val entryKind: PersonalRecordEntryKind,
    @ColumnInfo(name = "surface", defaultValue = "'ROAD'")
    val surface: String = "ROAD",
    @ColumnInfo(name = "event_or_route_name")
    val eventOrRouteName: String? = null,
    @ColumnInfo(name = "linked_activity_id")
    val linkedActivityId: String? = null,
    @ColumnInfo(name = "status", defaultValue = "'CONFIRMED'")
    val status: PersonalRecordStatus = PersonalRecordStatus.CONFIRMED,
    @ColumnInfo(name = "is_gps_suspect", defaultValue = "0")
    val isGpsSuspect: Boolean = false,
    @ColumnInfo(name = "is_current_anchor", defaultValue = "0")
    val isCurrentAnchor: Boolean = false,
    @ColumnInfo(name = "notes")
    val notes: String? = null,
)

/**
 * 16. test_schedules
 */
@Entity(tableName = "test_schedules")
data class TestScheduleEntity(
    @PrimaryKey
    @ColumnInfo(name = "test_type")
    val testType: String,
    @ColumnInfo(name = "enabled", defaultValue = "1")
    val enabled: Boolean = true,
    @ColumnInfo(name = "retest_interval_days")
    val retestIntervalDays: Int,
    @ColumnInfo(name = "last_reminded_date")
    val lastRemindedDate: String? = null,
)
