package nz.stridesync.engine

import nz.stridesync.engine.coach.AthleteTrack
import nz.stridesync.engine.garmin.GarminEventSyncOutcome
import nz.stridesync.engine.garmin.PortalPendingGarminEventAdapter
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.engine.taper.EventCollisionCode
import nz.stridesync.engine.taper.EventPriority
import nz.stridesync.engine.taper.GpxCourseParser
import nz.stridesync.engine.taper.IcsEventParser
import nz.stridesync.engine.taper.MacroPhaseKind
import nz.stridesync.engine.taper.MacroTimelinePlanner
import nz.stridesync.engine.taper.RaceDistanceCategory
import nz.stridesync.engine.taper.RaceEventSpec
import nz.stridesync.engine.taper.SecondaryBStrategy
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EventParsersAndTimelineTest {

    @Test
    fun `IcsEventParser parses folded VEVENTs, dates, distances, and elevation hints`() {
        val ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:qtown-hm-2027
            DTSTART;VALUE=DATE:20271114
            SUMMARY:Queenstown Half Marathon
            DESCRIPTION:Scenic 21.1 km race with 220m gain along Lake Wakatipu\,
             finishing downtown.
            LOCATION:Queenstown\, NZ
            END:VEVENT
            BEGIN:VEVENT
            UID:city-10k-2027
            DTSTART:20271003T080000Z
            SUMMARY:Spring 10 km Classic
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()

        val events = IcsEventParser.parse(ics)
        assertEquals(2, events.size)

        assertEquals(LocalDate.of(2027, 10, 3), events[0].date)
        assertEquals("Spring 10 km Classic", events[0].summary)
        assertEquals(10_000, events[0].inferredDistanceM)

        assertEquals(LocalDate.of(2027, 11, 14), events[1].date)
        assertEquals("Queenstown Half Marathon", events[1].summary)
        assertEquals(21_100, events[1].inferredDistanceM)
        assertEquals(220.0, events[1].inferredElevationGainM)
        assertEquals("Queenstown, NZ", events[1].location)
    }

    @Test
    fun `GpxCourseParser computes Haversine distance and elevation gain for trail routes`() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <metadata><name>Ben Lomond Ridge Trail</name></metadata>
              <trk><trkseg>
                <trkpt lat="-45.0310" lon="168.6620"><ele>310.0</ele></trkpt>
                <trkpt lat="-45.0220" lon="168.6620"><ele>520.0</ele></trkpt>
                <trkpt lat="-45.0130" lon="168.6620"><ele>760.0</ele></trkpt>
                <trkpt lat="-45.0040" lon="168.6620"><ele>410.0</ele></trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent()

        val parsed = GpxCourseParser.parse(gpx)
        assertEquals("Ben Lomond Ridge Trail", parsed.name)
        assertEquals(4, parsed.trackPointCount)
        assertTrue(parsed.distanceMeters in 2800..3200)
        assertEquals(450.0, parsed.elevationGainMeters, 1.0)
        assertEquals(350.0, parsed.elevationLossMeters, 1.0)
        assertTrue(parsed.inferredTrail)
    }

    @Test
    fun `PortalPendingGarminEventAdapter stays safely gated until portal constants are verified`() {
        val adapter = PortalPendingGarminEventAdapter()
        assertFalse(adapter.isPortalConfirmed)
        val outcome = adapter.fetchUpcomingRaceEvents()
        assertTrue(outcome is GarminEventSyncOutcome.PortalAwaitingConfirmation)
    }

    @Test
    fun `MacroTimelinePlanner builds 12-day rolling cycles with DL badges, B_BIG_WEEK, descending TAPER wedge, and REVERSE_TAPER`() {
        val startDate = LocalDate.of(2027, 1, 1)
        val bRaceDate = LocalDate.of(2027, 2, 10)
        val aRaceDate = LocalDate.of(2027, 4, 3)

        val bRace = RaceEventSpec(
            id = "b-10k",
            name = "Mid-Build 10K",
            date = bRaceDate,
            distance = RaceDistanceCategory.TEN_K,
            priority = EventPriority.SECONDARY_B,
            secondaryStrategy = SecondaryBStrategy.TRAIN_THROUGH,
        )
        val aRace = RaceEventSpec(
            id = "a-hm",
            name = "Target Half Marathon",
            date = aRaceDate,
            distance = RaceDistanceCategory.HALF_MARATHON,
            priority = EventPriority.PRIMARY_A,
        )

        val plan = MacroTimelinePlanner.buildTimeline(
            startDate = startDate,
            today = startDate,
            events = listOf(bRace, aRace),
            cycleLengthDays = 12,
            track = AthleteTrack.TRACK_A,
            ageYears = 36,
            mismatchState = MismatchState.GREEN_BOTH,
        )

        assertEquals(12, plan.cycleLengthDays)
        assertEquals(3, plan.deloadEveryNthCycle)
        assertTrue(plan.cycles.any { it.cycleIndex == 3 && it.isDeload })
        assertTrue(plan.cycles.first().lengthDays == 12)

        // B_BIG_WEEK appears at T-7 before B race
        val bBigDay = plan.days.first { it.date == bRaceDate.minusDays(7) }
        assertEquals(MacroPhaseKind.B_BIG_WEEK, bBigDay.phase)
        assertTrue(bBigDay.volumeMultiplier > 1.0)

        // Descending taper wedge before A race
        val tMinus10 = plan.days.first { it.date == aRaceDate.minusDays(10) }
        val tMinus2 = plan.days.first { it.date == aRaceDate.minusDays(2) }
        assertEquals(MacroPhaseKind.TAPER, tMinus10.phase)
        assertEquals(MacroPhaseKind.TAPER, tMinus2.phase)
        assertTrue(tMinus10.volumeMultiplier > tMinus2.volumeMultiplier)

        // Post-race recovery & reverse taper after final PRIMARY_A
        assertEquals(MacroPhaseKind.POST_RACE_RECOVERY, plan.days.first { it.date == aRaceDate.plusDays(2) }.phase)
        assertEquals(MacroPhaseKind.REVERSE_TAPER, plan.days.first { it.date == aRaceDate.plusDays(15) }.phase)

        // B_BIG_WEEK is clamped strictly to 1.00x (including chassis projections) under CHASSIS_BOTTLENECK
        val clampedPlan = MacroTimelinePlanner.buildTimeline(
            startDate = startDate,
            today = startDate,
            events = listOf(bRace, aRace),
            cycleLengthDays = 12,
            track = AthleteTrack.TRACK_B,
            ageYears = 32,
            mismatchState = MismatchState.CHASSIS_BOTTLENECK,
            baselineDailyEngineLoad = 50.0,
            baselineDailyChassisLoad = 50.0,
        )
        val clampedBigDays = clampedPlan.days.filter { it.phase == MacroPhaseKind.B_BIG_WEEK }
        assertTrue(clampedBigDays.isNotEmpty())
        assertTrue(clampedBigDays.all { it.volumeMultiplier == 1.0 && it.isVolumeClamped })
        val cycleWithBigWeek = clampedPlan.cycles.first { c ->
            clampedBigDays.any { it.cycleIndex == c.cycleIndex }
        }
        val expectedCycleChaLoad = clampedPlan.days
            .filter { it.cycleIndex == cycleWithBigWeek.cycleIndex }
            .sumOf { 50.0 * it.volumeMultiplier }
        assertEquals(expectedCycleChaLoad, cycleWithBigWeek.projectedChassisLoad, 1e-6)

        // B inside A taper triggers collision detection when placed 10d before A
        val collidingPlan = MacroTimelinePlanner.buildTimeline(
            startDate = startDate,
            today = startDate,
            events = listOf(
                aRace,
                bRace.copy(id = "b-close", date = aRaceDate.minusDays(10)),
            ),
            cycleLengthDays = 12,
            track = AthleteTrack.TRACK_B,
            ageYears = 32,
        )
        assertTrue(collidingPlan.collisions.any { it.code == EventCollisionCode.CONFLICT_B_INSIDE_A_TAPER })
    }
}
