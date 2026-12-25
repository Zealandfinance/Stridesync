package nz.stridesync.engine

import nz.stridesync.engine.load.DualLoadTracker
import nz.stridesync.engine.load.LoadMetricsState
import nz.stridesync.engine.load.MismatchState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DualCtlAndMismatchTest {

    private val tol = 0.02

    @Test
    fun `F04 Dual CTL ATL TSB EMAs, ACWR gate below 15, and mismatch catch-all`() {
        val result = DualLoadTracker.stepDay(
            previousEngine = LoadMetricsState(ctl = 40.0, atl = 40.0),
            previousChassis = LoadMetricsState(ctl = 40.0, atl = 40.0),
            todayEngineLoad = 82.0,
            todayChassisLoad = 96.0,
            engineAbsFactor = 1.10,
        )

        assertEquals(0.00, result.engine.tsbEntering, tol)
        assertEquals(41.00, result.engine.ctl, tol)
        assertEquals(46.00, result.engine.atl, tol)
        assertEquals(-5.00, result.engine.tsbEod, tol)
        assertEquals(1.12, assertNotNull(result.engine.acwr), tol)
        // Readiness factor applied solely to engine_atl_eff
        assertEquals(46.00 * 1.10, result.engineAtlEff, tol)

        assertEquals(0.00, result.chassis.tsbEntering, tol)
        assertEquals(42.00, result.chassis.ctl, tol)
        assertEquals(48.00, result.chassis.atl, tol)
        assertEquals(-6.00, result.chassis.tsbEod, tol)
        assertEquals(1.14, assertNotNull(result.chassis.acwr), tol)

        // ACWR gate below CTL 15.0
        assertNull(DualLoadTracker.acwrOrNull(ctl = 14.99, atl = 35.0))
        assertEquals(2.33, assertNotNull(DualLoadTracker.acwrOrNull(ctl = 15.00, atl = 35.0)), tol)

        // Mismatch cases
        assertEquals(
            MismatchState.CHASSIS_BOTTLENECK,
            DualLoadTracker.classifyMismatch(
                engineTsbEntering = 4.2,
                chassisTsbEntering = -22.5,
                acwrChassis = 1.25,
                chassisCtl7dDelta = 4.0,
            ),
        )
        assertEquals(
            MismatchState.CHASSIS_BOTTLENECK,
            DualLoadTracker.classifyMismatch(
                engineTsbEntering = 1.0,
                chassisTsbEntering = -14.0,
                acwrChassis = 1.35,
                chassisCtl7dDelta = 3.0,
            ),
        )
        assertEquals(
            MismatchState.ENGINE_BOTTLENECK,
            DualLoadTracker.classifyMismatch(
                engineTsbEntering = -21.0,
                chassisTsbEntering = -8.0,
                hrvBelowBaselineConsecutiveDays = 0,
            ),
        )
        assertEquals(
            MismatchState.ENGINE_BOTTLENECK,
            DualLoadTracker.classifyMismatch(
                engineTsbEntering = 2.0,
                chassisTsbEntering = -4.0,
                hrvBelowBaselineConsecutiveDays = 2,
            ),
        )
        assertEquals(
            MismatchState.BOTH_OVERREACHED,
            DualLoadTracker.classifyMismatch(
                engineTsbEntering = -26.0,
                chassisTsbEntering = -25.0,
            ),
        )
        assertEquals(
            MismatchState.BOTH_OVERREACHED,
            DualLoadTracker.classifyMismatch(
                engineTsbEntering = -26.0,
                chassisTsbEntering = -24.0,
            ),
        )
    }
}
