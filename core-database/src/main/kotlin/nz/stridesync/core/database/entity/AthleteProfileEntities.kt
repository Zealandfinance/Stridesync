package nz.stridesync.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import nz.stridesync.core.database.PersonaTrack
import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.UnitSystem

/**
 * 1. athlete_profile (singleton row id = 1)
 */
@Entity(tableName = "athlete_profile")
data class AthleteProfileEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int = 1,
    @ColumnInfo(name = "persona_track")
    val personaTrack: PersonaTrack,
    @ColumnInfo(name = "sex_coefficient_band", defaultValue = "'NEUTRAL'")
    val sexCoefficientBand: SexCoefficientBand = SexCoefficientBand.NEUTRAL,
    @ColumnInfo(name = "age_years")
    val ageYears: Int? = null,
    @ColumnInfo(name = "maf_modifier", defaultValue = "0")
    val mafModifier: Int = 0,
    @ColumnInfo(name = "unit_system", defaultValue = "'METRIC'")
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    @ColumnInfo(name = "lthr_bpm")
    val lthrBpm: Int? = null,
    @ColumnInfo(name = "max_hr_bpm")
    val maxHrBpm: Int? = null,
    @ColumnInfo(name = "resting_hr_baseline")
    val restingHrBaseline: Int? = null,
    @ColumnInfo(name = "easy_pace_s_per_km")
    val easyPaceSecPerKm: Double? = null,
    @ColumnInfo(name = "hr_anchor_source", defaultValue = "'GARMIN'")
    val hrAnchorSource: String = "GARMIN",
    @ColumnInfo(name = "pending_max_hr_bpm")
    val pendingMaxHrBpm: Int? = null,
    @ColumnInfo(name = "pending_max_hr_act_id")
    val pendingMaxHrActId: String? = null,
    @ColumnInfo(name = "microcycle_length_days", defaultValue = "7")
    val microcycleLengthDays: Int = 7,
    @ColumnInfo(name = "run_days_per_cycle", defaultValue = "4")
    val runDaysPerCycle: Int = 4,
    @ColumnInfo(name = "pinned_day_rules_json", defaultValue = "'[]'")
    val pinnedDayRulesJson: String = "[]",
    @ColumnInfo(name = "active_method_id", defaultValue = "'AUTO'")
    val activeMethodId: String = "AUTO",
    @ColumnInfo(name = "norwegian_opt_in", defaultValue = "0")
    val norwegianOptIn: Boolean = false,
    @ColumnInfo(name = "coach_narrator_enabled", defaultValue = "0")
    val coachNarratorEnabled: Boolean = false,
    @ColumnInfo(name = "seeded_ctl_estimate")
    val seededCtlEstimate: Double? = null,
    @ColumnInfo(name = "updated_utc")
    val updatedUtc: Long,
)

/**
 * 2. hr_zone_history
 */
@Entity(
    tableName = "hr_zone_history",
    indices = [
        Index(
            name = "idx_hr_zone_date",
            value = ["effective_from_local"],
            orders = [Index.Order.DESC],
        ),
    ],
)
data class HrZoneHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0,
    @ColumnInfo(name = "effective_from_local")
    val effectiveFromLocal: String,
    @ColumnInfo(name = "lthr_bpm")
    val lthrBpm: Int? = null,
    @ColumnInfo(name = "max_hr_bpm")
    val maxHrBpm: Int? = null,
    @ColumnInfo(name = "resting_hr_bpm")
    val restingHrBpm: Int? = null,
    @ColumnInfo(name = "source")
    val source: String,
)

/**
 * 3. sport_multipliers
 */
@Entity(tableName = "sport_multipliers")
data class SportMultiplierEntity(
    @PrimaryKey
    @ColumnInfo(name = "sport_key")
    val sportKey: String,
    @ColumnInfo(name = "label")
    val label: String,
    @ColumnInfo(name = "engine_weight")
    val engineWeight: Double,
    @ColumnInfo(name = "chassis_weight")
    val chassisWeight: Double,
    @ColumnInfo(name = "default_surface_factor")
    val defaultSurfaceFactor: Double,
    @ColumnInfo(name = "counts_as_run_km", defaultValue = "0")
    val countsAsRunKm: Boolean = false,
)

/**
 * 12. sync_state (singleton row id = 1)
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int = 1,
    @ColumnInfo(name = "last_pull_utc")
    val lastPullUtc: Long? = null,
    @ColumnInfo(name = "last_recompute_date")
    val lastRecomputeDate: String? = null,
    @ColumnInfo(name = "earliest_dirty_date")
    val earliestDirtyDate: String? = null,
    @ColumnInfo(name = "imported_fit_count", defaultValue = "0")
    val importedFitCount: Int = 0,
)
