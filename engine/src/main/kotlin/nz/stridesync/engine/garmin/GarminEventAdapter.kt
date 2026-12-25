package nz.stridesync.engine.garmin

import nz.stridesync.engine.taper.RaceEventSpec

sealed interface GarminEventSyncOutcome {
    data class PortalAwaitingConfirmation(val message: String) : GarminEventSyncOutcome
    data class Synced(val events: List<RaceEventSpec>) : GarminEventSyncOutcome
}

/**
 * Adapter boundary for Garmin Connect Race Calendar sync.
 * Remains strictly stubbed while GarminPortalConstants holds unverified VERIFY_* placeholders.
 */
interface GarminEventAdapter {
    val isPortalConfirmed: Boolean
    fun fetchUpcomingRaceEvents(): GarminEventSyncOutcome
}

class PortalPendingGarminEventAdapter(
    private val portalConfirmedOverride: Boolean? = null,
) : GarminEventAdapter {

    override val isPortalConfirmed: Boolean
        get() = portalConfirmedOverride ?: isConstantsConfirmed()

    override fun fetchUpcomingRaceEvents(): GarminEventSyncOutcome {
        if (!isPortalConfirmed) {
            return GarminEventSyncOutcome.PortalAwaitingConfirmation(
                message = "Garmin Race Sync (awaiting portal confirmation)",
            )
        }
        // TODO(docs/04_sync_security_legal.md): Wire verified Garmin Race Calendar endpoint once Starter Portal approves.
        return GarminEventSyncOutcome.Synced(emptyList())
    }

    private fun isConstantsConfirmed(): Boolean {
        return !GarminPortalConstants.OAUTH_AUTHORIZE_URL.startsWith("VERIFY_") &&
            !GarminPortalConstants.WORKOUT_UPLOAD_ENDPOINT.startsWith("VERIFY_") &&
            GarminPortalConstants.END_CONDITION_TIME_S_ID >= 0
    }
}
