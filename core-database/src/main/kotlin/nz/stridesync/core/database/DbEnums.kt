package nz.stridesync.core.database

import androidx.room.TypeConverter

enum class PersonaTrack {
    ENGINE_BUILDER,
    TIME_GOAL,
}

enum class SexCoefficientBand {
    MALE,
    FEMALE,
    NEUTRAL,
}

enum class UnitSystem {
    METRIC,
    IMPERIAL,
}

enum class LoadQuality {
    STREAM_EXACT,
    SUMMARY_EST,
    GARMIN_PROXY,
    LOW_CONF,
}

enum class FormCollapseConf {
    NONE,
    BASIC_WRIST,
    FULL_DYNAMICS,
}

enum class WellnessReadinessBand {
    READY,
    CAUTION,
    REST,
}

enum class BaselineConfidence {
    LOW,
    MED,
    HIGH,
}

enum class WorkoutPhase {
    BASE,
    BUILD,
    PEAK,
    B_BIG_WEEK,
    TAPER,
    RACE,
    POST_RACE_RECOVERY,
    REVERSE_TAPER,
    TEST_DAY,
}

enum class PlannedWorkoutStatus {
    QUEUED,
    PUSHED,
    COMPLETED,
    PIVOTED,
    SKIPPED,
}

enum class InsightCategory {
    MISMATCH,
    DECOUPLING,
    MAF,
    DYNAMICS,
    PIVOT,
    MYTH,
}

enum class InsightSeverity {
    INFO,
    TIP,
    CAUTION,
    ALERT,
}

enum class RaceEventSource {
    MANUAL,
    ICS_IMPORT,
    GPX_COURSE,
    GARMIN_SYNC,
}

enum class RaceEventStatus {
    UPCOMING,
    COMPLETED,
    CANCELLED,
}

enum class PersonalRecordKey {
    D_400M,
    D_1K,
    D_1MI,
    D_2_4K,
    D_5K,
    D_10K,
    D_15K,
    D_HM,
    D_30K,
    D_MARATHON,
    CUSTOM,
    MAX_DIST_M,
    MAX_DUR_S,
    MAX_ELEV_M,
    MAX_7D_KM,
}

enum class DbDatePrecision {
    EXACT,
    MONTH,
    YEAR,
}

enum class PersonalRecordEntryKind {
    OFFICIAL_RACE,
    TRAINING_SEGMENT,
    MANUAL,
    TEST_RESULT,
}

enum class PersonalRecordStatus {
    CONFIRMED,
    CANDIDATE,
    IGNORED,
}

class DbTypeConverters {
    @TypeConverter fun fromPersonaTrack(v: PersonaTrack): String = v.name
    @TypeConverter fun toPersonaTrack(v: String): PersonaTrack = PersonaTrack.valueOf(v)

    @TypeConverter fun fromSexBand(v: SexCoefficientBand): String = v.name
    @TypeConverter fun toSexBand(v: String): SexCoefficientBand = SexCoefficientBand.valueOf(v)

    @TypeConverter fun fromUnitSystem(v: UnitSystem): String = v.name
    @TypeConverter fun toUnitSystem(v: String): UnitSystem = UnitSystem.valueOf(v)

    @TypeConverter fun fromLoadQuality(v: LoadQuality): String = v.name
    @TypeConverter fun toLoadQuality(v: String): LoadQuality = LoadQuality.valueOf(v)

    @TypeConverter fun fromFormCollapseConf(v: FormCollapseConf): String = v.name
    @TypeConverter fun toFormCollapseConf(v: String): FormCollapseConf = FormCollapseConf.valueOf(v)

    @TypeConverter fun fromWellnessReadinessBand(v: WellnessReadinessBand?): String? = v?.name
    @TypeConverter fun toWellnessReadinessBand(v: String?): WellnessReadinessBand? =
        v?.let { WellnessReadinessBand.valueOf(it) }

    @TypeConverter fun fromBaselineConfidence(v: BaselineConfidence): String = v.name
    @TypeConverter fun toBaselineConfidence(v: String): BaselineConfidence = BaselineConfidence.valueOf(v)

    @TypeConverter fun fromWorkoutPhase(v: WorkoutPhase): String = v.name
    @TypeConverter fun toWorkoutPhase(v: String): WorkoutPhase = WorkoutPhase.valueOf(v)

    @TypeConverter fun fromPlannedWorkoutStatus(v: PlannedWorkoutStatus): String = v.name
    @TypeConverter fun toPlannedWorkoutStatus(v: String): PlannedWorkoutStatus = PlannedWorkoutStatus.valueOf(v)

    @TypeConverter fun fromInsightCategory(v: InsightCategory): String = v.name
    @TypeConverter fun toInsightCategory(v: String): InsightCategory = InsightCategory.valueOf(v)

    @TypeConverter fun fromInsightSeverity(v: InsightSeverity): String = v.name
    @TypeConverter fun toInsightSeverity(v: String): InsightSeverity = InsightSeverity.valueOf(v)

    @TypeConverter fun fromRaceEventSource(v: RaceEventSource): String = v.name
    @TypeConverter fun toRaceEventSource(v: String): RaceEventSource = RaceEventSource.valueOf(v)

    @TypeConverter fun fromRaceEventStatus(v: RaceEventStatus): String = v.name
    @TypeConverter fun toRaceEventStatus(v: String): RaceEventStatus = RaceEventStatus.valueOf(v)

    @TypeConverter fun fromPersonalRecordKey(v: PersonalRecordKey): String = v.name
    @TypeConverter fun toPersonalRecordKey(v: String): PersonalRecordKey = PersonalRecordKey.valueOf(v)

    @TypeConverter fun fromDbDatePrecision(v: DbDatePrecision): String = v.name
    @TypeConverter fun toDbDatePrecision(v: String): DbDatePrecision = DbDatePrecision.valueOf(v)

    @TypeConverter fun fromPersonalRecordEntryKind(v: PersonalRecordEntryKind): String = v.name
    @TypeConverter fun toPersonalRecordEntryKind(v: String): PersonalRecordEntryKind = PersonalRecordEntryKind.valueOf(v)

    @TypeConverter fun fromPersonalRecordStatus(v: PersonalRecordStatus): String = v.name
    @TypeConverter fun toPersonalRecordStatus(v: String): PersonalRecordStatus = PersonalRecordStatus.valueOf(v)
}
