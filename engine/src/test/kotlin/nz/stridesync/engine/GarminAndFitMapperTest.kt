package nz.stridesync.engine

import nz.stridesync.engine.coach.StarterWorkoutLibrary
import nz.stridesync.engine.coach.WorkoutStepType
import nz.stridesync.engine.garmin.ActivityDeduplicator
import nz.stridesync.engine.garmin.ActivitySourceKind
import nz.stridesync.engine.garmin.GarminPortalConstants
import nz.stridesync.engine.garmin.IngestedActivityCandidate
import nz.stridesync.engine.garmin.LocalDateAnchor
import nz.stridesync.engine.garmin.WorkoutPayloadMapper
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GarminAndFitMapperTest {

    @Test
    fun `F10 resolveHrBoundsBpm, FIT repeat step flattener, and symbolic GarminPortalConstants`() {
        assertEquals(158 to 167, WorkoutPayloadMapper.resolveHrBoundsBpm(93, 98, "HR_LTHR_PCT", 170, 190))
        assertEquals(120 to 122, WorkoutPayloadMapper.resolveHrBoundsBpm(80, 80, "HR_LTHR_PCT", 150, 190))
        assertEquals(60 to 62, WorkoutPayloadMapper.resolveHrBoundsBpm(30, 35, "HR_LTHR_PCT", 150, 190))
        assertEquals(124 to 143, WorkoutPayloadMapper.resolveHrBoundsBpm(65, 75, "HR_MAX_PCT", null, 190))

        val plan = StarterWorkoutLibrary.lthrCruiseIntervals3x8m()
        val rows = WorkoutPayloadMapper.flattenToFitSteps(plan, lthrBpm = 170, maxHrBpm = 190)

        assertEquals(5, rows.size)
        assertEquals(WorkoutStepType.WARMUP, rows[0].stepType)
        assertEquals(600L, rows[0].durationValue)

        assertEquals(WorkoutStepType.INTERVAL, rows[1].stepType)
        assertEquals(480L, rows[1].durationValue)
        assertEquals(158 to 167, rows[1].hrBoundsBpm)

        assertEquals(WorkoutStepType.RECOVERY, rows[2].stepType)
        assertEquals(120L, rows[2].durationValue)

        assertEquals(WorkoutStepType.REPEAT, rows[3].stepType)
        assertEquals("REPEAT_UNTIL_STEPS_CMPLTD", rows[3].durationTypeName)
        assertEquals(1L, rows[3].durationValue)
        assertEquals(3L, rows[3].targetValue)

        assertEquals(WorkoutStepType.COOLDOWN, rows[4].stepType)
        assertEquals(480L, rows[4].durationValue)

        // Verify GarminPortalConstants remain strictly symbolic
        assertTrue(GarminPortalConstants.OAUTH_AUTHORIZE_URL.startsWith("VERIFY_"))
        assertTrue(GarminPortalConstants.OAUTH_TOKEN_URL.startsWith("VERIFY_"))
        assertTrue(GarminPortalConstants.WORKOUT_UPLOAD_ENDPOINT.startsWith("VERIFY_"))
        assertTrue(GarminPortalConstants.WEBHOOK_SIGNATURE_HEADER.startsWith("VERIFY_"))
        assertEquals(-1, GarminPortalConstants.WORKOUT_TARGET_TYPE_HR_CUSTOM_RANGE_ID)
        assertEquals(-1, GarminPortalConstants.END_CONDITION_TIME_S_ID)

        // Verify Training API OpenAPI 3.0.1 mapping
        val apiWorkout = WorkoutPayloadMapper.toTrainingApiWorkout(
            plan = plan,
            clientWorkoutId = "cwo-cruise-1",
            lthrBpm = 170,
            maxHrBpm = 190,
        )
        assertEquals("LTHR Cruise Intervals 3x8 min", apiWorkout.workoutName)
        assertEquals("RUNNING", apiWorkout.sport)
        assertEquals(3, apiWorkout.steps.size)
        assertEquals("WorkoutStep", apiWorkout.steps[0].type)
        assertEquals("WARMUP", apiWorkout.steps[0].intensity)
        assertEquals("WorkoutRepeatStep", apiWorkout.steps[1].type)
        assertEquals("REPEAT_UNTIL_STEPS_CMPLT", apiWorkout.steps[1].repeatType)
        assertEquals(3.0, apiWorkout.steps[1].repeatValue)
        assertEquals(2, apiWorkout.steps[1].steps?.size)
        assertEquals("HEART_RATE", apiWorkout.steps[1].steps?.get(0)?.targetType)
        assertEquals(158.0, apiWorkout.steps[1].steps?.get(0)?.targetValueLow)
        assertEquals(167.0, apiWorkout.steps[1].steps?.get(0)?.targetValueHigh)
        val json = apiWorkout.toJson()
        assertTrue(json.contains("\"workoutName\":\"LTHR Cruise Intervals 3x8 min\""))
        assertTrue(json.contains("\"type\":\"WorkoutRepeatStep\""))
    }

    @Test
    fun `F11 local_date DST NZDT anchor and fuzzy deduplication priority 1 over 3`() {
        // 1766422800L is 2025-12-22T17:00:00Z (+13:00 NZDT -> 2025-12-23T06:00:00);
        // 1797958800L is 2026-12-22T17:00:00Z (+13:00 NZDT -> 2026-12-23T06:00:00).
        // Both cross midnight forward into Dec 23 instead of Dec 22 UTC.
        assertEquals(
            LocalDate.of(2025, 12, 23),
            LocalDateAnchor.deriveLocalDate(1766422800L, utcOffsetMinutes = 780),
        )
        val startEpochUtc = 1797958800L // 2026-12-22T17:00:00Z -> 2026-12-23T06:00:00+13:00
        val localDate = LocalDateAnchor.deriveLocalDate(startEpochUtc, utcOffsetMinutes = 780)
        assertEquals(LocalDate.of(2026, 12, 23), localDate)
        assertEquals("2026-12-23", LocalDateAnchor.deriveLocalDateIso(startEpochUtc, 780))

        val webhook = IngestedActivityCandidate(
            id = "wh-1",
            sourceKind = ActivitySourceKind.WEBHOOK_JSON,
            startEpochUtcSeconds = startEpochUtc,
            utcOffsetMinutes = 780,
            sport = "RUNNING",
            durationSeconds = 2500.0,
            distanceMeters = 10020.0,
            title = "Morning Tempo",
            garminActivityId = "garmin-999",
            hasStreams = false,
        )
        val manualFit = IngestedActivityCandidate(
            id = "fit-1",
            sourceKind = ActivitySourceKind.MANUAL_FIT_FULL,
            startEpochUtcSeconds = startEpochUtc + 12L,
            utcOffsetMinutes = 780,
            sport = "RUNNING",
            durationSeconds = 2470.0, // 1.2% diff
            distanceMeters = 10000.0,
            title = null,
            garminActivityId = null,
            hasStreams = true,
        )

        val deduped = ActivityDeduplicator.deduplicate(listOf(webhook, manualFit))
        assertEquals(1, deduped.size)
        val merged = deduped.single()
        assertEquals(ActivitySourceKind.MANUAL_FIT_FULL, merged.sourceKind)
        assertTrue(merged.hasStreams)
        assertEquals(10000.0, merged.distanceMeters)
        assertEquals("garmin-999", merged.garminActivityId)
        assertEquals("Morning Tempo", merged.title)

        // 45 s start diff stays 2 separate rows
        val separateRun = manualFit.copy(
            id = "fit-2",
            startEpochUtcSeconds = startEpochUtc + 45L,
        )
        val twoRows = ActivityDeduplicator.deduplicate(listOf(webhook, separateRun))
        assertEquals(2, twoRows.size)
    }
}
