package nz.stridesync.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import nz.stridesync.core.database.FormCollapseConf
import nz.stridesync.core.database.LoadQuality

/**
 * 4. activities (canonical merged activity table)
 */
@Entity(
    tableName = "activities",
    foreignKeys = [
        ForeignKey(
            entity = SportMultiplierEntity::class,
            parentColumns = ["sport_key"],
            childColumns = ["sport_key"],
        ),
    ],
    indices = [
        Index(name = "idx_activities_local_date", value = ["local_date"], orders = [Index.Order.DESC]),
        Index(name = "idx_activities_garmin_id", value = ["garmin_activity_id"], unique = true),
        Index(name = "idx_activities_fit_sha256", value = ["fit_sha256"], unique = true),
        Index(name = "idx_activities_sport_key", value = ["sport_key"]),
    ],
)
data class ActivityEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "garmin_activity_id")
    val garminActivityId: String? = null,
    @ColumnInfo(name = "garmin_summary_id")
    val garminSummaryId: String? = null,
    @ColumnInfo(name = "fit_sha256")
    val fitSha256: String? = null,
    @ColumnInfo(name = "source_priority")
    val sourcePriority: Int,
    @ColumnInfo(name = "sport_key")
    val sportKey: String,
    @ColumnInfo(name = "sub_sport")
    val subSport: String? = null,
    @ColumnInfo(name = "start_epoch_utc")
    val startEpochUtc: Long,
    @ColumnInfo(name = "utc_offset_minutes")
    val utcOffsetMinutes: Int,
    @ColumnInfo(name = "local_date")
    val localDate: String,
    @ColumnInfo(name = "duration_active_s")
    val durationActiveS: Int,
    @ColumnInfo(name = "duration_elapsed_s")
    val durationElapsedS: Int,
    @ColumnInfo(name = "distance_m", defaultValue = "0")
    val distanceM: Double = 0.0,
    @ColumnInfo(name = "elevation_gain_m")
    val elevationGainM: Double? = null,
    @ColumnInfo(name = "elevation_loss_m")
    val elevationLossM: Double? = null,
    @ColumnInfo(name = "surface_factor_override")
    val surfaceFactorOverride: Double? = null,
    @ColumnInfo(name = "avg_hr")
    val avgHr: Double? = null,
    @ColumnInfo(name = "max_hr")
    val maxHr: Double? = null,
    @ColumnInfo(name = "avg_pace_s_per_km")
    val avgPaceSecPerKm: Double? = null,
    @ColumnInfo(name = "gap_pace_s_per_km")
    val gapPaceSecPerKm: Double? = null,
    @ColumnInfo(name = "avg_cadence_spm")
    val avgCadenceSpm: Double? = null,
    @ColumnInfo(name = "avg_gct_ms")
    val avgGctMs: Double? = null,
    @ColumnInfo(name = "avg_vo_mm")
    val avgVoMm: Double? = null,
    @ColumnInfo(name = "avg_temp_c")
    val avgTempC: Double? = null,
    @ColumnInfo(name = "garmin_epoc_load")
    val garminEpocLoad: Double? = null,
    @ColumnInfo(name = "garmin_aerobic_te")
    val garminAerobicTe: Double? = null,
    @ColumnInfo(name = "garmin_anaerobic_te")
    val garminAnaerobicTe: Double? = null,
    @ColumnInfo(name = "has_streams", defaultValue = "0")
    val hasStreams: Boolean = false,
    @ColumnInfo(name = "has_running_dynamics", defaultValue = "0")
    val hasRunningDynamics: Boolean = false,
    @ColumnInfo(name = "load_quality")
    val loadQuality: LoadQuality,
    @ColumnInfo(name = "engine_load_raw", defaultValue = "0")
    val engineLoadRaw: Double = 0.0,
    @ColumnInfo(name = "chassis_load", defaultValue = "0")
    val chassisLoad: Double = 0.0,
    @ColumnInfo(name = "low_aer_load", defaultValue = "0")
    val lowAerLoad: Double = 0.0,
    @ColumnInfo(name = "high_aer_load", defaultValue = "0")
    val highAerLoad: Double = 0.0,
    @ColumnInfo(name = "anaer_load", defaultValue = "0")
    val anaerLoad: Double = 0.0,
    @ColumnInfo(name = "is_steady_state", defaultValue = "0")
    val isSteadyState: Boolean = false,
    @ColumnInfo(name = "efficiency_factor")
    val efficiencyFactor: Double? = null,
    @ColumnInfo(name = "decoupling_pct")
    val decouplingPct: Double? = null,
    @ColumnInfo(name = "heat_confounder", defaultValue = "0")
    val heatConfounder: Boolean = false,
    @ColumnInfo(name = "form_collapse_flag", defaultValue = "0")
    val formCollapseFlag: Boolean = false,
    @ColumnInfo(name = "form_collapse_conf", defaultValue = "'NONE'")
    val formCollapseConf: FormCollapseConf = FormCollapseConf.NONE,
    @ColumnInfo(name = "excluded_from_baseline", defaultValue = "0")
    val excludedFromBaseline: Boolean = false,
)

/**
 * 5. activity_quarters (Q1..Q4 summaries)
 */
@Entity(
    tableName = "activity_quarters",
    primaryKeys = ["activity_id", "quarter_index"],
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ActivityQuarterEntity(
    @ColumnInfo(name = "activity_id")
    val activityId: String,
    @ColumnInfo(name = "quarter_index")
    val quarterIndex: Int,
    @ColumnInfo(name = "avg_hr")
    val avgHr: Double? = null,
    @ColumnInfo(name = "avg_pace_s_per_km")
    val avgPaceSecPerKm: Double? = null,
    @ColumnInfo(name = "avg_cadence_spm")
    val avgCadenceSpm: Double? = null,
    @ColumnInfo(name = "avg_gct_ms")
    val avgGctMs: Double? = null,
    @ColumnInfo(name = "avg_vo_mm")
    val avgVoMm: Double? = null,
    @ColumnInfo(name = "avg_grade_pct")
    val avgGradePct: Double? = null,
)

/**
 * 6. activity_stream_blobs (GZIP_COL_F32_V1 columnar streams)
 */
@Entity(
    tableName = "activity_stream_blobs",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activity_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ActivityStreamBlobEntity(
    @PrimaryKey
    @ColumnInfo(name = "activity_id")
    val activityId: String,
    @ColumnInfo(name = "sample_interval_s")
    val sampleIntervalS: Int,
    @ColumnInfo(name = "codec")
    val codec: String = "GZIP_COL_F32_V1",
    @ColumnInfo(name = "blob", typeAffinity = ColumnInfo.BLOB)
    val blob: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ActivityStreamBlobEntity) return false
        return activityId == other.activityId &&
            sampleIntervalS == other.sampleIntervalS &&
            codec == other.codec &&
            blob.contentEquals(other.blob)
    }

    override fun hashCode(): Int {
        var result = activityId.hashCode()
        result = 31 * result + sampleIntervalS
        result = 31 * result + codec.hashCode()
        result = 31 * result + blob.contentHashCode()
        return result
    }
}
