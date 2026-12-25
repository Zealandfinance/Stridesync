package nz.stridesync.engine.hr

/**
 * Priority source selected for 5-zone HR calculation.
 */
enum class HrAnchorSource {
    LTHR_FRIEL,
    HRR_KARVONEN,
    MAX_HR_PCT,
    PROMPT_MANUAL,
}

enum class HrZone {
    Z1,
    Z2,
    Z3,
    Z4,
    Z5,
}

enum class HrSubZone {
    Z1,
    Z2,
    Z3,
    Z4,
    Z5A,
    Z5B,
    Z5C,
}

data class HrZoneBand(
    val zone: HrZone,
    val minBpmInclusive: Int,
    val maxBpmInclusive: Int?,
)

data class HrAnchorResolution(
    val activeMaxHrBpm: Int?,
    val pendingMaxHrBpm: Int?,
    val activeLthrBpm: Int?,
    val activeRestingHrBpm: Int?,
    val anchorSource: HrAnchorSource,
    val zones: List<HrZoneBand>,
)
