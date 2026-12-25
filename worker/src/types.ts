export const MAX_WEBHOOK_BODY_BYTES = 5 * 1024 * 1024;
export const MAX_FIT_DOWNLOAD_BYTES = 15 * 1024 * 1024;
export const RELAY_EVENTS_PAGE_LIMIT = 50;
export const RELAY_ACK_MAX_IDS = 100;
export const NARRATOR_DAILY_LIMIT = 5;
export const NARRATOR_TIMEOUT_MS = 4000;
export const HANDOFF_TTL_SECONDS = 120;
export const OAUTH_STATE_TTL_SECONDS = 600;
export const RELAY_EVENT_RETENTION_SECONDS = 30 * 86400;
export const WORKOUT_LOG_RETENTION_SECONDS = 90 * 86400;

export const SYMBOLIC_PREFIX = "VERIFY_";

export function isSymbolicValue(value: string | undefined | null): boolean {
	return !value || value.trim().length === 0 || value.startsWith(SYMBOLIC_PREFIX);
}

export interface AthleteLinkRow {
	athlete_key: string;
	garmin_user_id: string;
	app_token_hash: string | null;
	consent_version: string | null;
	oauth_version: string;
	token_ciphertext: unknown;
	token_iv: unknown;
	token_expires_utc: number;
	created_utc: number;
	revoked_utc: number | null;
}

export interface RelayEventRow {
	event_id: string;
	athlete_key: string;
	event_type: string;
	garmin_ref_id: string | null;
	payload_json: string | null;
	r2_object_key: string | null;
	received_utc: number;
	acked_utc: number | null;
}

export interface WorkoutPushLogRow {
	client_workout_id: string;
	athlete_key: string;
	garmin_workout_id: string | null;
	scheduled_date: string;
	status: string;
	http_status: number | null;
	updated_utc: number;
}

export function jsonResponse(body: unknown, status = 200, headers?: Record<string, string>): Response {
	return new Response(JSON.stringify(body), {
		status,
		headers: {
			"content-type": "application/json; charset=utf-8",
			...headers,
		},
	});
}

export function nowUtcSeconds(): number {
	return Math.floor(Date.now() / 1000);
}
