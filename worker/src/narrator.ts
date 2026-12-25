import { authenticateBearer } from "./auth.ts";
import { verifyDirectSessionAuth } from "./garmin_direct.ts";
import {
	NARRATOR_DAILY_LIMIT,
	NARRATOR_TIMEOUT_MS,
	isSymbolicValue,
	jsonResponse,
} from "./types.ts";

const ALLOWED_KEYS = new Set([
	"flashcard_id",
	"category",
	"persona_track",
	"method_id",
	"severity",
	"confidence",
	"heat_confounder",
	"metrics",
	"recommended_action_code",
]);

const EMAIL_PATTERN = /[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}/i;
const URL_PATTERN = /\bhttps?:\/\/\S+|\bwww\.\S+/i;
const LAT_LON_PATTERN = /-?\d{1,3}\.\d{3,}\s*,\s*-?\d{1,3}\.\d{3,}/;
const NUMBER_TOKEN_REGEX = /(?<![A-Za-z0-9_.])([+-]?\d+(?:\.\d+)?)(?![A-Za-z0-9_.])/g;

export interface NarrateRequestPayload {
	flashcard_id: string;
	category: string;
	persona_track: string;
	method_id: string;
	severity: string;
	confidence: string;
	heat_confounder: boolean;
	metrics: Record<string, number>;
	recommended_action_code: string;
}

export type NarratorCheckResult =
	| { status: "ACCEPT"; headline: string; body: string }
	| { status: "FALLBACK_DETERMINISTIC"; reason: "UNVERIFIED_NUMBER" | "SIGN_FLIP" };

export function validateNarratePayload(
	raw: unknown,
): { ok: true; payload: NarrateRequestPayload } | { ok: false; error: string } {
	if (typeof raw !== "object" || raw === null || Array.isArray(raw)) {
		return { ok: false, error: "INVALID_PAYLOAD_OBJECT" };
	}

	const record = raw as Record<string, unknown>;
	for (const key of Object.keys(record)) {
		if (!ALLOWED_KEYS.has(key)) {
			return { ok: false, error: `UNKNOWN_KEY_${key}` };
		}
	}
	for (const required of ALLOWED_KEYS) {
		if (!(required in record)) {
			return { ok: false, error: `MISSING_KEY_${required}` };
		}
	}

	const stringFields = [
		"flashcard_id",
		"category",
		"persona_track",
		"method_id",
		"severity",
		"confidence",
		"recommended_action_code",
	] as const;

	for (const field of stringFields) {
		const val = record[field];
		if (typeof val !== "string" || val.trim().length === 0 || val.length > 80) {
			return { ok: false, error: `INVALID_FIELD_${field}` };
		}
		if (containsPiiPattern(val)) {
			return { ok: false, error: "PII_PATTERN_REJECTED" };
		}
	}

	if (typeof record.heat_confounder !== "boolean") {
		return { ok: false, error: "INVALID_HEAT_CONFOUNDER" };
	}

	const rawMetrics = record.metrics;
	if (typeof rawMetrics !== "object" || rawMetrics === null || Array.isArray(rawMetrics)) {
		return { ok: false, error: "INVALID_METRICS_MAP" };
	}

	const metrics: Record<string, number> = {};
	for (const [mKey, mVal] of Object.entries(rawMetrics as Record<string, unknown>)) {
		if (containsPiiPattern(mKey)) {
			return { ok: false, error: "PII_PATTERN_REJECTED" };
		}
		if (typeof mVal !== "number" || !Number.isFinite(mVal)) {
			return { ok: false, error: `NON_NUMERIC_METRIC_${mKey}` };
		}
		metrics[mKey] = mVal;
	}

	return {
		ok: true,
		payload: record as unknown as NarrateRequestPayload,
	};
}

export function containsPiiPattern(value: string): boolean {
	return EMAIL_PATTERN.test(value) || URL_PATTERN.test(value) || LAT_LON_PATTERN.test(value);
}

/**
 * Post-response numeric faithfulness verifier (F12):
 * - Decimals must match an input metric within +-0.1 with identical sign.
 * - Integers must match an input metric within +-0.5 rounding tolerance with identical sign.
 * - Sign flips (+22.5 vs -22.5) and unverified numbers return FALLBACK_DETERMINISTIC.
 */
export function verifyNarrativeNumbers(
	headline: string,
	body: string,
	metrics: Record<string, number>,
): NarratorCheckResult {
	const allowedValues = Object.values(metrics);
	const combined = `${headline} ${body}`.trim();
	const matches = combined.matchAll(NUMBER_TOKEN_REGEX);

	for (const match of matches) {
		const rawToken = match[1];
		const parsed = Number(rawToken);
		if (!Number.isFinite(parsed)) {
			return { status: "FALLBACK_DETERMINISTIC", reason: "UNVERIFIED_NUMBER" };
		}
		const isDecimal = rawToken.includes(".");
		const tolerance = isDecimal ? 0.1 : 0.5;

		const matched = allowedValues.some(
			(allowed) => sameSignOrZero(parsed, allowed) && Math.abs(parsed - allowed) <= tolerance + 1e-9,
		);
		if (matched) continue;

		const signFlip = allowedValues.some(
			(allowed) =>
				parsed !== 0 &&
				allowed !== 0 &&
				((parsed > 0 && allowed < 0) || (parsed < 0 && allowed > 0)) &&
				Math.abs(Math.abs(parsed) - Math.abs(allowed)) <= tolerance + 1e-9,
		);
		return {
			status: "FALLBACK_DETERMINISTIC",
			reason: signFlip ? "SIGN_FLIP" : "UNVERIFIED_NUMBER",
		};
	}

	return { status: "ACCEPT", headline, body };
}

function sameSignOrZero(candidate: number, expected: number): boolean {
	if (candidate === 0 && expected === 0) return true;
	return (candidate >= 0 && expected >= 0) || (candidate <= 0 && expected <= 0);
}

const DIRECT_RELAY_SESSION_MARKER = "DIRECT_WORKER_RELAY_SESSION";

export async function handleNarrate(request: Request, env: Cloudflare.Env): Promise<Response> {
	let athleteKey: string | null = (await authenticateBearer(request, env))?.athlete_key ?? null;
	if (!athleteKey) {
		const authHeader = request.headers.get("authorization") ?? "";
		const bearer = authHeader.toLowerCase().startsWith("bearer ") ? authHeader.slice(7).trim() : "";
		const url = new URL(request.url);
		const userId = url.searchParams.get("userId")?.trim() || request.headers.get("x-user-id")?.trim() || "";
		if (bearer && userId) {
			const conn = await env.DB.prepare(
				"SELECT app_user_id FROM garmin_connections WHERE app_user_id = ? LIMIT 1",
			)
				.bind(userId)
				.first<{ app_user_id: string }>()
				.catch(() => null);
			if (conn && (await verifyDirectSessionAuth(request, userId, env))) {
				athleteKey = conn.app_user_id;
			}
		}
	}
	if (!athleteKey) {
		return jsonResponse({ error: "UNAUTHORIZED" }, 401);
	}

	let rawBody: unknown;
	try {
		rawBody = await request.json();
	} catch {
		return jsonResponse({ error: "INVALID_JSON" }, 400);
	}

	const validation = validateNarratePayload(rawBody);
	if (!validation.ok) {
		return jsonResponse({ error: validation.error }, 400);
	}

	const narratorEnabled: string = env.NARRATOR_ENABLED;
	if (narratorEnabled !== "true") {
		return jsonResponse({
			status: "FALLBACK_DETERMINISTIC",
			reason: "NARRATOR_DISABLED",
		});
	}

	const utcDay = new Date().toISOString().slice(0, 10);
	const rateResults = await env.DB.batch([
		env.DB.prepare(
			"INSERT OR IGNORE INTO narrator_usage (athlete_key, utc_day, call_count) VALUES (?, ?, 0)",
		).bind(athleteKey, utcDay),
		env.DB.prepare(
			`UPDATE narrator_usage
			 SET call_count = call_count + 1
			 WHERE athlete_key = ? AND utc_day = ? AND call_count < ?
			 RETURNING call_count`,
		).bind(athleteKey, utcDay, NARRATOR_DAILY_LIMIT),
	]);

	const updatedRows = rateResults[1]?.results ?? [];
	if (updatedRows.length === 0) {
		return jsonResponse(
			{
				status: "FALLBACK_DETERMINISTIC",
				reason: "RATE_LIMITED",
			},
			429,
		);
	}

	if (isSymbolicValue(env.LLM_ENDPOINT_URL)) {
		return jsonResponse({
			status: "FALLBACK_DETERMINISTIC",
			reason: "LLM_ENDPOINT_UNVERIFIED",
		});
	}

	try {
		const llmRes = await fetch(env.LLM_ENDPOINT_URL, {
			method: "POST",
			signal: AbortSignal.timeout(NARRATOR_TIMEOUT_MS),
			headers: {
				authorization: `Bearer ${env.LLM_API_KEY}`,
				"content-type": "application/json",
			},
			body: JSON.stringify({
				model: env.LLM_MODEL_TAG,
				snapshot: validation.payload,
			}),
		});
		if (!llmRes.ok) {
			return jsonResponse({
				status: "FALLBACK_DETERMINISTIC",
				reason: "UPSTREAM_ERROR",
			});
		}
		const llmJson = (await llmRes.json()) as { headline?: unknown; body?: unknown };
		if (typeof llmJson.headline !== "string" || typeof llmJson.body !== "string") {
			return jsonResponse({
				status: "FALLBACK_DETERMINISTIC",
				reason: "INVALID_LLM_SHAPE",
			});
		}

		const verified = verifyNarrativeNumbers(
			llmJson.headline,
			llmJson.body,
			validation.payload.metrics,
		);
		if (verified.status === "FALLBACK_DETERMINISTIC") {
			return jsonResponse(verified);
		}
		return jsonResponse({
			status: "ACCEPT",
			headline: verified.headline,
			body: verified.body,
			model_tag: env.LLM_MODEL_TAG,
		});
	} catch {
		return jsonResponse({
			status: "FALLBACK_DETERMINISTIC",
			reason: "TIMEOUT_OR_FETCH_ERROR",
		});
	}
}
