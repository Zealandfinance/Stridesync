package nz.stridesync.engine

import nz.stridesync.engine.coach.ReadinessBand
import nz.stridesync.engine.load.MismatchState
import nz.stridesync.engine.tests.DatePrecision
import nz.stridesync.engine.tests.FitnessTestType
import nz.stridesync.engine.tests.FitnessTestsCalculator
import nz.stridesync.engine.tests.PbDistanceBucket
import nz.stridesync.engine.tests.PbStatus
import nz.stridesync.engine.tests.PersonalRecordEntry
import nz.stridesync.engine.tests.PersonalRecordGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FitnessTestsAndPbGateTest {

    private val tol = 0.02

    @Test
    fun `F13 Bronco turn-adjusted speed, 2_4 percent noise flag, and 1_40 chassis multiplier`() {
        val bronco = FitnessTestsCalculator.evaluateBronco(finishTimeSeconds = 300.0)
        assertEquals(4.2903, bronco.turnAdjustedSpeedMps, tol)
        assertEquals("3:53", FitnessTestsCalculator.formatPaceMinSec(bronco.turnAdjustedPaceSecPerKm))
        assertEquals(1.40, bronco.chassisTurnMultiplier, 1e-6)

        val noisyDelta = FitnessTestsCalculator.evaluateBronco(
            finishTimeSeconds = 294.0,
            priorFinishTimeSeconds = 300.0,
        )
        assertEquals(1, noisyDelta.noiseFlag)

        val realDelta = FitnessTestsCalculator.evaluateBronco(
            finishTimeSeconds = 291.0,
            priorFinishTimeSeconds = 300.0,
        )
        assertEquals(0, realDelta.noiseFlag)
    }

    @Test
    fun `F14 Cooper 12m, 2_4km, Magic Mile, VDOT, and 20m Beep cumulative table`() {
        assertEquals(42.37, FitnessTestsCalculator.evaluateCooper12Min(2400.0), tol)
        assertEquals(51.80, FitnessTestsCalculator.evaluateRun24Km(10.0), tol)

        val mm = FitnessTestsCalculator.evaluateMagicMile(420.0)
        assertEquals(453.0, mm.pace5kSecPerMile, tol)
        assertEquals(483.0, mm.pace10kSecPerMile, tol)
        assertEquals(504.0, mm.paceHalfSecPerMile, tol)
        assertEquals(546.0, mm.paceMarathonSecPerMile, tol)
        assertEquals("4:41", FitnessTestsCalculator.formatPaceMinSec(mm.pace5kSecPerKm))
        assertEquals("5:00", FitnessTestsCalculator.formatPaceMinSec(mm.pace10kSecPerKm))
        assertEquals("5:13", FitnessTestsCalculator.formatPaceMinSec(mm.paceHalfSecPerKm))
        assertEquals("5:39", FitnessTestsCalculator.formatPaceMinSec(mm.paceMarathonSecPerKm))

        // 20m Beep schedule covers levels 1..21
        assertEquals(21, FitnessTestsCalculator.BEEP_20M_SCHEDULE.size)
        val beepResult = FitnessTestsCalculator.evaluateBeep20m(level = 10, shuttle = 5)
        assertEquals(13.0, beepResult.speedKmh, 1e-6)
        assertTrue(beepResult.cumulativeShuttles > 80)

        // Safety gate warns on BRONCO during CHASSIS_BOTTLENECK
        val safety = FitnessTestsCalculator.evaluateSafetyGate(
            testType = FitnessTestType.BRONCO,
            mismatchState = MismatchState.CHASSIS_BOTTLENECK,
            isRestReadinessBand = false,
        )
        assertFalse(safety.allowedWithoutWarning)
        assertEquals(FitnessTestType.MAF_5K, safety.recommendedSwap)
        assertEquals(4, safety.recommendedShiftDays)
    }

    @Test
    fun `F15 PB candidate gate, GPS-suspect spike flag, and YEAR partial date exclusion`() {
        val confirmed5k = PersonalRecordEntry(
            id = "pb-5k-confirmed",
            distanceBucket = PbDistanceBucket.DIST_5K,
            durationSeconds = 1185.0,
            distanceMeters = 5000.0,
            status = PbStatus.CONFIRMED,
            isGpsSuspect = false,
            datePrecision = DatePrecision.EXACT,
            dateLabel = "2026-06-15",
            year = 2026,
            month = 6,
            day = 15,
            epochDay = 20619L,
        )

        val candidate5k = PersonalRecordGate.stageIncomingCandidate(
            id = "pb-5k-cand",
            bucket = PbDistanceBucket.DIST_5K,
            durationSeconds = 1140.0,
            distanceMeters = 5000.0,
            existingConfirmed = confirmed5k,
            year = 2026,
            month = 12,
            day = 20,
            epochDay = 20807L,
        )
        assertNotNull(candidate5k)
        assertEquals(PbStatus.CANDIDATE, candidate5k.status)
        assertEquals(PbStatus.CONFIRMED, confirmed5k.status)
        assertFalse(candidate5k.isGpsSuspect)

        val gpsSpike400m = PersonalRecordGate.stageIncomingCandidate(
            id = "pb-400m-spike",
            bucket = PbDistanceBucket.DIST_400M,
            durationSeconds = 42.0,
            distanceMeters = 400.0,
            existingConfirmed = null,
            year = 2026,
            month = 12,
            day = 20,
            epochDay = 20807L,
        )
        assertNotNull(gpsSpike400m)
        assertEquals(PbStatus.CANDIDATE, gpsSpike400m.status)
        assertTrue(gpsSpike400m.isGpsSuspect)

        val yearOnlyPb = PersonalRecordEntry(
            id = "pb-year-2019",
            distanceBucket = PbDistanceBucket.DIST_10K,
            durationSeconds = 2400.0,
            distanceMeters = 10000.0,
            status = PbStatus.CONFIRMED,
            isGpsSuspect = false,
            datePrecision = DatePrecision.YEAR,
            dateLabel = "2019",
            year = 2019,
        )
        assertEquals("2019", yearOnlyPb.displayDateLabel())
        val last12Mo = PersonalRecordGate.filterLast12MonthsBest(
            records = listOf(confirmed5k, yearOnlyPb),
            referenceEpochDay = 20807L,
        )
        assertEquals(listOf(confirmed5k), last12Mo)

        val sorted = PersonalRecordGate.sortPartialDatesDescending(listOf(yearOnlyPb, confirmed5k))
        assertEquals(listOf(confirmed5k, yearOnlyPb), sorted)
    }
}
