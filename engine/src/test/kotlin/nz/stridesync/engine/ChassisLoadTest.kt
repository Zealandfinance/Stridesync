package nz.stridesync.engine

import nz.stridesync.engine.load.ChassisLoadCalculator
import nz.stridesync.engine.load.SportCategory
import nz.stridesync.engine.load.SurfaceType
import kotlin.test.Test
import kotlin.test.assertEquals

class ChassisLoadTest {

    private val tol = 0.05

    @Test
    fun `F03 ChassisLoad matches road, corrected hilly trail 99_17, clamps, and cross-train fixtures`() {
        val flatEasyRoad = ChassisLoadCalculator.calculate(
            durationMinutes = 60.0,
            wChassis = SportCategory.RUN_ROAD.defaultChassisWeight,
            fSurface = SurfaceType.ROAD.defaultSurfaceFactor,
            gapSpeedMps = 3.0,
            easySpeedMps = 3.0,
            elevationGainM = 0.0,
            elevationLossM = 0.0,
        )
        assertEquals(50.00, flatEasyRoad, tol)

        // Corrected F03 hilly trail race = 99.17
        val hillyTrailRace = ChassisLoadCalculator.calculate(
            durationMinutes = 60.0,
            wChassis = SportCategory.RUN_TRAIL.defaultChassisWeight,
            fSurface = SurfaceType.TRAIL.defaultSurfaceFactor,
            gapSpeedMps = 3.6,
            easySpeedMps = 3.0,
            elevationGainM = 333.0,
            elevationLossM = 600.0,
        )
        assertEquals(99.17, hillyTrailRace, tol)

        val gradeClampCap = ChassisLoadCalculator.calculate(
            durationMinutes = 60.0,
            wChassis = 1.15,
            fSurface = 1.08,
            gapSpeedMps = 3.0,
            easySpeedMps = 3.0,
            elevationGainM = 1000.0,
            elevationLossM = 1500.0,
        )
        assertEquals(90.04, gradeClampCap, tol)

        val speedClampHigh = ChassisLoadCalculator.calculate(
            durationMinutes = 10.0,
            wChassis = SportCategory.RUN_TRACK.defaultChassisWeight,
            fSurface = SurfaceType.TRACK.defaultSurfaceFactor,
            gapSpeedMps = 5.25,
            easySpeedMps = 3.0,
            elevationGainM = 0.0,
            elevationLossM = 0.0,
        )
        assertEquals(13.18, speedClampHigh, tol)

        val speedClampLow = ChassisLoadCalculator.calculate(
            durationMinutes = 30.0,
            wChassis = 1.00,
            fSurface = 1.00,
            gapSpeedMps = 2.1,
            easySpeedMps = 3.0,
            elevationGainM = 0.0,
            elevationLossM = 0.0,
        )
        assertEquals(18.75, speedClampLow, tol)

        val cyclingSteady = ChassisLoadCalculator.calculate(
            durationMinutes = 60.0,
            wChassis = SportCategory.CYCLING.defaultChassisWeight,
            fSurface = 1.00,
            gapSpeedMps = 1.0,
            easySpeedMps = 1.0,
            elevationGainM = 0.0,
            elevationLossM = 0.0,
        )
        assertEquals(15.00, cyclingSteady, tol)

        val swimZero = ChassisLoadCalculator.calculate(
            durationMinutes = 45.0,
            wChassis = SportCategory.SWIMMING.defaultChassisWeight,
            fSurface = 1.00,
            gapSpeedMps = 1.0,
            easySpeedMps = 1.0,
        )
        assertEquals(0.00, swimZero, tol)
    }
}
