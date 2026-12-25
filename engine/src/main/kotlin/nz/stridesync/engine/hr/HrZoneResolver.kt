package nz.stridesync.engine.hr

import kotlin.math.roundToInt

/**
 * Resolves 5-zone HR anchors using Friel %LTHR (Priority 1), Karvonen %HRR or %MaxHR (Priority 2),
 * and enforces the +5 bpm Max HR spike guardrail against incoming .FIT zones_target messages.
 */
object HrZoneResolver {

    const val MIN_VALID_LTHR_BPM = 120
    const val MAX_VALID_LTHR_BPM = 210
    const val MAX_HR_SPIKE_GUARDRAIL_BPM = 5

    fun resolve(
        lthrBpm: Int?,
        maxHrBpm: Int?,
        restingHrBpm: Int? = null,
        incomingFitMaxHrBpm: Int? = null,
    ): HrAnchorResolution {
        val storedMax = maxHrBpm?.takeIf { it > 0 }
        val fitMax = incomingFitMaxHrBpm?.takeIf { it > 0 }
        val restingHr = restingHrBpm?.takeIf { it > 0 }

        val (activeMax, pendingMax) = applyMaxHrGuardrail(storedMax, fitMax)

        val lthrValid = lthrBpm != null &&
            lthrBpm in MIN_VALID_LTHR_BPM..MAX_VALID_LTHR_BPM &&
            (activeMax == null || lthrBpm < activeMax)

        val activeLthr = if (lthrValid) lthrBpm else null

        val source = when {
            activeLthr != null -> HrAnchorSource.LTHR_FRIEL
            activeMax != null && restingHr != null && restingHr < activeMax -> HrAnchorSource.HRR_KARVONEN
            activeMax != null -> HrAnchorSource.MAX_HR_PCT
            else -> HrAnchorSource.PROMPT_MANUAL
        }

        val zones = buildZoneBands(
            source = source,
            lthrBpm = activeLthr,
            maxHrBpm = activeMax,
            restingHrBpm = restingHr,
        )

        return HrAnchorResolution(
            activeMaxHrBpm = activeMax,
            pendingMaxHrBpm = pendingMax,
            activeLthrBpm = activeLthr,
            activeRestingHrBpm = restingHr,
            anchorSource = source,
            zones = zones,
        )
    }

    /**
     * If incoming .FIT max HR exceeds stored max HR by more than 5 bpm, keep stored max active
     * and stage the incoming value as pending for explicit athlete confirmation.
     */
    fun applyMaxHrGuardrail(storedMaxHrBpm: Int?, incomingFitMaxHrBpm: Int?): Pair<Int?, Int?> {
        val stored = storedMaxHrBpm?.takeIf { it > 0 }
        val incoming = incomingFitMaxHrBpm?.takeIf { it > 0 }
        if (incoming == null) return stored to null
        if (stored == null) return incoming to null
        return when {
            incoming > stored + MAX_HR_SPIKE_GUARDRAIL_BPM -> stored to incoming
            incoming > stored -> incoming to null
            else -> stored to null
        }
    }

    fun classifyHrZone(hrBpm: Double, resolution: HrAnchorResolution): HrZone {
        return when (resolution.anchorSource) {
            HrAnchorSource.LTHR_FRIEL -> classifyFrielLthrZone(
                hrBpm = hrBpm,
                lthrBpm = requireNotNull(resolution.activeLthrBpm),
            )
            HrAnchorSource.HRR_KARVONEN -> classifyHrrZone(
                hrBpm = hrBpm,
                maxHrBpm = requireNotNull(resolution.activeMaxHrBpm),
                restingHrBpm = requireNotNull(resolution.activeRestingHrBpm),
            )
            HrAnchorSource.MAX_HR_PCT -> classifyMaxHrZone(
                hrBpm = hrBpm,
                maxHrBpm = requireNotNull(resolution.activeMaxHrBpm),
            )
            HrAnchorSource.PROMPT_MANUAL -> HrZone.Z1
        }
    }

    fun classifyFrielLthrZone(hrBpm: Double, lthrBpm: Int): HrZone {
        val pct = hrBpm / lthrBpm.toDouble()
        return when {
            pct < 0.85 -> HrZone.Z1
            pct < 0.90 -> HrZone.Z2
            pct < 0.95 -> HrZone.Z3
            pct < 1.00 -> HrZone.Z4
            else -> HrZone.Z5
        }
    }

    fun classifyFrielLthrSubZone(hrBpm: Double, lthrBpm: Int): HrSubZone {
        val pct = hrBpm / lthrBpm.toDouble()
        return when {
            pct < 0.85 -> HrSubZone.Z1
            pct < 0.90 -> HrSubZone.Z2
            pct < 0.95 -> HrSubZone.Z3
            pct < 1.00 -> HrSubZone.Z4
            pct <= 1.025 -> HrSubZone.Z5A
            pct <= 1.05 -> HrSubZone.Z5B
            else -> HrSubZone.Z5C
        }
    }

    fun classifyMaxHrZone(hrBpm: Double, maxHrBpm: Int): HrZone {
        val pct = hrBpm / maxHrBpm.toDouble()
        return when {
            pct < 0.65 -> HrZone.Z1
            pct < 0.76 -> HrZone.Z2
            pct < 0.83 -> HrZone.Z3
            pct < 0.90 -> HrZone.Z4
            else -> HrZone.Z5
        }
    }

    fun classifyHrrZone(hrBpm: Double, maxHrBpm: Int, restingHrBpm: Int): HrZone {
        val reserve = (maxHrBpm - restingHrBpm).coerceAtLeast(1)
        val pct = (hrBpm - restingHrBpm) / reserve.toDouble()
        return when {
            pct < 0.60 -> HrZone.Z1
            pct < 0.70 -> HrZone.Z2
            pct < 0.80 -> HrZone.Z3
            pct < 0.90 -> HrZone.Z4
            else -> HrZone.Z5
        }
    }

    private fun buildZoneBands(
        source: HrAnchorSource,
        lthrBpm: Int?,
        maxHrBpm: Int?,
        restingHrBpm: Int?,
    ): List<HrZoneBand> {
        return when (source) {
            HrAnchorSource.LTHR_FRIEL -> {
                val lthr = requireNotNull(lthrBpm)
                val z2Start = (lthr * 0.85).roundToInt()
                val z3Start = (lthr * 0.90).roundToInt()
                val z4Start = (lthr * 0.95).roundToInt()
                val z5Start = lthr
                listOf(
                    HrZoneBand(HrZone.Z1, 0, z2Start - 1),
                    HrZoneBand(HrZone.Z2, z2Start, z3Start - 1),
                    HrZoneBand(HrZone.Z3, z3Start, z4Start - 1),
                    HrZoneBand(HrZone.Z4, z4Start, z5Start - 1),
                    HrZoneBand(HrZone.Z5, z5Start, maxHrBpm),
                )
            }
            HrAnchorSource.HRR_KARVONEN -> {
                val max = requireNotNull(maxHrBpm)
                val rhr = requireNotNull(restingHrBpm)
                val reserve = max - rhr
                val z2Start = rhr + (reserve * 0.60).roundToInt()
                val z3Start = rhr + (reserve * 0.70).roundToInt()
                val z4Start = rhr + (reserve * 0.80).roundToInt()
                val z5Start = rhr + (reserve * 0.90).roundToInt()
                listOf(
                    HrZoneBand(HrZone.Z1, 0, z2Start - 1),
                    HrZoneBand(HrZone.Z2, z2Start, z3Start - 1),
                    HrZoneBand(HrZone.Z3, z3Start, z4Start - 1),
                    HrZoneBand(HrZone.Z4, z4Start, z5Start - 1),
                    HrZoneBand(HrZone.Z5, z5Start, max),
                )
            }
            HrAnchorSource.MAX_HR_PCT -> {
                val max = requireNotNull(maxHrBpm)
                val z2Start = (max * 0.65).roundToInt()
                val z3Start = (max * 0.76).roundToInt()
                val z4Start = (max * 0.83).roundToInt()
                val z5Start = (max * 0.90).roundToInt()
                listOf(
                    HrZoneBand(HrZone.Z1, 0, z2Start - 1),
                    HrZoneBand(HrZone.Z2, z2Start, z3Start - 1),
                    HrZoneBand(HrZone.Z3, z3Start, z4Start - 1),
                    HrZoneBand(HrZone.Z4, z4Start, z5Start - 1),
                    HrZoneBand(HrZone.Z5, z5Start, max),
                )
            }
            HrAnchorSource.PROMPT_MANUAL -> emptyList()
        }
    }
}
