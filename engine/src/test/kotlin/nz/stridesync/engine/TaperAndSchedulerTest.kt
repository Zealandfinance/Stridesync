package nz.stridesync.engine

import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.engine.taper.EventCollisionCode
import nz.stridesync.engine.taper.EventPriority
import nz.stridesync.engine.taper.MicrocycleTemplateSlot
import nz.stridesync.engine.taper.RaceDistanceCategory
import nz.stridesync.engine.taper.RaceEventSpec
import nz.stridesync.engine.taper.ScheduledSlotRole
import nz.stridesync.engine.taper.SecondaryBStrategy
import nz.stridesync.engine.taper.TaperDayKind
import nz.stridesync.engine.taper.TaperEngine
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaperAndSchedulerTest {

    private val tol = 0.005

    @Test
    fun `F08 exponential and mini-taper curves plus TRAIN_THROUGH bottleneck clamp`() {
        val trackBPlan = TaperEngine.generatePrimaryATaperPlan(totalDays = 14, track = AthleteTrack.TRACK_B)
        assertEquals(0.7500, trackBPlan[0].loadMultiplier, tol)
        assertEquals(0.4671, trackBPlan[6].loadMultiplier, tol)
        assertEquals(0.3074, trackBPlan[12].loadMultiplier, tol)
        assertEquals(TaperDayKind.SHAKEOUT_20_30M, trackBPlan[13].kind)

        val trackAPlan = TaperEngine.generatePrimaryATaperPlan(totalDays = 10, track = AthleteTrack.TRACK_A)
        assertEquals(0.8500, trackAPlan[0].loadMultiplier, tol)
        assertEquals(0.5229, trackAPlan[5].loadMultiplier, tol)

        val miniPlan = TaperEngine.generateMiniTaperPlan(totalDays = 7)
        assertEquals(0.7250, miniPlan[3].loadMultiplier, tol)

        val greenTrainThrough = TaperEngine.evaluateTrainThroughDay(
            baseLoad = 60.0,
            requestedMultiplier = 1.12,
            mismatchState = MismatchState.GREEN_BOTH,
            projectedChassisCtl7dJump = 4.5,
        )
        assertEquals(67.20, greenTrainThrough.scaledLoad, 0.02)
        assertFalse(greenTrainThrough.wasClamped)

        val bottleneckClamp = TaperEngine.evaluateTrainThroughDay(
            baseLoad = 60.0,
            requestedMultiplier = 1.12,
            mismatchState = MismatchState.CHASSIS_BOTTLENECK,
            projectedChassisCtl7dJump = 4.5,
        )
        assertEquals(60.00, bottleneckClamp.scaledLoad, 0.02)
        assertTrue(bottleneckClamp.wasClamped)

        val ctlJumpClamp = TaperEngine.evaluateTrainThroughDay(
            baseLoad = 60.0,
            requestedMultiplier = 1.12,
            mismatchState = MismatchState.GREEN_BOTH,
            projectedChassisCtl7dJump = 7.4,
        )
        assertEquals(60.00, ctlJumpClamp.scaledLoad, 0.02)
        assertTrue(ctlJumpClamp.wasClamped)
    }

    @Test
    fun `F09 back-anchoring trims 12d cycle T-2 slot and detects all race collision scenarios`() {
        val raceDate = LocalDate.of(2027, 3, 21)
        val startDate = LocalDate.of(2027, 3, 1) // Cycle start: T-2 (2027-03-19) is offset 18 % 12 = 6
        val endDate = LocalDate.of(2027, 3, 31)

        val hmEvent = RaceEventSpec(
            id = "hm-a",
            name = "City Half Marathon",
            date = raceDate,
            distance = RaceDistanceCategory.HALF_MARATHON,
            priority = EventPriority.PRIMARY_A,
        )
        val cycleSlots = listOf(
            MicrocycleTemplateSlot(offsetDaysFromCycleStart = 2, isHardSession = true, title = "Threshold"),
            MicrocycleTemplateSlot(offsetDaysFromCycleStart = 6, isHardSession = true, title = "VO2 Intervals"),
            MicrocycleTemplateSlot(offsetDaysFromCycleStart = 10, isHardSession = true, title = "Long Tempo"),
        )

        val schedule = TaperEngine.backAnchorSchedule(
            startDate = startDate,
            endDate = endDate,
            events = listOf(hmEvent),
            cycleLengthDays = 12,
            cycleSlots = cycleSlots,
            track = AthleteTrack.TRACK_B,
        )

        assertEquals(LocalDate.of(2027, 3, 7), schedule.taperStartDate)
        assertEquals(LocalDate.of(2027, 3, 20), schedule.taperEndDate)

        val tMinus2Slot = schedule.days.first { it.date == LocalDate.of(2027, 3, 19) }
        assertFalse(tMinus2Slot.isHardSession)
        assertTrue(tMinus2Slot.trimmedByTaper)
        assertEquals(ScheduledSlotRole.TAPER, tMinus2Slot.role)

        // Two PRIMARY_A 63 d apart -> CONFLICT_DOUBLE_A_PEAK
        val doubleA = TaperEngine.detectCollisions(
            listOf(
                hmEvent,
                hmEvent.copy(id = "a2", date = raceDate.plusDays(63)),
            ),
        )
        assertTrue(doubleA.any { it.code == EventCollisionCode.CONFLICT_DOUBLE_A_PEAK })

        // SECONDARY_B TRAIN_THROUGH 12 d before A-HM -> CONFLICT_B_INSIDE_A_TAPER
        val bInsideA = TaperEngine.detectCollisions(
            listOf(
                hmEvent,
                RaceEventSpec(
                    id = "b1",
                    name = "Tune-up 10k",
                    date = raceDate.minusDays(12),
                    distance = RaceDistanceCategory.TEN_K,
                    priority = EventPriority.SECONDARY_B,
                    secondaryStrategy = SecondaryBStrategy.TRAIN_THROUGH,
                ),
            ),
        )
        assertTrue(bInsideA.any { it.code == EventCollisionCode.CONFLICT_B_INSIDE_A_TAPER })

        // SECONDARY_B TRAIN_THROUGH Marathon -> WARN_MARATHON_TRAIN_THROUGH
        val marathonTrainThrough = TaperEngine.detectCollisions(
            listOf(
                RaceEventSpec(
                    id = "m-b",
                    name = "City Marathon",
                    date = LocalDate.of(2027, 6, 1),
                    distance = RaceDistanceCategory.MARATHON,
                    priority = EventPriority.SECONDARY_B,
                    secondaryStrategy = SecondaryBStrategy.TRAIN_THROUGH,
                ),
            ),
        )
        assertTrue(marathonTrainThrough.any { it.code == EventCollisionCode.WARN_MARATHON_TRAIN_THROUGH })

        // Two SECONDARY_B 11 d apart -> MERGE_RECOVERY_DROP_BIG_WEEK
        val closeBs = TaperEngine.detectCollisions(
            listOf(
                RaceEventSpec(
                    id = "b1",
                    name = "10k B1",
                    date = LocalDate.of(2027, 4, 1),
                    distance = RaceDistanceCategory.TEN_K,
                    priority = EventPriority.SECONDARY_B,
                    secondaryStrategy = SecondaryBStrategy.MINI_TAPER,
                ),
                RaceEventSpec(
                    id = "b2",
                    name = "10k B2",
                    date = LocalDate.of(2027, 4, 12),
                    distance = RaceDistanceCategory.TEN_K,
                    priority = EventPriority.SECONDARY_B,
                    secondaryStrategy = SecondaryBStrategy.MINI_TAPER,
                ),
            ),
        )
        assertTrue(closeBs.any { it.code == EventCollisionCode.MERGE_RECOVERY_DROP_BIG_WEEK })

        // Trail 10 km (600 m climb) adds +2..+4 taper and recovery days above road
        val road10k = RaceEventSpec(
            id = "road-10k",
            name = "Road 10k",
            date = LocalDate.of(2027, 5, 1),
            distance = RaceDistanceCategory.TEN_K,
            priority = EventPriority.PRIMARY_A,
        )
        val trail10k = road10k.copy(
            id = "trail-10k",
            name = "Trail 10k",
            isTrailOrHilly = true,
            elevationGainMeters = 600.0,
        )
        val (roadPre, roadPost) = TaperEngine.resolveTaperAndRecoveryDays(road10k)
        val (trailPre, trailPost) = TaperEngine.resolveTaperAndRecoveryDays(trail10k)
        assertTrue((trailPre - roadPre) in 2..4)
        assertTrue((trailPost - roadPost) in 2..4)
    }
}
