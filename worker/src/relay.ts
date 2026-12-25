import { authenticateBearer } from "./auth.ts";
import {
	RELAY_ACK_MAX_IDS,
	RELAY_EVENTS_PAGE_LIMIT,
	type RelayEventRow,
	jsonResponse,
} from "./types.ts";

interface AckBody {
	event_ids?: unknown;
}

export async function handleRelayEvents(request: Request, env: Cloudflare.Env): Promise<Response> {
	const athlete = await authenticateBearer(request, env);
	if (!athlete) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	const url = new URL(request.url);
	const rawLimit = Number.parseInt(url.searchParams.get("limit") ?? "", 10);
	const limit =
		Number.isFinite(rawLimit) && rawLimit > 0
			? Math.min(rawLimit, RELAY_EVENTS_PAGE_LIMIT)
			: RELAY_EVENTS_PAGE_LIMIT;

	const rows = await env.DB.prepare(
		`SELECT event_id, event_type, garmin_ref_id, payload_json, r2_object_key, received_utc
		 FROM relay_events
		 WHERE athlete_key = ? AND acked_utc IS NULL
		 ORDER BY received_utc ASC
		 LIMIT ?`,
	)
		.bind(athlete.athlete_key, limit)
		.all<Omit<RelayEventRow, "athlete_key" | "acked_utc">>();

	return jsonResponse({
		events: rows.results ?? [],
	});
}

export async function handleRelayFit(
	request: Request,
	eventId: string,
	env: Cloudflare.Env,
): Promise<Response> {
	const athlete = await authenticateBearer(request, env);
	if (!athlete) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	const row = await env.DB.prepare(
		`SELECT r2_object_key FROM relay_events
		 WHERE event_id = ? AND athlete_key = ? LIMIT 1`,
	)
		.bind(eventId, athlete.athlete_key)
		.first<{ r2_object_key: string | null }>();

	if (!row || !row.r2_object_key) {
		return jsonResponse({ error: "FIT_EVENT_NOT_FOUND" }, 404);
	}

	const object = await env.FIT_BUCKET.get(row.r2_object_key);
	if (!object) {
		return jsonResponse({ error: "FIT_BLOB_MISSING" }, 404);
	}

	return new Response(object.body, {
		status: 200,
		headers: {
			"content-type": "application/octet-stream",
			"cache-control": "no-store",
		},
	});
}

export async function handleRelayAck(request: Request, env: Cloudflare.Env): Promise<Response> {
	const athlete = await authenticateBearer(request, env);
	if (!athlete) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	let body: AckBody;
	try {
		body = (await request.json()) as AckBody;
	} catch {
		return jsonResponse({ error: "INVALID_JSON" }, 400);
	}

	if (!Array.isArray(body.event_ids)) {
		return jsonResponse({ error: "MISSING_EVENT_IDS" }, 400);
	}
	const eventIds = Array.from(
		new Set(body.event_ids.filter((id): id is string => typeof id === "string" && id.length > 0)),
	);
	if (eventIds.length === 0) {
		return jsonResponse({ acked: 0 });
	}
	if (eventIds.length > RELAY_ACK_MAX_IDS) {
		return jsonResponse({ error: "ACK_BATCH_LIMIT_EXCEEDED", max: RELAY_ACK_MAX_IDS }, 400);
	}

	const placeholders = eventIds.map(() => "?").join(",");
	const ownedRows = await env.DB.prepare(
		`SELECT event_id, r2_object_key FROM relay_events
		 WHERE athlete_key = ? AND event_id IN (${placeholders})`,
	)
		.bind(athlete.athlete_key, ...eventIds)
		.all<{ event_id: string; r2_object_key: string | null }>();

	const owned = ownedRows.results ?? [];
	const r2Keys = owned.map((r) => r.r2_object_key).filter((k): k is string => Boolean(k));
	if (r2Keys.length > 0) {
		await env.FIT_BUCKET.delete(r2Keys);
	}

	const ownedIds = owned.map((r) => r.event_id);
	if (ownedIds.length > 0) {
		const delPlaceholders = ownedIds.map(() => "?").join(",");
		await env.DB.batch([
			env.DB.prepare(
				`DELETE FROM relay_events WHERE athlete_key = ? AND event_id IN (${delPlaceholders})`,
			).bind(athlete.athlete_key, ...ownedIds),
		]);
	}

	return jsonResponse({
		acked: ownedIds.length,
		deleted_r2: r2Keys.length,
	});
}
