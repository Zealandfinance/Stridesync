package nz.stridesync.fit

import nz.stridesync.core.database.SexCoefficientBand
import nz.stridesync.core.database.entity.ActivityEntity
import nz.stridesync.core.database.entity.ActivityQuarterEntity
import nz.stridesync.core.database.entity.ActivityStreamBlobEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.core.database.entity.SportMultiplierEntity

data class FitImportConfig(
    val sourcePriority: Int = 1,
    val garminActivityId: String? = null,
    val garminSummaryId: String? = null,
    val title: String? = null,
    val defaultUtcOffsetMinutes: Int = 0,
    val targetSampleIntervalS: Int = 1,
    val restingHrBpm: Int = 55,
    val lthrBpm: Int? = null,
    val maxHrBpm: Int? = null,
    val sexBand: SexCoefficientBand = SexCoefficientBand.NEUTRAL,
    val easyPaceSecPerKm: Double? = null,
    val thresholdSpeedMps: Double? = null,
    val sportMultipliersByKey: Map<String, SportMultiplierEntity> = emptyMap(),
)

data class ImportedFitActivity(
    val activity: ActivityEntity,
    val quarters: List<ActivityQuarterEntity>,
    val streamBlob: ActivityStreamBlobEntity?,
    val zonesTargetMaxHrBpm: Int?,
    val zonesTargetLthrBpm: Int?,
    val pbCandidates: List<PersonalRecordEntity>,
)

sealed interface FitParseResult {
    data class Success(val payload: ImportedFitActivity) : FitParseResult
    data class IgnoredNonActivity(val fileType: String) : FitParseResult
    data class Failure(val reason: String, val cause: Throwable? = null) : FitParseResult
}
