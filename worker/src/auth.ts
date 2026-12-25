import {
	aesGcmDecrypt,
	aesGcmEncrypt,
	constantTimeEqual,
	fromBase64Url,
	hmacSignBase64Url,
	hmacVerifyBase64Url,
	pkceChallengeS256,
	randomTokenBase64Url,
	sha256Hex,
	toBase64Url,
	toUint8Array,
} from "./crypto.ts";
import {
	type AthleteLinkRow,
	HANDOFF_TTL_SECONDS,
	OAUTH_STATE_TTL_SECONDS,
	isSymbolicValue,
	jsonResponse,
	nowUtcSeconds,
} from "./types.ts";

interface AuthStartBody {
	athlete_key?: unknown;
	device_id?: unknown;
	consent_version?: unknown;
}

interface AuthClaimBody {
	handoff_code?: unknown;
	athlete_key?: unknown;
}

interface SealedStatePayload {
	athlete_key: string;
	device_id: string;
	code_verifier: string;
	consent_version: string;
	exp: number;
}

interface GarminTokenResponse {
	access_token: string;
	refresh_token?: string;
	expires_in?: number;
	user_id?: string;
}

const PENDING_PREFIX = "PENDING:";

export async function handleAuthStart(request: Request, env: Cloudflare.Env): Promise<Response> {
	let body: AuthStartBody;
	try {
		body = (await request.json()) as AuthStartBody;
	} catch {
		return jsonResponse({ error: "INVALID_JSON" }, 400);
	}

	if (typeof body.athlete_key !== "string" || body.athlete_key.trim().length < 8) {
		return jsonResponse({ error: "INVALID_ATHLETE_KEY" }, 400);
	}
	if (typeof body.device_id !== "string" || body.device_id.trim().length < 4) {
		return jsonResponse({ error: "INVALID_DEVICE_ID" }, 400);
	}

	const athleteKey = body.athlete_key.trim();
	const deviceId = body.device_id.trim();
	const consentVersion =
		typeof body.consent_version === "string" && body.consent_version.trim().length > 0
			? body.consent_version.trim()
			: "2026-12-v1";

	const codeVerifier = randomTokenBase64Url(32);
	const codeChallenge = await pkceChallengeS256(codeVerifier);
	const statePayload: SealedStatePayload = {
		athlete_key: athleteKey,
		device_id: deviceId,
		code_verifier: codeVerifier,
		consent_version: consentVersion,
		exp: nowUtcSeconds() + OAUTH_STATE_TTL_SECONDS,
	};

	const sealed = await aesGcmEncrypt(
		JSON.stringify(statePayload),
		env.TOKEN_ENCRYPTION_KEY_B64,
		"oauth_state",
	);
	const envelope = `${toBase64Url(sealed.iv)}.${toBase64Url(sealed.ciphertext)}`;
	const sig = await hmacSignBase64Url(envelope, env.STATE_HMAC_SECRET);
	const state = `${envelope}.${sig}`;

	const callbackUrl = new URL("/v1/auth/callback", request.url).toString();
	const params = new URLSearchParams({
		response_type: "code",
		client_id: env.GARMIN_CLIENT_ID,
		redirect_uri: callbackUrl,
		code_challenge: codeChallenge,
		code_challenge_method: "S256",
		state,
	});

	const authorizeUrl = isSymbolicValue(env.GARMIN_AUTH_URL)
		? `${env.GARMIN_AUTH_URL}?${params.toString()}`
		: `${env.GARMIN_AUTH_URL}?${params.toString()}`;

	return jsonResponse({
		authorize_url: authorizeUrl,
		state,
		expires_in_s: OAUTH_STATE_TTL_SECONDS,
		portal_constants_verified: !isSymbolicValue(env.GARMIN_AUTH_URL),
	});
}

export async function handleAuthCallback(request: Request, env: Cloudflare.Env): Promise<Response> {
	const url = new URL(request.url);
	const code = url.searchParams.get("code");
	const state = url.searchParams.get("state");
	if (!code || !state) {
		return jsonResponse({ error: "MISSING_CODE_OR_STATE" }, 400);
	}

	const parts = state.split(".");
	if (parts.length !== 3) {
		return jsonResponse({ error: "INVALID_STATE_FORMAT" }, 400);
	}
	const [ivB64, ctB64, sigB64] = parts;
	const envelope = `${ivB64}.${ctB64}`;
	const sigValid = await hmacVerifyBase64Url(envelope, sigB64, env.STATE_HMAC_SECRET);
	if (!sigValid) {
		return jsonResponse({ error: "INVALID_STATE_SIGNATURE" }, 403);
	}

	let statePayload: SealedStatePayload;
	try {
		const rawJson = await aesGcmDecrypt(
			fromBase64Url(ctB64),
			fromBase64Url(ivB64),
			env.TOKEN_ENCRYPTION_KEY_B64,
			"oauth_state",
		);
		statePayload = JSON.parse(rawJson) as SealedStatePayload;
	} catch {
		return jsonResponse({ error: "INVALID_STATE_CIPHERTEXT" }, 400);
	}

	const now = nowUtcSeconds();
	if (statePayload.exp < now) {
		return jsonResponse({ error: "STATE_EXPIRED" }, 401);
	}

	if (isSymbolicValue(env.GARMIN_TOKEN_URL)) {
		return jsonResponse(
			{
				error: "GARMIN_PORTAL_CONSTANTS_UNVERIFIED",
				detail: "Populate GARMIN_TOKEN_URL after Starter Developer Portal approval.",
			},
			503,
		);
	}

	const callbackUrl = new URL("/v1/auth/callback", request.url).toString();
	const tokenRes = await fetch(env.GARMIN_TOKEN_URL, {
		method: "POST",
		headers: { "content-type": "application/x-www-form-urlencoded" },
		body: new URLSearchParams({
			grant_type: "authorization_code",
			code,
			client_id: env.GARMIN_CLIENT_ID,
			client_secret: env.GARMIN_CLIENT_SECRET,
			redirect_uri: callbackUrl,
			code_verifier: statePayload.code_verifier,
		}).toString(),
	});

	if (!tokenRes.ok) {
		return jsonResponse({ error: "GARMIN_TOKEN_EXCHANGE_FAILED", status: tokenRes.status }, 502);
	}

	const tokenData = (await tokenRes.json()) as GarminTokenResponse;
	if (!tokenData.access_token) {
		return jsonResponse({ error: "GARMIN_TOKEN_MISSING" }, 502);
	}

	let garminUserId = tokenData.user_id ?? "";
	if (!garminUserId && !isSymbolicValue(env.GARMIN_USER_ID_URL)) {
		const userRes = await fetch(env.GARMIN_USER_ID_URL, {
			headers: { authorization: `Bearer ${tokenData.access_token}` },
		});
		if (userRes.ok) {
			const userJson = (await userRes.json()) as { userId?: string; user_id?: string };
			garminUserId = userJson.userId ?? userJson.user_id ?? "";
		}
	}
	if (!garminUserId) {
		return jsonResponse({ error: "GARMIN_USER_ID_UNAVAILABLE" }, 502);
	}

	const encryptedTokens = await aesGcmEncrypt(
		JSON.stringify({
			access_token: tokenData.access_token,
			refresh_token: tokenData.refresh_token ?? null,
		}),
		env.TOKEN_ENCRYPTION_KEY_B64,
		`${statePayload.athlete_key}|garmin_oauth`,
	);

	const handoffCode = randomTokenBase64Url(32);
	const handoffHash = await sha256Hex(handoffCode);
	const handoffExp = now + HANDOFF_TTL_SECONDS;
	const pendingMarker = `${PENDING_PREFIX}${handoffHash}:${handoffExp}`;
	const expiresUtc = now + (tokenData.expires_in ?? 3600);

	await env.DB.batch([
		env.DB.prepare(
			`INSERT INTO athlete_links (
				athlete_key, garmin_user_id, app_token_hash, consent_version,
				oauth_version, token_ciphertext, token_iv, token_expires_utc, created_utc, revoked_utc
			) VALUES (?, ?, ?, ?, 'OAUTH2_PKCE', ?, ?, ?, ?, NULL)
			ON CONFLICT(athlete_key) DO UPDATE SET
				garmin_user_id = excluded.garmin_user_id,
				app_token_hash = excluded.app_token_hash,
				consent_version = excluded.consent_version,
				token_ciphertext = excluded.token_ciphertext,
				token_iv = excluded.token_iv,
				token_expires_utc = excluded.token_expires_utc,
				revoked_utc = NULL`,
		).bind(
			statePayload.athlete_key,
			garminUserId,
			pendingMarker,
			statePayload.consent_version,
			encryptedTokens.ciphertext,
			encryptedTokens.iv,
			expiresUtc,
			now,
		),
	]);

	return new Response(null, {
		status: 302,
		headers: {
			location: `stridesync://auth/done?code=${encodeURIComponent(handoffCode)}`,
		},
	});
}

export async function handleAuthClaim(request: Request, env: Cloudflare.Env): Promise<Response> {
	let body: AuthClaimBody;
	try {
		body = (await request.json()) as AuthClaimBody;
	} catch {
		return jsonResponse({ error: "INVALID_JSON" }, 400);
	}

	if (typeof body.handoff_code !== "string" || typeof body.athlete_key !== "string") {
		return jsonResponse({ error: "MISSING_CLAIM_FIELDS" }, 400);
	}

	const athleteKey = body.athlete_key.trim();
	const handoffCode = body.handoff_code.trim();
	if (!athleteKey || !handoffCode) {
		return jsonResponse({ error: "MISSING_CLAIM_FIELDS" }, 400);
	}

	const row = await env.DB.prepare(
		"SELECT athlete_key, app_token_hash, revoked_utc FROM athlete_links WHERE athlete_key = ? LIMIT 1",
	)
		.bind(athleteKey)
		.first<Pick<AthleteLinkRow, "athlete_key" | "app_token_hash" | "revoked_utc">>();

	if (!row || row.revoked_utc !== null || !row.app_token_hash?.startsWith(PENDING_PREFIX)) {
		return jsonResponse({ error: "INVALID_OR_CLAIMED_HANDOFF" }, 401);
	}

	const pendingParts = row.app_token_hash.slice(PENDING_PREFIX.length).split(":");
	if (pendingParts.length !== 2) {
		return jsonResponse({ error: "INVALID_HANDOFF_STATE" }, 401);
	}
	const [expectedHash, expRaw] = pendingParts;
	const expUtc = Number.parseInt(expRaw, 10);
	if (!Number.isFinite(expUtc) || nowUtcSeconds() > expUtc) {
		return jsonResponse({ error: "HANDOFF_EXPIRED" }, 401);
	}

	const providedHash = await sha256Hex(handoffCode);
	if (!constantTimeEqual(providedHash, expectedHash)) {
		return jsonResponse({ error: "HANDOFF_MISMATCH" }, 401);
	}

	const relayBearerToken = randomTokenBase64Url(32);
	const appTokenHash = await sha256Hex(relayBearerToken);

	const updateRes = await env.DB.prepare(
		"UPDATE athlete_links SET app_token_hash = ? WHERE athlete_key = ? AND app_token_hash = ?",
	)
		.bind(appTokenHash, athleteKey, row.app_token_hash)
		.run();

	if ((updateRes.meta.changes ?? 0) !== 1) {
		return jsonResponse({ error: "HANDOFF_ALREADY_CONSUMED" }, 409);
	}

	return jsonResponse({
		relay_bearer_token: relayBearerToken,
		garmin_connected: true,
		athlete_key: athleteKey,
	});
}

export async function authenticateBearer(
	request: Request,
	env: Cloudflare.Env,
): Promise<AthleteLinkRow | null> {
	const authHeader = request.headers.get("authorization");
	if (!authHeader) return null;
	const match = /^Bearer\s+(.+)$/i.exec(authHeader.trim());
	if (!match) return null;

	const tokenHash = await sha256Hex(match[1].trim());
	const row = await env.DB.prepare(
		`SELECT athlete_key, garmin_user_id, app_token_hash, consent_version,
			oauth_version, token_ciphertext, token_iv, token_expires_utc, created_utc, revoked_utc
		 FROM athlete_links
		 WHERE app_token_hash = ? AND revoked_utc IS NULL
		 LIMIT 1`,
	)
		.bind(tokenHash)
		.first<AthleteLinkRow>();

	return row ?? null;
}

export async function purgeAthleteRelayData(
	athleteKey: string,
	env: Cloudflare.Env,
): Promise<number> {
	const r2Rows = await env.DB.prepare(
		"SELECT r2_object_key FROM relay_events WHERE athlete_key = ? AND r2_object_key IS NOT NULL",
	)
		.bind(athleteKey)
		.all<{ r2_object_key: string }>();

	const keys = (r2Rows.results ?? []).map((r) => r.r2_object_key).filter(Boolean);
	if (keys.length > 0) {
		await env.FIT_BUCKET.delete(keys);
	}

	await env.DB.batch([
		env.DB.prepare("DELETE FROM relay_events WHERE athlete_key = ?").bind(athleteKey),
		env.DB.prepare("DELETE FROM workout_push_log WHERE athlete_key = ?").bind(athleteKey),
		env.DB.prepare("DELETE FROM narrator_usage WHERE athlete_key = ?").bind(athleteKey),
		env.DB.prepare("DELETE FROM athlete_links WHERE athlete_key = ?").bind(athleteKey),
	]);

	return keys.length;
}

export async function handleAuthDisconnect(request: Request, env: Cloudflare.Env): Promise<Response> {
	const athlete = await authenticateBearer(request, env);
	if (!athlete) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	if (!isSymbolicValue(env.GARMIN_DEREGISTER_URL)) {
		try {
			const tokenJson = await aesGcmDecrypt(
				toUint8Array(athlete.token_ciphertext),
				toUint8Array(athlete.token_iv),
				env.TOKEN_ENCRYPTION_KEY_B64,
				`${athlete.athlete_key}|garmin_oauth`,
			);
			const parsed = JSON.parse(tokenJson) as { access_token?: string };
			if (parsed.access_token) {
				await fetch(env.GARMIN_DEREGISTER_URL, {
					method: "DELETE",
					headers: { authorization: `Bearer ${parsed.access_token}` },
				});
			}
		} catch {
			// Best-effort upstream deregistration; local D1/R2 purge always proceeds.
		}
	}

	await purgeAthleteRelayData(athlete.athlete_key, env);
	return new Response(null, { status: 204 });
}
