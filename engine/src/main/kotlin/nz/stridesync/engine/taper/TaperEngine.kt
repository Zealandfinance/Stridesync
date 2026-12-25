package nz.stridesync.engine.taper

import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.coach.ReadinessBand
import nz.stridesync.engine.load.MismatchState
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/**
 * Computes PRIMARY_A exponential tapers, SECONDARY_B MINI_TAPER & TRAIN_THROUGH clamps,
 * trail/hilly buffers (+2..+4 d), back-anchored rolling microcycle trimming, and collision warnings.
 */
object TaperEngine {

    const val PRIMARY_EXPONENT_K = 1.6
    const val MINI_TAPER_V_START = 0.85
    const val MINI_TAPER_V_END = 0.60
    const val TRAIN_THROUGH_MAX_CHASSIS_CTL_7D_JUMP = 7.0

    fun primaryExponentialMultiplier(
        dayIdx: Int,
        totalDays: Int,
        track: AthleteTrack,
        k: Double = PRIMARY_EXPONENT_K,
    ): Double {
        val (vStart, vEnd) = trackDefaults(track)
        if (totalDays <= 1) return vEnd
        val p = (dayIdx.toDouble() / (totalDays - 1).toDouble()).coerceIn(0.0, 1.0)
        return vEnd + (vStart - vEnd) * (1.0 - p).pow(k)
    }

    fun miniTaperMultiplier(dayIdx: Int, totalDays: Int): Double {
        if (totalDays <= 1) return MINI_TAPER_V_END
        val p = (dayIdx.toDouble() / (totalDays - 1).toDouble()).coerceIn(0.0, 1.0)
        return MINI_TAPER_V_START + (MINI_TAPER_V_END - MINI_TAPER_V_START) * p
    }

    fun generatePrimaryATaperPlan(
        totalDays: Int,
        track: AthleteTrack,
        raceDate: LocalDate? = null,
    ): List<TaperDayPlan> {
        require(totalDays >= 1) { "Taper duration must be >= 1 day" }
        val startDate = raceDate?.minusDays(totalDays.toLong())
        return (0 until totalDays).map { dayIdx ->
            val isTMinus1 = dayIdx == totalDays - 1
            val mult = primaryExponentialMultiplier(dayIdx, totalDays, track)
            val kind = if (isTMinus1) TaperDayKind.SHAKEOUT_20_30M else TaperDayKind.TAPER_WORKOUT
            val keepTouch = !isTMinus1 && (dayIdx == totalDays / 3 || dayIdx == (2 * totalDays) / 3)
            TaperDayPlan(
                dayIndex = dayIdx,
                date = startDate?.plusDays(dayIdx.toLong()),
                loadMultiplier = mult,
                kind = kind,
                keepRacePaceTouch = keepTouch,
            )
        }
    }

    fun generateMiniTaperPlan(
        totalDays: Int,
        raceDate: LocalDate? = null,
    ): List<TaperDayPlan> {
        require(totalDays >= 1) { "Mini-taper duration must be >= 1 day" }
        val startDate = raceDate?.minusDays(totalDays.toLong())
        return (0 until totalDays).map { dayIdx ->
            val isTMinus1 = dayIdx == totalDays - 1
            TaperDayPlan(
                dayIndex = dayIdx,
                date = startDate?.plusDays(dayIdx.toLong()),
                loadMultiplier = miniTaperMultiplier(dayIdx, totalDays),
                kind = if (isTMinus1) TaperDayKind.SHAKEOUT_20_30M else TaperDayKind.TAPER_WORKOUT,
                keepRacePaceTouch = !isTMinus1 && dayIdx == totalDays / 2,
            )
        }
    }

    fun evaluateTrainThroughDay(
        baseLoad: Double,
        requestedMultiplier: Double,
        mismatchState: MismatchState,
        projectedChassisCtl7dJump: Double,
    ): TrainThroughDayResult {
        val shouldClamp = mismatchState == MismatchState.CHASSIS_BOTTLENECK ||
            mismatchState == MismatchState.BOTH_OVERREACHED ||
            projectedChassisCtl7dJump > TRAIN_THROUGH_MAX_CHASSIS_CTL_7D_JUMP
        val effectiveMult = if (shouldClamp) 1.00 else requestedMultiplier.coerceIn(1.00, 1.15)
        return TrainThroughDayResult(
            requestedMultiplier = requestedMultiplier,
            effectiveMultiplier = effectiveMult,
            scaledLoad = baseLoad * effectiveMult,
            wasClamped = shouldClamp && requestedMultiplier > 1.00,
        )
    }

    fun linkSecondaryBPostRaceFit(): PostRaceLinkResult {
        return PostRaceLinkResult(
            postRaceRecalFlag = 1,
            overwriteGarminLthr = false,
        )
    }

    fun resolveTaperAndRecoveryDays(event: RaceEventSpec, highVolumeAthlete: Boolean = false): Pair<Int, Int> {
        val baseTaper: Int
        val basePost: Int
        when (event.priority) {
            EventPriority.PRIMARY_A -> {
                baseTaper = when {
                    highVolumeAthlete && event.distance == RaceDistanceCategory.FIVE_K -> 10
                    highVolumeAthlete && event.distance == RaceDistanceCategory.TEN_K -> 14
                    else -> event.distance.defaultPrimaryTaperDays
                }
                basePost = event.distance.defaultPrimaryPostDays
            }
            EventPriority.SECONDARY_B -> {
                if (event.secondaryStrategy == SecondaryBStrategy.MINI_TAPER) {
                    baseTaper = event.distance.defaultMiniTaperDays
                    basePost = event.distance.defaultMiniPostDays
                } else {
                    baseTaper = 3
                    basePost = event.distance.defaultTrainThroughPostDays
                }
            }
            EventPriority.SOCIAL_C -> {
                baseTaper = 1
                basePost = when (event.distance) {
                    RaceDistanceCategory.FIVE_K -> 1
                    RaceDistanceCategory.TEN_K -> 2
                    RaceDistanceCategory.HALF_MARATHON -> 3
                    RaceDistanceCategory.MARATHON -> 5
                }
            }
        }

        val trailBuffer = trailExtraBufferDays(event)
        val extraPre = when (event.priority) {
            EventPriority.PRIMARY_A -> trailBuffer
            EventPriority.SECONDARY_B -> if (event.secondaryStrategy == SecondaryBStrategy.MINI_TAPER && trailBuffer > 0) {
                (trailBuffer / 2).coerceIn(1, 2)
            } else {
                0
            }
            EventPriority.SOCIAL_C -> 0
        }
        val extraPost = when (event.priority) {
            EventPriority.PRIMARY_A -> trailBuffer
            EventPriority.SECONDARY_B -> if (trailBuffer > 0) (trailBuffer / 2).coerceIn(1, 2) else 0
            EventPriority.SOCIAL_C -> 0
        }
        return (baseTaper + extraPre) to (basePost + extraPost)
    }

    fun trailExtraBufferDays(event: RaceEventSpec): Int {
        if (!event.isTrailOrHilly && event.elevationGainMeters < 300.0) return 0
        return when {
            event.elevationGainMeters >= 800.0 -> 4
            event.elevationGainMeters >= 400.0 -> 3
            else -> 2
        }
    }

    fun raceMorningTargetBand(
        distance: RaceDistanceCategory,
        engineCtl: Double,
    ): RaceMorningTargetBand {
        if (engineCtl < 30.0) {
            return RaceMorningTargetBand(
                engineTsbRange = null,
                chassisTsbRange = null,
                suppressTsbChase = true,
            )
        }
        val engineRange = when (distance) {
            RaceDistanceCategory.FIVE_K, RaceDistanceCategory.TEN_K -> 5.0..15.0
            RaceDistanceCategory.HALF_MARATHON, RaceDistanceCategory.MARATHON -> 10.0..20.0
        }
        return RaceMorningTargetBand(
            engineTsbRange = engineRange,
            chassisTsbRange = 10.0..25.0,
            suppressTsbChase = false,
        )
    }

    fun generateReverseTaperRebuild(
        startDate: LocalDate,
        days: Int = 14,
    ): List<TaperDayPlan> {
        require(days >= 1) { "Reverse taper days must be >= 1" }
        return (0 until days).map { idx ->
            val progress = if (days == 1) 1.0 else idx.toDouble() / (days - 1).toDouble()
            val mult = 0.45 + (0.85 - 0.45) * progress
            TaperDayPlan(
                dayIndex = idx,
                date = startDate.plusDays(idx.toLong()),
                loadMultiplier = mult,
                kind = TaperDayKind.REVERSE_TAPER_REBUILD,
            )
        }
    }

    fun canUnlockQualityAfterRace(
        daysSinceRace: Int,
        minRecoveryDays: Int,
        readinessBand: ReadinessBand,
        chassisTsbEntering: Double,
    ): RecoveryUnlockDecision {
        return defaultMismatchForUnlock(
            daysSinceRace = daysSinceRace,
            minRecoveryDays = minRecoveryDays,
            readinessBand = readinessBand,
            chassisTsbEntering = chassisTsbEntering,
            mismatchState = MismatchState.GREEN_BOTH,
        )
    }

    fun detectCollisions(events: List<RaceEventSpec>): List<EventCollisionWarning> {
        val sorted = events.sortedBy { it.date }
        val warnings = mutableListOf<EventCollisionWarning>()

        for (event in sorted) {
            if (event.priority == EventPriority.SECONDARY_B &&
                event.distance == RaceDistanceCategory.MARATHON &&
                event.secondaryStrategy == SecondaryBStrategy.TRAIN_THROUGH
            ) {
                warnings += EventCollisionWarning(
                    code = EventCollisionCode.WARN_MARATHON_TRAIN_THROUGH,
                    blocksSilentSave = true,
                    involvedEventIds = listOf(event.id),
                    message = "Training through a Marathon (${event.name}) carries high mechanical risk; prefer MINI_TAPER or PRIMARY_A.",
                )
            }
        }

        val primaryEvents = sorted.filter { it.priority == EventPriority.PRIMARY_A }
        for (i in 0 until primaryEvents.size - 1) {
            val first = primaryEvents[i]
            val second = primaryEvents[i + 1]
            val daysApart = ChronoUnit.DAYS.between(first.date, second.date)
            val minDays = if (first.distance == RaceDistanceCategory.MARATHON ||
                second.distance == RaceDistanceCategory.MARATHON
            ) {
                98L
            } else {
                70L
            }
            if (daysApart < minDays) {
                warnings += EventCollisionWarning(
                    code = EventCollisionCode.CONFLICT_DOUBLE_A_PEAK,
                    blocksSilentSave = true,
                    involvedEventIds = listOf(first.id, second.id),
                    message = "Primary A races ${first.name} and ${second.name} are only $daysApart days apart (minimum $minDays d).",
                )
            }
        }

        val secondaryEvents = sorted.filter { it.priority == EventPriority.SECONDARY_B }
        for (i in 0 until secondaryEvents.size - 1) {
            val first = secondaryEvents[i]
            val second = secondaryEvents[i + 1]
            val daysApart = ChronoUnit.DAYS.between(first.date, second.date)
            if (daysApart < 14L) {
                warnings += EventCollisionWarning(
                    code = EventCollisionCode.MERGE_RECOVERY_DROP_BIG_WEEK,
                    blocksSilentSave = true,
                    involvedEventIds = listOf(first.id, second.id),
                    message = "Secondary B races ${first.name} and ${second.name} are $daysApart days apart (< 14 d); merge recovery and drop big week.",
                )
            }
        }

        for (bEvent in secondaryEvents) {
            for (aEvent in primaryEvents) {
                val daysBeforeA = ChronoUnit.DAYS.between(bEvent.date, aEvent.date)
                val (aTaperDays, _) = resolveTaperAndRecoveryDays(aEvent)
                val thresholdDays = maxOf(aTaperDays, aEvent.distance.minPrePrimaryBufferDaysForB)
                if (daysBeforeA in 0L until thresholdDays.toLong()) {
                    warnings += EventCollisionWarning(
                        code = EventCollisionCode.CONFLICT_B_INSIDE_A_TAPER,
                        blocksSilentSave = true,
                        involvedEventIds = listOf(bEvent.id, aEvent.id),
                        message = "${bEvent.name} is $daysBeforeA d before Primary A ${aEvent.name} (inside ${thresholdDays} d A-taper/buffer).",
                    )
                }
            }
        }

        for (cEvent in sorted.filter { it.priority == EventPriority.SOCIAL_C }) {
            for (aEvent in primaryEvents.filter { it.distance == RaceDistanceCategory.MARATHON }) {
                val daysBeforeA = ChronoUnit.DAYS.between(cEvent.date, aEvent.date)
                if (daysBeforeA in 0L..56L) {
                    warnings += EventCollisionWarning(
                        code = EventCollisionCode.WARN_SOCIAL_C_IN_A_MARATHON_BUILD,
                        blocksSilentSave = false,
                        involvedEventIds = listOf(cEvent.id, aEvent.id),
                        message = "Social C event ${cEvent.name} sits inside Marathon A-build (${daysBeforeA} d out).",
                    )
                }
            }
        }

        return warnings
    }

    /**
     * Back-anchors PRIMARY_A first, trims colliding rolling microcycle hard slots (especially T-2),
     * stamps SECONDARY_B, and fills remaining days.
     */
    fun backAnchorSchedule(
        startDate: LocalDate,
        endDate: LocalDate,
        events: List<RaceEventSpec>,
        cycleLengthDays: Int,
        cycleSlots: List<MicrocycleTemplateSlot>,
        track: AthleteTrack,
        highVolumeAthlete: Boolean = false,
    ): BackAnchoredScheduleResult {
        require(!endDate.isBefore(startDate)) { "endDate must be >= startDate" }
        val collisions = detectCollisions(events)
        val totalDays = ChronoUnit.DAYS.between(startDate, endDate).toInt() + 1

        val slotMap = cycleSlots.associateBy { it.offsetDaysFromCycleStart }
        val daySlots = MutableList(totalDays) { idx ->
            val date = startDate.plusDays(idx.toLong())
            val offset = idx % cycleLengthDays
            val template = slotMap[offset]
            if (template != null && template.isHardSession) {
                ScheduledDaySlot(
                    date = date,
                    role = ScheduledSlotRole.HARD_QUALITY,
                    title = template.title,
                    volumeMultiplier = 1.0,
                    isHardSession = true,
                )
            } else {
                ScheduledDaySlot(
                    date = date,
                    role = ScheduledSlotRole.EASY_OR_AEROBIC,
                    title = template?.title ?: "Easy Aerobic",
                    volumeMultiplier = 1.0,
                    isHardSession = false,
                )
            }
        }

        val dateToIdx = daySlots.indices.associateBy { daySlots[it].date }
        var primaryTaperStart: LocalDate? = null
        var primaryTaperEnd: LocalDate? = null

        val primaryEvents = events.filter { it.priority == EventPriority.PRIMARY_A }.sortedBy { it.date }
        for (aEvent in primaryEvents) {
            val (taperDays, postDays) = resolveTaperAndRecoveryDays(aEvent, highVolumeAthlete)
            val taperStart = aEvent.date.minusDays(taperDays.toLong())
            val taperEnd = aEvent.date.minusDays(1)
            if (primaryTaperStart == null) {
                primaryTaperStart = taperStart
                primaryTaperEnd = taperEnd
            }

            dateToIdx[aEvent.date]?.let { idx ->
                daySlots[idx] = ScheduledDaySlot(
                    date = aEvent.date,
                    role = ScheduledSlotRole.PRIMARY_RACE,
                    title = aEvent.name,
                    volumeMultiplier = 1.0,
                    isHardSession = true,
                )
            }

            val taperPlan = generatePrimaryATaperPlan(taperDays, track, aEvent.date)
            for (tp in taperPlan) {
                val tpDate = tp.date ?: continue
                val idx = dateToIdx[tpDate] ?: continue
                val existing = daySlots[idx]
                val isTMinus2 = tpDate == aEvent.date.minusDays(2)
                val trimmedHard = existing.isHardSession && (isTMinus2 || !tp.keepRacePaceTouch)
                val role = if (tp.kind == TaperDayKind.SHAKEOUT_20_30M) {
                    ScheduledSlotRole.SHAKEOUT
                } else {
                    ScheduledSlotRole.TAPER
                }
                daySlots[idx] = ScheduledDaySlot(
                    date = tpDate,
                    role = role,
                    title = when {
                        tp.kind == TaperDayKind.SHAKEOUT_20_30M -> "T-1 Shakeout 20-30 min + Strides"
                        trimmedHard -> "Trimmed Easy Taper (Hard Slot Removed)"
                        tp.keepRacePaceTouch -> "Taper Race-Pace Touch"
                        else -> "Taper Easy"
                    },
                    volumeMultiplier = tp.loadMultiplier,
                    isHardSession = false,
                    trimmedByTaper = trimmedHard,
                )
            }

            for (postOffset in 1..postDays) {
                val recDate = aEvent.date.plusDays(postOffset.toLong())
                val idx = dateToIdx[recDate] ?: continue
                if (daySlots[idx].role != ScheduledSlotRole.PRIMARY_RACE) {
                    daySlots[idx] = ScheduledDaySlot(
                        date = recDate,
                        role = ScheduledSlotRole.RECOVERY,
                        title = "Post-Race Recovery",
                        volumeMultiplier = 0.5,
                        isHardSession = false,
                        trimmedByTaper = daySlots[idx].isHardSession,
                    )
                }
            }
        }

        val secondaryEvents = events.filter { it.priority == EventPriority.SECONDARY_B }.sortedBy { it.date }
        for (bEvent in secondaryEvents) {
            dateToIdx[bEvent.date]?.let { idx ->
                if (daySlots[idx].role != ScheduledSlotRole.PRIMARY_RACE) {
                    daySlots[idx] = ScheduledDaySlot(
                        date = bEvent.date,
                        role = ScheduledSlotRole.SECONDARY_RACE,
                        title = bEvent.name,
                        volumeMultiplier = 1.0,
                        isHardSession = true,
                    )
                }
            }
            if (bEvent.secondaryStrategy == SecondaryBStrategy.MINI_TAPER) {
                val (miniDays, postDays) = resolveTaperAndRecoveryDays(bEvent, highVolumeAthlete)
                val miniPlan = generateMiniTaperPlan(miniDays, bEvent.date)
                for (mp in miniPlan) {
                    val mpDate = mp.date ?: continue
                    val idx = dateToIdx[mpDate] ?: continue
                    val cur = daySlots[idx]
                    if (cur.role != ScheduledSlotRole.PRIMARY_RACE && cur.role != ScheduledSlotRole.TAPER) {
                        daySlots[idx] = ScheduledDaySlot(
                            date = mpDate,
                            role = if (mp.kind == TaperDayKind.SHAKEOUT_20_30M) {
                                ScheduledSlotRole.SHAKEOUT
                            } else {
                                ScheduledSlotRole.TAPER
                            },
                            title = "Mini-Taper",
                            volumeMultiplier = mp.loadMultiplier,
                            isHardSession = false,
                            trimmedByTaper = cur.isHardSession,
                        )
                    }
                }
                for (postOffset in 1..postDays) {
                    val recDate = bEvent.date.plusDays(postOffset.toLong())
                    val idx = dateToIdx[recDate] ?: continue
                    if (daySlots[idx].role == ScheduledSlotRole.HARD_QUALITY ||
                        daySlots[idx].role == ScheduledSlotRole.EASY_OR_AEROBIC
                    ) {
                        daySlots[idx] = ScheduledDaySlot(
                            date = recDate,
                            role = ScheduledSlotRole.RECOVERY,
                            title = "Post-B Recovery",
                            volumeMultiplier = 0.6,
                            isHardSession = false,
                            trimmedByTaper = daySlots[idx].isHardSession,
                        )
                    }
                }
            }
        }

        return BackAnchoredScheduleResult(
            days = daySlots,
            taperStartDate = primaryTaperStart,
            taperEndDate = primaryTaperEnd,
            collisions = collisions,
        )
    }
}
