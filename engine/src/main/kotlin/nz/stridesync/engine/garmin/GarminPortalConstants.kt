package nz.stridesync.engine.garmin

/**
 * Strictly symbolic placeholders for Garmin Developer Portal endpoints, IDs, and webhook headers.
 * Never invent numeric IDs or production URLs here.
 *
 * TODO(docs/04_sync_security_legal.md): Populate exact Garmin Training API, OAuth2 PKCE,
 *  and webhook verification values only after Starter Developer Portal approval.
 */
object GarminPortalConstants {
    // TODO(docs/04_sync_security_legal.md): Verify OAuth endpoints from Garmin Starter Portal
    const val OAUTH_AUTHORIZE_URL: String = "VERIFY_GARMIN_OAUTH_AUTHORIZE_URL"
    const val OAUTH_TOKEN_URL: String = "VERIFY_GARMIN_OAUTH_TOKEN_URL"

    // TODO(docs/04_sync_security_legal.md): Verify Garmin Training API workout upload endpoint
    const val WORKOUT_UPLOAD_ENDPOINT: String = "VERIFY_GARMIN_WORKOUT_UPLOAD_ENDPOINT"

    // TODO(docs/04_sync_security_legal.md): Verify webhook signature header name & verification scheme
    const val WEBHOOK_SIGNATURE_HEADER: String = "VERIFY_GARMIN_WEBHOOK_SIGNATURE_HEADER"

    // TODO(docs/04_sync_security_legal.md): Verify Garmin Training API workoutTargetTypeId values
    const val WORKOUT_TARGET_TYPE_HR_CUSTOM_RANGE_ID: Int = -1
    const val WORKOUT_TARGET_TYPE_SPEED_CUSTOM_RANGE_ID: Int = -1
    const val WORKOUT_TARGET_TYPE_OPEN_ID: Int = -1

    // TODO(docs/04_sync_security_legal.md): Verify Garmin Training API endConditionId values
    const val END_CONDITION_TIME_S_ID: Int = -1
    const val END_CONDITION_DISTANCE_M_ID: Int = -1
    const val END_CONDITION_LAP_BUTTON_ID: Int = -1

    // Symbolic ref identifiers used in canonical steps_json
    const val TARGET_REF_HR_CUSTOM_RANGE: String = "GARMIN_HR_CUSTOM_RANGE"
    const val TARGET_REF_SPEED_CUSTOM_RANGE: String = "GARMIN_SPEED_CUSTOM_RANGE"
    const val TARGET_REF_OPEN: String = "GARMIN_OPEN"
}
