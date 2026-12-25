package nz.stridesync.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import nz.stridesync.core.database.BaselineConfidence
import nz.stridesync.core.database.WellnessReadinessBand

/**
 * 7. daily_wellness
 */
@Entity(tableName = "daily_wellness")
data class DailyWellnessEntity(
    @PrimaryKey
    @ColumnInfo(name = "local_date")
    val localDate: String,
    @ColumnInfo(name = "sleep_score")
    val sleepScore: Int? = null,
    @ColumnInfo(name = "sleep_duration_s")
    val sleepDurationS: Int? = null,
    @ColumnInfo(name = "hrv_nightly_ms")
    val hrvNightlyMs: Double? = null,
    @ColumnInfo(name = "hrv_7d_avg_ms")
    val hrv7dAvgMs: Double? = null,
    @ColumnInfo(name = "hrv_baseline_low")
    val hrvBaselineLow: Double? = null,
    @ColumnInfo(name = "hrv_baseline_high")
    val hrvBaselineHigh: Double? = null,
    @ColumnInfo(name = "resting_hr")
    val restingHr: Int? = null,
    @ColumnInfo(name = "stress_avg")
    val stressAvg: Int? = null,
    @ColumnInfo(name = "body_battery_high")
    val bodyBatteryHigh: Int? = null,
    @ColumnInfo(name = "garmin_readiness")
    val garminReadiness: Int? = null,
    @ColumnInfo(name = "readiness_composite")
    val readinessComposite: Int? = null,
    @ColumnInfo(name = "readiness_band")
    val readinessBand: WellnessReadinessBand? = null,
    @ColumnInfo(name = "illness_injury_manual", defaultValue = "0")
    val illnessInjuryManual: Boolean = false,
)

/**
 * 8. daily_load_series
 */
@Entity(tableName = "daily_load_series")
data class DailyLoadSeriesEntity(
    @PrimaryKey
    @ColumnInfo(name = "local_date")
    val localDate: String,
    @ColumnInfo(name = "engine_load_raw", defaultValue = "0")
    val engineLoadRaw: Double = 0.0,
    @ColumnInfo(name = "engine_abs_factor", defaultValue = "1.0")
    val engineAbsFactor: Double = 1.0,
    @ColumnInfo(name = "chassis_load", defaultValue = "0")
    val chassisLoad: Double = 0.0,
    @ColumnInfo(name = "engine_ctl", defaultValue = "0")
    val engineCtl: Double = 0.0,
    @ColumnInfo(name = "engine_atl", defaultValue = "0")
    val engineAtl: Double = 0.0,
    @ColumnInfo(name = "engine_atl_eff", defaultValue = "0")
    val engineAtlEff: Double = 0.0,
    @ColumnInfo(name = "engine_tsb_entering", defaultValue = "0")
    val engineTsbEntering: Double = 0.0,
    @ColumnInfo(name = "engine_tsb_eod", defaultValue = "0")
    val engineTsbEod: Double = 0.0,
    @ColumnInfo(name = "chassis_ctl", defaultValue = "0")
    val chassisCtl: Double = 0.0,
    @ColumnInfo(name = "chassis_atl", defaultValue = "0")
    val chassisAtl: Double = 0.0,
    @ColumnInfo(name = "chassis_tsb_entering", defaultValue = "0")
    val chassisTsbEntering: Double = 0.0,
    @ColumnInfo(name = "chassis_tsb_eod", defaultValue = "0")
    val chassisTsbEod: Double = 0.0,
    @ColumnInfo(name = "acwr_engine")
    val acwrEngine: Double? = null,
    @ColumnInfo(name = "acwr_chassis")
    val acwrChassis: Double? = null,
    @ColumnInfo(name = "low_aer_28d", defaultValue = "0")
    val lowAer28d: Double = 0.0,
    @ColumnInfo(name = "high_aer_28d", defaultValue = "0")
    val highAer28d: Double = 0.0,
    @ColumnInfo(name = "anaer_28d", defaultValue = "0")
    val anaer28d: Double = 0.0,
    @ColumnInfo(name = "mismatch_state", defaultValue = "'INSUFFICIENT_DATA'")
    val mismatchState: String = "INSUFFICIENT_DATA",
    @ColumnInfo(name = "baseline_confidence", defaultValue = "'LOW'")
    val baselineConfidence: BaselineConfidence = BaselineConfidence.LOW,
    @ColumnInfo(name = "maf_pace_s_per_km")
    val mafPaceSecPerKm: Double? = null,
)
