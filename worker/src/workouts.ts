import { authenticateBearer } from "./auth.ts";
import { aesGcmDecrypt, toUint8Array } from "./crypto.ts";
import { getValidGarminConnection, verifyDirectSessionAuth } from "./garmin_direct.ts";
import { type WorkoutPushLogRow, isSymbolicValue, jsonResponse, nowUtcSeconds } from "./types.ts";

const DIRECT_RELAY_SESSION_MARKER = "DIRECT_WORKER_RELAY_SESSION";

/**
 * Verified from Garmin Workout Portal OpenAPI 3.0.1 (`training-api-workouts`):
 * servers[0].url = "https://apis.garmin.com/training-api/workout"
 * paths: POST /workout, POST /schedule, DELETE /workout/{workoutId}, DELETE /schedule/{workoutScheduleId}
 */
export const GARMIN_WORKOUT_CREATE_URL = "https://apis.garmin.com/training-api/workout/workout";
export const GARMIN_WORKOUT_SCHEDULE_URL = "https://apis.garmin.com/training-api/workout/schedule";
export const GARMIN_WORKOUT_ITEM_BASE_URL = "https://apis.garmin.com/training-api/workout/workout";
export const GARMIN_SCHEDULE_ITEM_BASE_URL = "https://apis.garmin.com/training-api/workout/schedule";

interface WorkoutPushBody {
	client_workout_id?: unknown;
	scheduled_date?: unknown;
	payload_json?: unknown;
	athlete_key?: unknown;
}

interface DirectWorkoutPushRow {
	client_workout_id: string;
	app_user_id: string;
	garmin_workout_id: string | null;
	garmin_schedule_id: string | null;
	scheduled_date: string;
	status: string;
}

function extractBearer(request: Request): string | null {
	const authHeader = request.headers.get("authorization") ?? "";
	if (!authHeader.toLowerCase().startsWith("bearer ")) return null;
	return authHeader.slice(7).trim();
}

async function hasDirectTokenRow(appUserId: string, env: Cloudflare.Env): Promise<boolean> {
	try {
		const row = await env.DB.prepare(
			"SELECT app_user_id FROM direct_session_tokens WHERE app_user_id = ? LIMIT 1",
		)
			.bind(appUserId)
			.first<{ app_user_id: string }>();
		return Boolean(row);
	} catch {
		return false;
	}
}

export async function handleWorkoutPush(request: Request, env: Cloudflare.Env): Promise<Response> {
	const url = new URL(request.url);
	const bearer = extractBearer(request);
	if (!bearer) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	let body: WorkoutPushBody;
	try {
		body = (await request.json()) as WorkoutPushBody;
	} catch {
		return jsonResponse({ error: "INVALID_JSON" }, 400);
	}

	if (
		typeof body.client_workout_id !== "string" ||
		body.client_workout_id.trim().length === 0 ||
		typeof body.scheduled_date !== "string" ||
		typeof body.payload_json !== "string"
	) {
		return jsonResponse({ error: "INVALID_WORKOUT_PUSH_BODY" }, 400);
	}

	const clientWorkoutId = body.client_workout_id.trim();
	const scheduledDate = body.scheduled_date.trim();
	const appUserId =
		url.searchParams.get("userId")?.trim() ||
		(typeof body.athlete_key === "string" ? body.athlete_key.trim() : "");

	const athlete = bearer === DIRECT_RELAY_SESSION_MARKER ? null : await authenticateBearer(request, env);
	if (!athlete && appUserId) {
		if (
			bearer === DIRECT_RELAY_SESSION_MARKER ||
			(await hasDirectTokenRow(appUserId, env))
		) {
			if (!(await verifyDirectSessionAuth(request, appUserId, env))) {
				return jsonResponse({ error: "UNAUTHORIZED" }, 401);
			}
			return handleDirectWorkoutPush(
				appUserId,
				clientWorkoutId,
				scheduledDate,
				body.payload_json,
				env,
			);
		}
	} else if (bearer === DIRECT_RELAY_SESSION_MARKER && !appUserId) {
		return jsonResponse({ error: "MISSING_USER_ID" }, 400);
	}

	if (!athlete) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	const existing = await env.DB.prepare(
		`SELECT client_workout_id, athlete_key, garmin_workout_id, scheduled_date, status, http_status, updated_utc
		 FROM workout_push_log WHERE client_workout_id = ? LIMIT 1`,
	)
		.bind(clientWorkoutId)
		.first<WorkoutPushLogRow>();

	if (existing) {
		if (existing.athlete_key !== athlete.athlete_key) {
			return jsonResponse({ error: "FORBIDDEN" }, 403);
		}
		if (existing.status === "PUSHED") {
			return jsonResponse({
				idempotent: true,
				client_workout_id: existing.client_workout_id,
				garmin_workout_id: existing.garmin_workout_id,
				status: existing.status,
			});
		}
	}

	const now = nowUtcSeconds();
	if (isSymbolicValue(env.GARMIN_WORKOUT_UPLOAD_URL)) {
		await env.DB.batch([
			env.DB.prepare(
				`INSERT INTO workout_push_log (
					client_workout_id, athlete_key, garmin_workout_id, scheduled_date, status, http_status, updated_utc
				) VALUES (?, ?, NULL, ?, 'PENDING', 202, ?)
				ON CONFLICT(client_workout_id) DO UPDATE SET
					scheduled_date = excluded.scheduled_date,
					status = 'PENDING',
					http_status = 202,
					updated_utc = excluded.updated_utc`,
			).bind(clientWorkoutId, athlete.athlete_key, scheduledDate, now),
		]);
		return jsonResponse(
			{
				client_workout_id: clientWorkoutId,
				status: "PENDING",
				reason: "PORTAL_CONSTANTS_UNVERIFIED",
			},
			202,
		);
	}

	const tokenJson = await aesGcmDecrypt(
		toUint8Array(athlete.token_ciphertext),
		toUint8Array(athlete.token_iv),
		env.TOKEN_ENCRYPTION_KEY_B64,
		`${athlete.athlete_key}|garmin_oauth`,
	);
	const tokens = JSON.parse(tokenJson) as { access_token?: string };
	if (!tokens.access_token) {
		return jsonResponse({ error: "GARMIN_REAUTH_REQUIRED" }, 401);
	}

	const upstreamRes = await fetch(env.GARMIN_WORKOUT_UPLOAD_URL, {
		method: "POST",
		headers: {
			authorization: `Bearer ${tokens.access_token}`,
			"content-type": "application/json",
		},
		body: body.payload_json,
	});

	if (!upstreamRes.ok) {
		await env.DB.batch([
			env.DB.prepare(
				`INSERT INTO workout_push_log (
					client_workout_id, athlete_key, garmin_workout_id, scheduled_date, status, http_status, updated_utc
				) VALUES (?, ?, NULL, ?, 'FAILED', ?, ?)
				ON CONFLICT(client_workout_id) DO UPDATE SET
					status = 'FAILED',
					http_status = excluded.http_status,
					updated_utc = excluded.updated_utc`,
			).bind(clientWorkoutId, athlete.athlete_key, scheduledDate, upstreamRes.status, now),
		]);
		return jsonResponse({ error: "GARMIN_WORKOUT_PUSH_FAILED", status: upstreamRes.status }, 502);
	}

	const upstreamJson = (await upstreamRes.json()) as { workoutId?: string | number };
	const garminWorkoutId = upstreamJson.workoutId ? String(upstreamJson.workoutId) : null;

	await env.DB.batch([
		env.DB.prepare(
			`INSERT INTO workout_push_log (
				client_workout_id, athlete_key, garmin_workout_id, scheduled_date, status, http_status, updated_utc
			) VALUES (?, ?, ?, ?, 'PUSHED', ?, ?)
			ON CONFLICT(client_workout_id) DO UPDATE SET
				garmin_workout_id = excluded.garmin_workout_id,
				status = 'PUSHED',
				http_status = excluded.http_status,
				updated_utc = excluded.updated_utc`,
		).bind(
			clientWorkoutId,
			athlete.athlete_key,
			garminWorkoutId,
			scheduledDate,
			upstreamRes.status,
			now,
		),
	]);

	return jsonResponse({
		client_workout_id: clientWorkoutId,
		garmin_workout_id: garminWorkoutId,
		status: "PUSHED",
	});
}

async function handleDirectWorkoutPush(
	appUserId: string,
	clientWorkoutId: string,
	scheduledDate: string,
	payloadJson: string,
	env: Cloudflare.Env,
): Promise<Response> {
	const [conn, existing] = await Promise.all([
		getValidGarminConnection(appUserId, env),
		env.DB.prepare(
			`SELECT client_workout_id, app_user_id, garmin_workout_id, garmin_schedule_id, scheduled_date, status
			 FROM direct_workout_pushes WHERE client_workout_id = ? LIMIT 1`,
		)
			.bind(clientWorkoutId)
			.first<DirectWorkoutPushRow>(),
	]);

	if (!conn) {
		return jsonResponse({ error: "GARMIN_NOT_CONNECTED" }, 401);
	}

	if (existing) {
		if (existing.app_user_id !== appUserId) {
			return jsonResponse({ error: "FORBIDDEN" }, 403);
		}
		if (existing.status === "PUSHED" && existing.scheduled_date === scheduledDate) {
			return jsonResponse({
				idempotent: true,
				client_workout_id: existing.client_workout_id,
				garmin_workout_id: existing.garmin_workout_id,
				garmin_schedule_id: existing.garmin_schedule_id,
				status: existing.status,
			});
		}
	}

	const now = nowUtcSeconds();
	const createUrl = !isSymbolicValue(env.GARMIN_WORKOUT_UPLOAD_URL)
		? env.GARMIN_WORKOUT_UPLOAD_URL
		: GARMIN_WORKOUT_CREATE_URL;

	const createRes = await fetch(createUrl, {
		method: "POST",
		headers: {
			authorization: `Bearer ${conn.access_token}`,
			"content-type": "application/json",
			accept: "application/json",
		},
		body: payloadJson,
	});

	if (!createRes.ok) {
		const errText = (await createRes.text().catch(() => "")).slice(0, 400);
		console.error("garmin workout create failed", createRes.status, createUrl, errText);
		await env.DB.prepare(
			`INSERT INTO direct_workout_pushes (
				client_workout_id, app_user_id, garmin_workout_id, garmin_schedule_id,
				scheduled_date, status, http_status, updated_utc
			) VALUES (?, ?, NULL, NULL, ?, 'FAILED', ?, ?)
			ON CONFLICT(client_workout_id) DO UPDATE SET
				status = 'FAILED',
				http_status = excluded.http_status,
				updated_utc = excluded.updated_utc`,
		)
			.bind(clientWorkoutId, appUserId, scheduledDate, createRes.status, now)
			.run();
		return jsonResponse(
			{ error: "GARMIN_WORKOUT_PUSH_FAILED", status: createRes.status, detail: errText },
			502,
		);
	}

	const createdJson = (await createRes.json()) as { workoutId?: string | number };
	const rawWorkoutId = createdJson.workoutId;
	const garminWorkoutId = rawWorkoutId !== undefined && rawWorkoutId !== null ? String(rawWorkoutId) : null;
	if (!garminWorkoutId) {
		return jsonResponse({ error: "GARMIN_WORKOUT_ID_MISSING" }, 502);
	}

	const scheduleRes = await fetch(GARMIN_WORKOUT_SCHEDULE_URL, {
		method: "POST",
		headers: {
			authorization: `Bearer ${conn.access_token}`,
			"content-type": "application/json",
			accept: "application/json",
		},
		body: JSON.stringify({
			workoutId: Number(garminWorkoutId),
			date: scheduledDate,
		}),
	});

	if (!scheduleRes.ok) {
		const errText = (await scheduleRes.text().catch(() => "")).slice(0, 400);
		console.error("garmin workout schedule failed", scheduleRes.status, errText);
		await env.DB.prepare(
			`INSERT INTO direct_workout_pushes (
				client_workout_id, app_user_id, garmin_workout_id, garmin_schedule_id,
				scheduled_date, status, http_status, updated_utc
			) VALUES (?, ?, ?, NULL, ?, 'SCHEDULE_FAILED', ?, ?)
			ON CONFLICT(client_workout_id) DO UPDATE SET
				garmin_workout_id = excluded.garmin_workout_id,
				status = 'SCHEDULE_FAILED',
				http_status = excluded.http_status,
				updated_utc = excluded.updated_utc`,
		)
			.bind(clientWorkoutId, appUserId, garminWorkoutId, scheduledDate, scheduleRes.status, now)
			.run();
		return jsonResponse(
			{
				error: "GARMIN_WORKOUT_SCHEDULE_FAILED",
				status: scheduleRes.status,
				garmin_workout_id: garminWorkoutId,
				detail: errText,
			},
			502,
		);
	}

	const schedText = (await scheduleRes.text().catch(() => "")).trim();
	let garminScheduleId: string | null = null;
	if (schedText.length > 0) {
		try {
			const parsedSched = JSON.parse(schedText) as unknown;
			if (typeof parsedSched === "number" || typeof parsedSched === "string") {
				garminScheduleId = String(parsedSched);
			} else if (parsedSched && typeof parsedSched === "object") {
				const sObj = parsedSched as { scheduleId?: string | number };
				if (sObj.scheduleId !== undefined && sObj.scheduleId !== null) {
					garminScheduleId = String(sObj.scheduleId);
				}
			}
		} catch {
			garminScheduleId = schedText;
		}
	}

	await env.DB.prepare(
		`INSERT INTO direct_workout_pushes (
			client_workout_id, app_user_id, garmin_workout_id, garmin_schedule_id,
			scheduled_date, status, http_status, updated_utc
		) VALUES (?, ?, ?, ?, ?, 'PUSHED', ?, ?)
		ON CONFLICT(client_workout_id) DO UPDATE SET
			garmin_workout_id = excluded.garmin_workout_id,
			garmin_schedule_id = excluded.garmin_schedule_id,
			scheduled_date = excluded.scheduled_date,
			status = 'PUSHED',
			http_status = excluded.http_status,
			updated_utc = excluded.updated_utc`,
	)
		.bind(
			clientWorkoutId,
			appUserId,
			garminWorkoutId,
			garminScheduleId,
			scheduledDate,
			scheduleRes.status,
			now,
		)
		.run();

	return jsonResponse({
		client_workout_id: clientWorkoutId,
		garmin_workout_id: garminWorkoutId,
		garmin_schedule_id: garminScheduleId,
		status: "PUSHED",
	});
}

export async function handleWorkoutDelete(
	request: Request,
	clientWorkoutId: string,
	env: Cloudflare.Env,
): Promise<Response> {
	const url = new URL(request.url);
	const bearer = extractBearer(request);
	if (!bearer) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	const appUserId = url.searchParams.get("userId")?.trim() ?? "";
	const athlete = bearer === DIRECT_RELAY_SESSION_MARKER ? null : await authenticateBearer(request, env);

	if (!athlete && appUserId) {
		if (
			bearer === DIRECT_RELAY_SESSION_MARKER ||
			(await hasDirectTokenRow(appUserId, env))
		) {
			if (!(await verifyDirectSessionAuth(request, appUserId, env))) {
				return jsonResponse({ error: "UNAUTHORIZED" }, 401);
			}
			const [conn, existing] = await Promise.all([
				getValidGarminConnection(appUserId, env),
				env.DB.prepare(
					`SELECT client_workout_id, app_user_id, garmin_workout_id, garmin_schedule_id, scheduled_date, status
					 FROM direct_workout_pushes WHERE client_workout_id = ? LIMIT 1`,
				)
					.bind(clientWorkoutId)
					.first<DirectWorkoutPushRow>(),
			]);
			if (!existing) {
				return jsonResponse({ error: "WORKOUT_NOT_FOUND" }, 404);
			}
			if (existing.app_user_id !== appUserId) {
				return jsonResponse({ error: "FORBIDDEN" }, 403);
			}
			if (conn?.access_token) {
				if (existing.garmin_schedule_id) {
					await fetch(
						`${GARMIN_SCHEDULE_ITEM_BASE_URL}/${encodeURIComponent(existing.garmin_schedule_id)}`,
						{
							method: "DELETE",
							headers: { authorization: `Bearer ${conn.access_token}` },
						},
					);
				}
				if (existing.garmin_workout_id) {
					const deleteBase = !isSymbolicValue(env.GARMIN_WORKOUT_DELETE_URL)
						? env.GARMIN_WORKOUT_DELETE_URL
						: GARMIN_WORKOUT_ITEM_BASE_URL;
					await fetch(`${deleteBase}/${encodeURIComponent(existing.garmin_workout_id)}`, {
						method: "DELETE",
						headers: { authorization: `Bearer ${conn.access_token}` },
					});
				}
			}
			await env.DB.prepare(
				"UPDATE direct_workout_pushes SET status = 'DELETED', updated_utc = ? WHERE client_workout_id = ?",
			)
				.bind(nowUtcSeconds(), clientWorkoutId)
				.run();
			return jsonResponse({ client_workout_id: clientWorkoutId, status: "DELETED" });
		}
	} else if (bearer === DIRECT_RELAY_SESSION_MARKER && !appUserId) {
		return jsonResponse({ error: "MISSING_USER_ID" }, 400);
	}

	if (!athlete) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	const existing = await env.DB.prepare(
		`SELECT client_workout_id, athlete_key, garmin_workout_id, status
		 FROM workout_push_log WHERE client_workout_id = ? LIMIT 1`,
	)
		.bind(clientWorkoutId)
		.first<Pick<WorkoutPushLogRow, "client_workout_id" | "athlete_key" | "garmin_workout_id" | "status">>();

	if (!existing) {
		return jsonResponse({ error: "WORKOUT_NOT_FOUND" }, 404);
	}
	if (existing.athlete_key !== athlete.athlete_key) {
		return jsonResponse({ error: "FORBIDDEN" }, 403);
	}

	if (existing.garmin_workout_id && !isSymbolicValue(env.GARMIN_WORKOUT_DELETE_URL)) {
		const tokenJson = await aesGcmDecrypt(
			toUint8Array(athlete.token_ciphertext),
			toUint8Array(athlete.token_iv),
			env.TOKEN_ENCRYPTION_KEY_B64,
			`${athlete.athlete_key}|garmin_oauth`,
		);
		const tokens = JSON.parse(tokenJson) as { access_token?: string };
		if (tokens.access_token) {
			await fetch(`${env.GARMIN_WORKOUT_DELETE_URL}/${encodeURIComponent(existing.garmin_workout_id)}`, {
				method: "DELETE",
				headers: { authorization: `Bearer ${tokens.access_token}` },
			});
		}
	}

	await env.DB.batch([
		env.DB.prepare(
			"UPDATE workout_push_log SET status = 'DELETED', updated_utc = ? WHERE client_workout_id = ?",
		).bind(nowUtcSeconds(), clientWorkoutId),
	]);

	return jsonResponse({
		client_workout_id: clientWorkoutId,
		status: "DELETED",
	});
}
