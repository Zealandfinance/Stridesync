import {
	aesGcmDecrypt,
	aesGcmEncrypt,
	constantTimeEqual,
	fromBase64Url,
	pkceChallengeS256,
	randomTokenBase64Url,
	sha256Hex,
	toBase64Url,
} from "./crypto.ts";
import {
	MAX_FIT_DOWNLOAD_BYTES,
	MAX_WEBHOOK_BODY_BYTES,
	OAUTH_STATE_TTL_SECONDS,
	isSymbolicValue,
	jsonResponse,
	nowUtcSeconds,
} from "./types.ts";
import { isAllowedFitDownloadUrl, verifyGarminIngress } from "./webhook.ts";

const GARMIN_OAUTH_CONFIRM_URL = "https://connect.garmin.com/oauth2Confirm";
const GARMIN_OAUTH_TOKEN_URL = "https://connectapi.garmin.com/di-oauth2-service/oauth/token";
const GARMIN_USER_ID_API_URL = "https://apis.garmin.com/wellness-api/rest/user/id";
const WORKER_OAUTH_CALLBACK_URL = "https://worker.wellywind.workers.dev/v1/auth/callback";
const APP_OAUTH_SUCCESS_REDIRECT = "stridesync://oauth/success";
const TOKEN_EXPIRY_BUFFER_SECONDS = 600;
const DIRECT_TOKEN_PREFIX_GCM = "gcm_v1:";
const SESSION_CLAIM_TTL_SECONDS = 600;

async function encryptDirectSecret(
	plaintext: string,
	env: Cloudflare.Env,
	appUserId: string,
): Promise<string> {
	if (isSymbolicValue(env.TOKEN_ENCRYPTION_KEY_B64)) {
		throw new Error("TOKEN_ENCRYPTION_KEY_B64_NOT_CONFIGURED");
	}
	const { ciphertext, iv } = await aesGcmEncrypt(
		plaintext,
		env.TOKEN_ENCRYPTION_KEY_B64,
		`${appUserId}|direct_garmin_oauth`,
	);
	return `${DIRECT_TOKEN_PREFIX_GCM}${toBase64Url(iv)}:${toBase64Url(ciphertext)}`;
}

async function decryptDirectSecret(
	stored: string,
	env: Cloudflare.Env,
	appUserId: string,
): Promise<string> {
	if (!stored.startsWith(DIRECT_TOKEN_PREFIX_GCM)) {
		// Legacy plaintext compatibility for pre-upgrade D1 rows
		return stored;
	}
	const rest = stored.slice(DIRECT_TOKEN_PREFIX_GCM.length);
	const sep = rest.indexOf(":");
	if (sep <= 0) {
		throw new Error("CORRUPT_DIRECT_CIPHERTEXT");
	}
	const iv = fromBase64Url(rest.slice(0, sep));
	const ciphertext = fromBase64Url(rest.slice(sep + 1));
	return aesGcmDecrypt(
		ciphertext,
		iv,
		env.TOKEN_ENCRYPTION_KEY_B64,
		`${appUserId}|direct_garmin_oauth`,
	);
}

export interface DirectSessionTokenRow {
	app_user_id: string;
	token_hash: string;
	pending_token_ct: string | null;
	claimed_at: number | null;
	created_at: number;
}

/**
 * Enforces per-device 256-bit bearer auth on direct relay routes when a
 * `direct_session_tokens` row exists for `appUserId`. When no token row
 * exists (pre-upgrade D1 / legacy mock tests), permits legacy fallback.
 */
export async function verifyDirectSessionAuth(
	request: Request,
	appUserId: string,
	env: Cloudflare.Env,
): Promise<boolean> {
	let tokenRow: DirectSessionTokenRow | null = null;
	try {
		tokenRow = await env.DB.prepare(
			"SELECT app_user_id, token_hash, pending_token_ct, claimed_at, created_at FROM direct_session_tokens WHERE app_user_id = ? LIMIT 1",
		)
			.bind(appUserId)
			.first<DirectSessionTokenRow>();
	} catch {
		return true;
	}
	if (!tokenRow) {
		return true;
	}
	const authHeader = request.headers.get("authorization") ?? "";
	if (!authHeader.toLowerCase().startsWith("bearer ")) {
		return false;
	}
	const rawToken = authHeader.slice(7).trim();
	if (!rawToken) return false;
	const providedHash = await sha256Hex(rawToken);
	return constantTimeEqual(providedHash, tokenRow.token_hash);
}

interface OAuthStateRow {
	state: string;
	code_verifier: string;
	app_user_id: string;
	created_at: number;
}

interface GarminOAuthTokenResponse {
	access_token?: string;
	refresh_token?: string;
	expires_in?: number;
}

interface GarminUserIdResponse {
	userId?: string;
	user_id?: string;
}

interface GarminActivityPushItem {
	summaryId?: string | number;
	summary_id?: string | number;
	activityId?: string | number;
	userId?: string;
	garmin_user_id?: string;
	activityType?: string;
	activity_type?: string;
	startTimeInSeconds?: number;
	start_time_seconds?: number;
	durationInSeconds?: number;
	duration_seconds?: number;
	distanceInMeters?: number;
	distance_meters?: number;
	averageHeartRateInBeatsPerMinute?: number;
	avg_hr?: number;
	callbackURL?: string;
	fileUrl?: string;
	fileType?: string;
}

interface GarminWellnessPushItem {
	userId?: string;
	garmin_user_id?: string;
	calendarDate?: string;
	restingHeartRateInBeatsPerMinute?: number;
	averageStressLevel?: number;
	bodyBatteryHighestValue?: number;
	overallSleepScore?: number;
	sleepScores?: { overall?: { value?: number } };
	durationInSeconds?: number;
	lastNightAvg?: number;
	weeklyAvg?: number;
}

export interface GarminConnectionRow {
	app_user_id: string;
	garmin_user_id: string;
	access_token: string;
	refresh_token: string | null;
	expires_at: number;
	updated_at: number;
}

/**
 * Loads the Garmin OAuth connection for [appUserId] and refreshes the access_token via
 * GARMIN_OAUTH_TOKEN_URL if within expiry window and refresh_token is available.
 */
export async function getValidGarminConnection(
	appUserId: string,
	env: Cloudflare.Env,
): Promise<GarminConnectionRow | null> {
	const row = await env.DB.prepare(
		`SELECT app_user_id, garmin_user_id, access_token, refresh_token, expires_at, updated_at
		 FROM garmin_connections
		 WHERE app_user_id = ?
		 ORDER BY updated_at DESC
		 LIMIT 1`,
	)
		.bind(appUserId)
		.first<GarminConnectionRow>();

	if (!row) return null;

	const plainAccessToken = await decryptDirectSecret(row.access_token, env, row.app_user_id);
	const plainRefreshToken = row.refresh_token
		? await decryptDirectSecret(row.refresh_token, env, row.app_user_id)
		: null;

	const now = nowUtcSeconds();
	if (
		row.expires_at <= now &&
		plainRefreshToken &&
		env.GARMIN_CLIENT_ID &&
		env.GARMIN_CLIENT_SECRET
	) {
		const refreshRes = await fetch(GARMIN_OAUTH_TOKEN_URL, {
			method: "POST",
			headers: { "content-type": "application/x-www-form-urlencoded" },
			body: new URLSearchParams({
				grant_type: "refresh_token",
				client_id: env.GARMIN_CLIENT_ID,
				client_secret: env.GARMIN_CLIENT_SECRET,
				refresh_token: plainRefreshToken,
			}).toString(),
		});
		if (refreshRes.ok) {
			const tokenData = (await refreshRes.json()) as GarminOAuthTokenResponse;
			if (tokenData.access_token) {
				const expiresIn =
					typeof tokenData.expires_in === "number" && Number.isFinite(tokenData.expires_in)
						? Math.floor(tokenData.expires_in)
						: 3600;
				const nextExpiresAt = now + Math.max(0, expiresIn - TOKEN_EXPIRY_BUFFER_SECONDS);
				const nextRefresh = tokenData.refresh_token ?? plainRefreshToken;
				const encAccess = await encryptDirectSecret(tokenData.access_token, env, row.app_user_id);
				const encRefresh = nextRefresh
					? await encryptDirectSecret(nextRefresh, env, row.app_user_id)
					: null;
				await env.DB.prepare(
					`UPDATE garmin_connections
					 SET access_token = ?, refresh_token = ?, expires_at = ?, updated_at = ?
					 WHERE app_user_id = ?`,
				)
					.bind(encAccess, encRefresh, nextExpiresAt, now, row.app_user_id)
					.run();
				return {
					...row,
					access_token: tokenData.access_token,
					refresh_token: nextRefresh,
					expires_at: nextExpiresAt,
					updated_at: now,
				};
			}
		}
	}

	return {
		...row,
		access_token: plainAccessToken,
		refresh_token: plainRefreshToken,
	};
}

/**
 * GET /v1/auth/start?userId=<app_user_id>
 * Generates PKCE verifier/challenge + random state, persists in D1 oauth_states,
 * and 302 redirects to Garmin Connect OAuth 2.0 confirmation.
 */
export async function handleDirectOAuthStart(
	request: Request,
	env: Cloudflare.Env,
): Promise<Response> {
	const url = new URL(request.url);
	const appUserId = url.searchParams.get("userId")?.trim() ?? "";
	if (appUserId.length === 0) {
		return jsonResponse({ error: "MISSING_USER_ID" }, 400);
	}
	if (!env.GARMIN_CLIENT_ID || env.GARMIN_CLIENT_ID.trim().length === 0) {
		return jsonResponse({ error: "GARMIN_CLIENT_ID_NOT_CONFIGURED" }, 500);
	}

	const state = randomTokenBase64Url(32);
	const codeVerifier = randomTokenBase64Url(32);
	const codeChallenge = await pkceChallengeS256(codeVerifier);
	const createdAt = nowUtcSeconds();

	await env.DB.prepare(
		`INSERT INTO oauth_states (state, code_verifier, app_user_id, created_at)
		 VALUES (?, ?, ?, ?)`,
	)
		.bind(state, codeVerifier, appUserId, createdAt)
		.run();

	const params = new URLSearchParams({
		response_type: "code",
		client_id: env.GARMIN_CLIENT_ID,
		redirect_uri: WORKER_OAUTH_CALLBACK_URL,
		code_challenge: codeChallenge,
		code_challenge_method: "S256",
		state,
	});

	return new Response(null, {
		status: 302,
		headers: {
			location: `${GARMIN_OAUTH_CONFIRM_URL}?${params.toString()}`,
			"cache-control": "no-store",
		},
	});
}

/**
 * GET /v1/auth/callback?code=...&state=...
 * Consumes state from D1 oauth_states, exchanges authorization code for tokens,
 * resolves Garmin userId, upserts into garmin_connections, and redirects to stridesync://oauth/success.
 */
export async function handleDirectOAuthCallback(
	request: Request,
	env: Cloudflare.Env,
): Promise<Response> {
	const url = new URL(request.url);
	const code = url.searchParams.get("code")?.trim() ?? "";
	const state = url.searchParams.get("state")?.trim() ?? "";
	if (code.length === 0 || state.length === 0) {
		return jsonResponse({ error: "MISSING_CODE_OR_STATE" }, 400);
	}

	const [lookupRes] = await env.DB.batch([
		env.DB.prepare(
			"SELECT state, code_verifier, app_user_id, created_at FROM oauth_states WHERE state = ? LIMIT 1",
		).bind(state),
		env.DB.prepare("DELETE FROM oauth_states WHERE state = ?").bind(state),
	]);

	const stateRow = (lookupRes.results?.[0] as OAuthStateRow | undefined) ?? null;
	const now = nowUtcSeconds();
	if (!stateRow || now - stateRow.created_at > OAUTH_STATE_TTL_SECONDS) {
		return jsonResponse({ error: "INVALID_OR_EXPIRED_STATE" }, 400);
	}

	const tokenRes = await fetch(GARMIN_OAUTH_TOKEN_URL, {
		method: "POST",
		headers: { "content-type": "application/x-www-form-urlencoded" },
		body: new URLSearchParams({
			grant_type: "authorization_code",
			client_id: env.GARMIN_CLIENT_ID,
			client_secret: env.GARMIN_CLIENT_SECRET,
			code,
			code_verifier: stateRow.code_verifier,
			redirect_uri: WORKER_OAUTH_CALLBACK_URL,
		}).toString(),
	});

	if (!tokenRes.ok) {
		return jsonResponse(
			{ error: "GARMIN_TOKEN_EXCHANGE_FAILED", status: tokenRes.status },
			502,
		);
	}

	const tokenData = (await tokenRes.json()) as GarminOAuthTokenResponse;
	if (!tokenData.access_token) {
		return jsonResponse({ error: "GARMIN_TOKEN_MISSING" }, 502);
	}

	const userIdRes = await fetch(GARMIN_USER_ID_API_URL, {
		method: "GET",
		headers: {
			authorization: `Bearer ${tokenData.access_token}`,
			accept: "application/json",
		},
	});
	if (!userIdRes.ok) {
		return jsonResponse(
			{ error: "GARMIN_USER_ID_FETCH_FAILED", status: userIdRes.status },
			502,
		);
	}

	const userIdData = (await userIdRes.json()) as GarminUserIdResponse;
	const garminUserId = (userIdData.userId ?? userIdData.user_id ?? "").trim();
	if (garminUserId.length === 0) {
		return jsonResponse({ error: "GARMIN_USER_ID_MISSING" }, 502);
	}

	const expiresIn = typeof tokenData.expires_in === "number" && Number.isFinite(tokenData.expires_in)
		? Math.floor(tokenData.expires_in)
		: 3600;
	const expiresAt = now + Math.max(0, expiresIn - TOKEN_EXPIRY_BUFFER_SECONDS);

	const encAccess = await encryptDirectSecret(tokenData.access_token, env, stateRow.app_user_id);
	const encRefresh = tokenData.refresh_token
		? await encryptDirectSecret(tokenData.refresh_token, env, stateRow.app_user_id)
		: null;
	const rawSessionToken = randomTokenBase64Url(32);
	const sessionTokenHash = await sha256Hex(rawSessionToken);
	const pendingSessionCt = await encryptDirectSecret(rawSessionToken, env, stateRow.app_user_id);

	const batchStatements: D1PreparedStatement[] = [
		env.DB.prepare(
			"DELETE FROM garmin_connections WHERE garmin_user_id = ? AND app_user_id != ?",
		).bind(garminUserId, stateRow.app_user_id),
		env.DB.prepare(
			`INSERT INTO garmin_connections (
				app_user_id, garmin_user_id, access_token, refresh_token, expires_at, updated_at
			) VALUES (?, ?, ?, ?, ?, ?)
			ON CONFLICT(app_user_id) DO UPDATE SET
				garmin_user_id = excluded.garmin_user_id,
				access_token = excluded.access_token,
				refresh_token = excluded.refresh_token,
				expires_at = excluded.expires_at,
				updated_at = excluded.updated_at`,
		).bind(
			stateRow.app_user_id,
			garminUserId,
			encAccess,
			encRefresh,
			expiresAt,
			now,
		),
		env.DB.prepare(
			`INSERT INTO direct_session_tokens (
				app_user_id, token_hash, pending_token_ct, claimed_at, created_at
			) VALUES (?, ?, ?, NULL, ?)
			ON CONFLICT(app_user_id) DO UPDATE SET
				token_hash = excluded.token_hash,
				pending_token_ct = excluded.pending_token_ct,
				claimed_at = NULL,
				created_at = excluded.created_at`,
		).bind(stateRow.app_user_id, sessionTokenHash, pendingSessionCt, now),
	];

	await env.DB.batch(batchStatements);

	return new Response(null, {
		status: 302,
		headers: {
			location: APP_OAUTH_SUCCESS_REDIRECT,
			"cache-control": "no-store",
		},
	});
}

/**
 * GET /v1/webhooks/garmin?challenge=...
 * Echoes Garmin webhook endpoint verification challenge as JSON HTTP 200.
 */
export function handleGarminWebhookChallenge(request: Request): Response {
	const url = new URL(request.url);
	const challenge = url.searchParams.get("challenge");
	if (challenge === null) {
		return jsonResponse({ error: "MISSING_CHALLENGE" }, 400);
	}
	return jsonResponse({ challenge }, 200);
}

function asFiniteNumber(value: unknown): number | null {
	return typeof value === "number" && Number.isFinite(value) ? value : null;
}

function asFiniteInt(value: unknown): number | null {
	const num = asFiniteNumber(value);
	return num === null ? null : Math.trunc(num);
}

function sanitizeKeyPart(value: string): string {
	return value.replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 96) || "unknown";
}

async function tryStoreFitFromWebhook(
	item: GarminActivityPushItem,
	garminUserId: string,
	summaryId: string,
	env: Cloudflare.Env,
): Promise<string | null> {
	const downloadUrl =
		typeof item.callbackURL === "string"
			? item.callbackURL
			: typeof item.fileUrl === "string"
				? item.fileUrl
				: null;
	if (!downloadUrl || !isAllowedFitDownloadUrl(downloadUrl)) {
		return null;
	}
	const fileType = typeof item.fileType === "string" ? item.fileType.toUpperCase() : "FIT";
	if (fileType !== "FIT") {
		return null;
	}
	try {
		const fitRes = await fetch(downloadUrl);
		if (!fitRes.ok) {
			return null;
		}
		const fitBuf = await fitRes.arrayBuffer();
		if (fitBuf.byteLength === 0 || fitBuf.byteLength > MAX_FIT_DOWNLOAD_BYTES) {
			return null;
		}
		const r2Key = `fit/direct/${sanitizeKeyPart(garminUserId || "unknown")}/${sanitizeKeyPart(summaryId)}.fit`;
		await env.FIT_BUCKET.put(r2Key, fitBuf, {
			httpMetadata: { contentType: "application/vnd.ant.fit" },
		});
		return r2Key;
	} catch {
		return null;
	}
}

/**
 * POST /v1/webhooks/garmin
 * Parses Garmin push payload arrays (`activities`, `activityDetails`, `manuallyUpdatedActivities`,
 * `activityFiles`), upserts idempotently into D1 garmin_activities on summary_id in batches <= 45,
 * stores any delivered `.fit` bytes in R2 FIT_BUCKET, and returns HTTP 200 quickly.
 */
export async function handleGarminWebhookPush(
	request: Request,
	env: Cloudflare.Env,
): Promise<Response> {
	const contentLength = Number(request.headers.get("content-length") ?? "0");
	if (Number.isFinite(contentLength) && contentLength > MAX_WEBHOOK_BODY_BYTES) {
		return jsonResponse({ error: "PAYLOAD_TOO_LARGE" }, 413);
	}

	const rawBytes = new Uint8Array(await request.arrayBuffer());
	if (rawBytes.byteLength > MAX_WEBHOOK_BODY_BYTES) {
		return jsonResponse({ error: "PAYLOAD_TOO_LARGE" }, 413);
	}

	const rawText = new TextDecoder().decode(rawBytes);
	const verified = await verifyGarminIngress(request, rawText, env);
	if (!verified) {
		return jsonResponse({ error: "INVALID_WEBHOOK_SIGNATURE" }, 401);
	}

	let parsed: unknown;
	try {
		parsed = JSON.parse(rawText);
	} catch {
		return jsonResponse({ error: "INVALID_JSON" }, 400);
	}

	const taggedItems: Array<{ item: GarminActivityPushItem; isActivityFile: boolean }> = [];
	if (Array.isArray(parsed)) {
		for (const item of parsed) {
			if (item && typeof item === "object") {
				taggedItems.push({ item: item as GarminActivityPushItem, isActivityFile: false });
			}
		}
	} else if (parsed && typeof parsed === "object") {
		const record = parsed as Record<string, unknown>;
		for (const key of ["activities", "activityDetails", "manuallyUpdatedActivities", "activityFiles"]) {
			const arr = record[key];
			if (Array.isArray(arr)) {
				for (const item of arr) {
					if (item && typeof item === "object") {
						taggedItems.push({
							item: item as GarminActivityPushItem,
							isActivityFile: key === "activityFiles",
						});
					}
				}
			}
		}
	}

	const receivedAt = nowUtcSeconds();
	const statements: D1PreparedStatement[] = [];

	for (const { item, isActivityFile } of taggedItems) {
		const rawSummaryId = item.summaryId ?? item.summary_id ?? item.activityId;
		if (rawSummaryId === undefined || rawSummaryId === null) continue;
		const summaryId = String(rawSummaryId).trim();
		if (summaryId.length === 0) continue;

		const garminUserId = String(item.userId ?? item.garmin_user_id ?? "").trim();
		const activityType = typeof item.activityType === "string"
			? item.activityType
			: typeof item.activity_type === "string"
				? item.activity_type
				: null;
		const startTimeSeconds = asFiniteInt(item.startTimeInSeconds ?? item.start_time_seconds);
		const durationSeconds = asFiniteInt(item.durationInSeconds ?? item.duration_seconds);
		const distanceMeters = asFiniteNumber(item.distanceInMeters ?? item.distance_meters);
		const avgHr = asFiniteNumber(item.averageHeartRateInBeatsPerMinute ?? item.avg_hr);
		const rawJson = JSON.stringify(item);
		const r2FitKey = isActivityFile
			? await tryStoreFitFromWebhook(item, garminUserId, summaryId, env)
			: null;

		statements.push(
			env.DB.prepare(
				`INSERT INTO garmin_activities (
					summary_id, garmin_user_id, activity_type, start_time_seconds,
					duration_seconds, distance_meters, avg_hr, raw_json, r2_fit_key, received_at
				) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT(summary_id) DO UPDATE SET
					garmin_user_id = COALESCE(NULLIF(excluded.garmin_user_id, ''), garmin_activities.garmin_user_id),
					activity_type = COALESCE(excluded.activity_type, garmin_activities.activity_type),
					start_time_seconds = COALESCE(excluded.start_time_seconds, garmin_activities.start_time_seconds),
					duration_seconds = COALESCE(excluded.duration_seconds, garmin_activities.duration_seconds),
					distance_meters = COALESCE(excluded.distance_meters, garmin_activities.distance_meters),
					avg_hr = COALESCE(excluded.avg_hr, garmin_activities.avg_hr),
					raw_json = excluded.raw_json,
					r2_fit_key = COALESCE(excluded.r2_fit_key, garmin_activities.r2_fit_key),
					received_at = excluded.received_at`,
			).bind(
				summaryId,
				garminUserId,
				activityType,
				startTimeSeconds,
				durationSeconds,
				distanceMeters,
				avgHr,
				rawJson,
				r2FitKey,
				receivedAt,
			),
		);
	}

	const wellnessItems: GarminWellnessPushItem[] = [];
	if (!Array.isArray(parsed) && parsed && typeof parsed === "object") {
		const record = parsed as Record<string, unknown>;
		for (const wKey of ["dailies", "sleeps", "hrv"]) {
			const arr = record[wKey];
			if (Array.isArray(arr)) {
				for (const item of arr) {
					if (item && typeof item === "object") {
						wellnessItems.push(item as GarminWellnessPushItem);
					}
				}
			}
		}
	}

	for (const w of wellnessItems) {
		const garminUserId = String(w.userId ?? w.garmin_user_id ?? "").trim();
		const calendarDate = typeof w.calendarDate === "string" ? w.calendarDate.trim() : "";
		if (!garminUserId || !calendarDate) continue;

		const restingHr = asFiniteInt(w.restingHeartRateInBeatsPerMinute);
		const stressAvg = asFiniteInt(w.averageStressLevel);
		const bodyBatteryHigh = asFiniteInt(w.bodyBatteryHighestValue);
		const sleepScore = asFiniteInt(w.overallSleepScore ?? w.sleepScores?.overall?.value);
		const sleepDurationS = asFiniteInt(w.durationInSeconds);
		const hrvNightlyMs = asFiniteNumber(w.lastNightAvg);
		const hrv7dAvgMs = asFiniteNumber(w.weeklyAvg);
		const rawJson = JSON.stringify(w);

		statements.push(
			env.DB.prepare(
				`INSERT INTO garmin_wellness (
					garmin_user_id, calendar_date, resting_hr, stress_avg, body_battery_high,
					sleep_score, sleep_duration_s, hrv_nightly_ms, hrv_7d_avg_ms, raw_json, updated_at
				) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT(garmin_user_id, calendar_date) DO UPDATE SET
					resting_hr = COALESCE(excluded.resting_hr, garmin_wellness.resting_hr),
					stress_avg = COALESCE(excluded.stress_avg, garmin_wellness.stress_avg),
					body_battery_high = COALESCE(excluded.body_battery_high, garmin_wellness.body_battery_high),
					sleep_score = COALESCE(excluded.sleep_score, garmin_wellness.sleep_score),
					sleep_duration_s = COALESCE(excluded.sleep_duration_s, garmin_wellness.sleep_duration_s),
					hrv_nightly_ms = COALESCE(excluded.hrv_nightly_ms, garmin_wellness.hrv_nightly_ms),
					hrv_7d_avg_ms = COALESCE(excluded.hrv_7d_avg_ms, garmin_wellness.hrv_7d_avg_ms),
					raw_json = excluded.raw_json,
					updated_at = excluded.updated_at`,
			).bind(
				garminUserId,
				calendarDate,
				restingHr,
				stressAvg,
				bodyBatteryHigh,
				sleepScore,
				sleepDurationS,
				hrvNightlyMs,
				hrv7dAvgMs,
				rawJson,
				receivedAt,
			),
		);
	}

	if (statements.length > 0) {
		for (let i = 0; i < statements.length; i += 45) {
			await env.DB.batch(statements.slice(i, i + 45));
		}
	}

	return jsonResponse({ ok: true, received: statements.length }, 200);
}

interface GarminConnectionMetaRow {
	app_user_id: string;
	garmin_user_id: string;
	expires_at: number;
	updated_at: number;
}

interface GarminActivityDbRow {
	summary_id: string;
	garmin_user_id: string;
	activity_type: string | null;
	start_time_seconds: number | null;
	duration_seconds: number | null;
	distance_meters: number | null;
	avg_hr: number | null;
	raw_json: string;
	r2_fit_key: string | null;
	received_at: number;
}

/**
 * GET /v1/connections/status?userId=<app_user_id>
 * Returns connection status metadata without ever exposing Garmin OAuth tokens.
 */
export async function handleDirectConnectionStatus(
	request: Request,
	env: Cloudflare.Env,
): Promise<Response> {
	const url = new URL(request.url);
	const appUserId = url.searchParams.get("userId")?.trim() ?? "";
	if (appUserId.length === 0) {
		return jsonResponse({ error: "MISSING_USER_ID" }, 400);
	}

	const row = await env.DB.prepare(
		`SELECT app_user_id, garmin_user_id, expires_at, updated_at
		 FROM garmin_connections
		 WHERE app_user_id = ?
		 ORDER BY updated_at DESC
		 LIMIT 1`,
	)
		.bind(appUserId)
		.first<GarminConnectionMetaRow>();

	if (!row) {
		return jsonResponse({ connected: false }, 200);
	}

	let issuedSessionToken: string | undefined;
	const now = nowUtcSeconds();
	try {
		const tokenRow = await env.DB.prepare(
			"SELECT app_user_id, token_hash, pending_token_ct, claimed_at, created_at FROM direct_session_tokens WHERE app_user_id = ? LIMIT 1",
		)
			.bind(appUserId)
			.first<DirectSessionTokenRow>();
		if (
			tokenRow &&
			tokenRow.claimed_at === null &&
			tokenRow.pending_token_ct &&
			now - tokenRow.created_at <= SESSION_CLAIM_TTL_SECONDS
		) {
			const claimUpdate = await env.DB.prepare(
				"UPDATE direct_session_tokens SET pending_token_ct = NULL, claimed_at = ? WHERE app_user_id = ? AND claimed_at IS NULL",
			)
				.bind(now, appUserId)
				.run();
			if ((claimUpdate.meta?.changes ?? 0) > 0) {
				issuedSessionToken = await decryptDirectSecret(tokenRow.pending_token_ct, env, appUserId);
			}
		}
	} catch {
		// Legacy DB without direct_session_tokens
	}

	return jsonResponse(
		{
			connected: true,
			app_user_id: row.app_user_id,
			garmin_user_id: row.garmin_user_id,
			expires_at: row.expires_at,
			updated_at: row.updated_at,
			...(issuedSessionToken ? { session_token: issuedSessionToken } : {}),
		},
		200,
	);
}

/**
 * DELETE /v1/connections?userId=<app_user_id>
 * Deregisters upstream best-effort and purges the user's connection, R2 FIT objects,
 * transient webhook activities/wellness, session bearer token, and workout push logs from D1.
 */
export async function handleDirectConnectionDelete(
	request: Request,
	env: Cloudflare.Env,
): Promise<Response> {
	const url = new URL(request.url);
	const appUserId = url.searchParams.get("userId")?.trim() ?? "";
	if (appUserId.length === 0) {
		return jsonResponse({ error: "MISSING_USER_ID" }, 400);
	}
	if (!(await verifyDirectSessionAuth(request, appUserId, env))) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	const conn = await env.DB.prepare(
		"SELECT garmin_user_id, access_token FROM garmin_connections WHERE app_user_id = ? LIMIT 1",
	)
		.bind(appUserId)
		.first<{ garmin_user_id: string; access_token: string }>();

	if (conn) {
		if (!isSymbolicValue(env.GARMIN_DEREGISTER_URL) && conn.access_token) {
			const plainAccess = await decryptDirectSecret(conn.access_token, env, appUserId).catch(
				() => conn.access_token,
			);
			await fetch(env.GARMIN_DEREGISTER_URL, {
				method: "DELETE",
				headers: { authorization: `Bearer ${plainAccess}` },
			}).catch(() => undefined);
		}
		const fitRows = await env.DB.prepare(
			"SELECT r2_fit_key FROM garmin_activities WHERE garmin_user_id = ? AND r2_fit_key IS NOT NULL",
		)
			.bind(conn.garmin_user_id)
			.all<{ r2_fit_key: string }>();
		const r2Keys = (fitRows.results ?? []).map((r) => r.r2_fit_key).filter(Boolean);
		if (r2Keys.length > 0) {
			await env.FIT_BUCKET.delete(r2Keys);
		}
		await env.DB.batch([
			env.DB.prepare("DELETE FROM garmin_activities WHERE garmin_user_id = ?").bind(conn.garmin_user_id),
			env.DB.prepare("DELETE FROM garmin_wellness WHERE garmin_user_id = ?").bind(conn.garmin_user_id),
			env.DB.prepare("DELETE FROM direct_workout_pushes WHERE app_user_id = ?").bind(appUserId),
			env.DB.prepare("DELETE FROM direct_session_tokens WHERE app_user_id = ?").bind(appUserId),
			env.DB.prepare("DELETE FROM garmin_connections WHERE app_user_id = ?").bind(appUserId),
		]);
	} else {
		await env.DB.batch([
			env.DB.prepare("DELETE FROM direct_workout_pushes WHERE app_user_id = ?").bind(appUserId),
			env.DB.prepare("DELETE FROM direct_session_tokens WHERE app_user_id = ?").bind(appUserId),
			env.DB.prepare("DELETE FROM garmin_connections WHERE app_user_id = ?").bind(appUserId),
		]);
	}

	return jsonResponse({ ok: true, disconnected: true }, 200);
}

/**
 * GET /v1/activities?userId=<app_user_id>&since=<epoch_s>&limit=<1..100>
 * Resolves app_user_id via garmin_connections and returns recent garmin_activities rows in 1 D1 batch.
 */
export async function handleDirectActivitiesPull(
	request: Request,
	env: Cloudflare.Env,
): Promise<Response> {
	const url = new URL(request.url);
	const appUserId = url.searchParams.get("userId")?.trim() ?? "";
	if (appUserId.length === 0) {
		return jsonResponse({ error: "MISSING_USER_ID" }, 400);
	}
	if (!(await verifyDirectSessionAuth(request, appUserId, env))) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	const sinceRaw = Number(url.searchParams.get("since") ?? "0");
	const sinceEpoch = Number.isFinite(sinceRaw) && sinceRaw > 0 ? Math.floor(sinceRaw) : 0;
	const limitRaw = Number(url.searchParams.get("limit") ?? "50");
	const limit = Number.isFinite(limitRaw)
		? Math.min(Math.max(Math.floor(limitRaw), 1), 100)
		: 50;

	const [connRes, actsRes] = await env.DB.batch([
		env.DB.prepare(
			`SELECT app_user_id, garmin_user_id, expires_at, updated_at
			 FROM garmin_connections
			 WHERE app_user_id = ?
			 ORDER BY updated_at DESC
			 LIMIT 1`,
		).bind(appUserId),
		env.DB.prepare(
			`SELECT a.summary_id, a.garmin_user_id, a.activity_type, a.start_time_seconds,
			        a.duration_seconds, a.distance_meters, a.avg_hr, a.raw_json,
			        a.r2_fit_key, a.received_at
			 FROM garmin_activities a
			 INNER JOIN garmin_connections c ON c.garmin_user_id = a.garmin_user_id
			 WHERE c.app_user_id = ? AND a.received_at >= ?
			 ORDER BY COALESCE(a.start_time_seconds, a.received_at) DESC, a.received_at DESC
			 LIMIT ?`,
		).bind(appUserId, sinceEpoch, limit),
	]);

	const conn = (connRes.results?.[0] as GarminConnectionMetaRow | undefined) ?? null;
	if (!conn) {
		return jsonResponse({ error: "GARMIN_NOT_CONNECTED", connected: false }, 404);
	}

	const activities = ((actsRes.results ?? []) as GarminActivityDbRow[]).map((row) => ({
		...row,
		has_fit: Boolean(row.r2_fit_key && row.r2_fit_key.trim().length > 0),
	}));
	return jsonResponse(
		{
			connected: true,
			app_user_id: conn.app_user_id,
			garmin_user_id: conn.garmin_user_id,
			activities,
		},
		200,
	);
}

/**
 * GET /v1/activities/:summaryId/fit?userId=<app_user_id>
 * Verifies ownership via garmin_connections -> garmin_activities and streams the .fit blob
 * from R2 FIT_BUCKET with Content-Type: application/vnd.ant.fit (or 404 if r2_fit_key is null).
 */
export async function handleDirectActivityFitDownload(
	request: Request,
	summaryId: string,
	env: Cloudflare.Env,
): Promise<Response> {
	const url = new URL(request.url);
	const appUserId = url.searchParams.get("userId")?.trim() ?? "";
	if (appUserId.length === 0) {
		return jsonResponse({ error: "MISSING_USER_ID" }, 400);
	}
	if (!(await verifyDirectSessionAuth(request, appUserId, env))) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}
	const cleanSummaryId = summaryId.trim();
	if (cleanSummaryId.length === 0) {
		return jsonResponse({ error: "MISSING_SUMMARY_ID" }, 400);
	}

	const [connRes, actRes] = await env.DB.batch([
		env.DB.prepare(
			`SELECT app_user_id, garmin_user_id, expires_at, updated_at
			 FROM garmin_connections
			 WHERE app_user_id = ?
			 ORDER BY updated_at DESC
			 LIMIT 1`,
		).bind(appUserId),
		env.DB.prepare(
			`SELECT a.summary_id, a.r2_fit_key
			 FROM garmin_activities a
			 INNER JOIN garmin_connections c ON c.garmin_user_id = a.garmin_user_id
			 WHERE c.app_user_id = ? AND a.summary_id = ?
			 LIMIT 1`,
		).bind(appUserId, cleanSummaryId),
	]);

	const conn = (connRes.results?.[0] as GarminConnectionMetaRow | undefined) ?? null;
	if (!conn) {
		return jsonResponse({ error: "GARMIN_NOT_CONNECTED", connected: false }, 404);
	}

	const act = (actRes.results?.[0] as { summary_id: string; r2_fit_key: string | null } | undefined) ?? null;
	if (!act) {
		return jsonResponse({ error: "ACTIVITY_NOT_FOUND" }, 404);
	}
	if (!act.r2_fit_key || act.r2_fit_key.trim().length === 0) {
		return jsonResponse({ error: "FIT_NOT_AVAILABLE" }, 404);
	}

	const fitObject = await env.FIT_BUCKET.get(act.r2_fit_key);
	if (!fitObject) {
		return jsonResponse({ error: "FIT_OBJECT_MISSING" }, 404);
	}

	const headers = new Headers({
		"content-type": "application/vnd.ant.fit",
		"content-disposition": `attachment; filename="${sanitizeKeyPart(cleanSummaryId)}.fit"`,
		"cache-control": "private, no-store",
	});
	if (typeof fitObject.size === "number") {
		headers.set("content-length", String(fitObject.size));
	}

	return new Response(fitObject.body, {
		status: 200,
		headers,
	});
}

/**
 * GET /v1/wellness?userId=<app_user_id>&limit=<1..60>
 * Returns recent Health API wellness rows (resting HR, sleep, HRV) in a single D1 batch.
 */
export async function handleDirectWellnessPull(
	request: Request,
	env: Cloudflare.Env,
): Promise<Response> {
	const url = new URL(request.url);
	const appUserId = url.searchParams.get("userId")?.trim() ?? "";
	if (appUserId.length === 0) {
		return jsonResponse({ error: "MISSING_USER_ID" }, 400);
	}
	if (!(await verifyDirectSessionAuth(request, appUserId, env))) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	const limitRaw = Number(url.searchParams.get("limit") ?? "30");
	const limit = Number.isFinite(limitRaw)
		? Math.min(Math.max(Math.floor(limitRaw), 1), 60)
		: 30;

	const [connRes, wellRes] = await env.DB.batch([
		env.DB.prepare(
			`SELECT app_user_id, garmin_user_id, expires_at, updated_at
			 FROM garmin_connections
			 WHERE app_user_id = ?
			 ORDER BY updated_at DESC
			 LIMIT 1`,
		).bind(appUserId),
		env.DB.prepare(
			`SELECT w.garmin_user_id, w.calendar_date, w.resting_hr, w.stress_avg,
			        w.body_battery_high, w.sleep_score, w.sleep_duration_s,
			        w.hrv_nightly_ms, w.hrv_7d_avg_ms, w.updated_at
			 FROM garmin_wellness w
			 INNER JOIN garmin_connections c ON c.garmin_user_id = w.garmin_user_id
			 WHERE c.app_user_id = ?
			 ORDER BY w.calendar_date DESC
			 LIMIT ?`,
		).bind(appUserId, limit),
	]);

	const conn = (connRes.results?.[0] as GarminConnectionMetaRow | undefined) ?? null;
	if (!conn) {
		return jsonResponse({ error: "GARMIN_NOT_CONNECTED", connected: false }, 404);
	}

	return jsonResponse(
		{
			connected: true,
			app_user_id: conn.app_user_id,
			garmin_user_id: conn.garmin_user_id,
			wellness: wellRes.results ?? [],
		},
		200,
	);
}
