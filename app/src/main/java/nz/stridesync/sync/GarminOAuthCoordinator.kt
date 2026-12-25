package nz.stridesync.sync

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import nz.stridesync.core.security.RelaySecretsStore
import java.util.UUID

sealed interface OAuthClaimResult {
    data class BrowserLaunched(val athleteKey: String, val authorizeUrl: String) : OAuthClaimResult
    data class Connected(val athleteKey: String) : OAuthClaimResult
    data class PortalUnverified(val authorizeUrl: String) : OAuthClaimResult
    data class Failed(val reason: String) : OAuthClaimResult
}

/**
 * Coordinates Garmin OAuth 2.0 PKCE via Chrome Custom Tabs against the Cloudflare Worker relay
 * (GET /v1/auth/start?userId=... -> stridesync://oauth/success) while retaining compatibility
 * with the single-use handoff callback (stridesync://auth/done?code=... -> POST /v1/auth/claim).
 */
class GarminOAuthCoordinator(
    private val secretsStore: RelaySecretsStore,
    private val apiClient: RelayApiClient,
) {
    suspend fun prepareAndLaunchCustomTab(
        activityContext: Context,
        deviceId: String = UUID.randomUUID().toString(),
        consentVersion: String = DEFAULT_CONSENT_VERSION,
    ): OAuthClaimResult {
        val athleteKey = secretsStore.getOrCreateAthleteKey()
        val startUrl = apiClient.buildDirectOAuthStartUrl(athleteKey)
        if (apiClient.relayOrigin.contains("VERIFY_") || startUrl.contains("VERIFY_")) {
            return OAuthClaimResult.PortalUnverified(startUrl)
        }
        return try {
            val customTabsIntent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            customTabsIntent.launchUrl(activityContext, Uri.parse(startUrl))
            OAuthClaimResult.BrowserLaunched(athleteKey = athleteKey, authorizeUrl = startUrl)
        } catch (e: Exception) {
            OAuthClaimResult.Failed(e.message ?: "Failed to launch Garmin OAuth Custom Tab")
        }
    }

    suspend fun handleOAuthSuccessCallback(
        consentVersion: String = DEFAULT_CONSENT_VERSION,
    ): OAuthClaimResult {
        val athleteKey = secretsStore.getOrCreateAthleteKey()
        return try {
            val status = apiClient.getConnectionStatus(athleteKey)
            if (!status.connected) {
                return OAuthClaimResult.Failed("Garmin connection not confirmed on relay yet")
            }
            val tokenToStore = status.sessionToken
                ?.takeIf { it.isNotBlank() }
                ?.let { "$DIRECT_TOKEN_PREFIX$it" }
                ?: DIRECT_RELAY_TOKEN_MARKER
            secretsStore.saveRelayBearerToken(
                athleteKey = athleteKey,
                relayBearerToken = tokenToStore,
                consentVersion = consentVersion,
            )
            OAuthClaimResult.Connected(athleteKey)
        } catch (e: Exception) {
            OAuthClaimResult.Failed(e.message ?: "Failed to verify Garmin connection")
        }
    }

    suspend fun handleAuthDoneCallback(
        callbackUri: Uri?,
        consentVersion: String = DEFAULT_CONSENT_VERSION,
    ): OAuthClaimResult {
        val handoffCode = extractHandoffCode(callbackUri)
            ?: return OAuthClaimResult.Failed("Missing handoff code in callback URI")

        val athleteKey = secretsStore.getOrCreateAthleteKey()
        return try {
            val claim = apiClient.authClaim(
                handoffCode = handoffCode,
                athleteKey = athleteKey,
            )
            if (!claim.garminConnected || claim.relayBearerToken.isBlank()) {
                return OAuthClaimResult.Failed("Claim did not establish Garmin connection")
            }
            secretsStore.saveRelayBearerToken(
                athleteKey = athleteKey,
                relayBearerToken = claim.relayBearerToken,
                consentVersion = consentVersion,
            )
            OAuthClaimResult.Connected(athleteKey)
        } catch (e: Exception) {
            OAuthClaimResult.Failed(e.message ?: "OAuth claim failed")
        }
    }

    companion object {
        const val DEFAULT_CONSENT_VERSION = "2026-12-v1"
        const val DIRECT_RELAY_TOKEN_MARKER = "DIRECT_WORKER_RELAY_SESSION"
        const val DIRECT_TOKEN_PREFIX = "direct_v1:"

        fun isDirectToken(token: String?): Boolean {
            if (token.isNullOrBlank()) return false
            return token == DIRECT_RELAY_TOKEN_MARKER || token.startsWith(DIRECT_TOKEN_PREFIX)
        }

        fun extractRawDirectBearer(token: String?): String? {
            if (token.isNullOrBlank()) return null
            return when {
                token.startsWith(DIRECT_TOKEN_PREFIX) ->
                    token.removePrefix(DIRECT_TOKEN_PREFIX).takeIf { it.isNotBlank() }
                token == DIRECT_RELAY_TOKEN_MARKER -> token
                else -> null
            }
        }

        fun isDirectOAuthSuccessUri(uri: Uri?): Boolean {
            if (uri == null) return false
            return uri.scheme == "stridesync" && uri.host == "oauth" && uri.path == "/success"
        }

        fun extractHandoffCode(uri: Uri?): String? {
            if (uri == null) return null
            val isCustomDone = uri.scheme == "stridesync" && uri.host == "auth" && uri.path == "/done"
            val isAppLinkDone = uri.scheme == "https" && uri.path?.endsWith("/auth/done") == true
            if (!isCustomDone && !isAppLinkDone) return null
            return uri.getQueryParameter("code")?.takeIf { it.isNotBlank() }
        }
    }
}
