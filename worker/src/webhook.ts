import { purgeAthleteRelayData } from "./auth.ts";
import { computeRelayEventId, hmacVerifyBase64Url, sha256Hex } from "./crypto.ts";
import {
	MAX_FIT_DOWNLOAD_BYTES,
	MAX_WEBHOOK_BODY_BYTES,
	isSymbolicValue,
	jsonResponse,
	nowUtcSeconds,
} from "./types.ts";

const ALLOWED_FEEDS = new Set([
	"activities",
	"activity_files",
	"dailies",
	"hrv",
	"sleeps",
	"deregister",
]);

const ALLOWED_GARMIN_HOST_SUFFIXES = ["garmin.com", "garmin.cn"];

interface WebhookItem {
	userId?: string;
	summaryId?: string;
	activityId?: string | number;
	callbackURL?: string;
	fileUrl?: string;
	startTimeInSeconds?: number;
	[key: string]: unknown;
}

/**
 * Symbolic Garmin webhook ingress verification stub.
 * TODO(docs/04_sync_security_legal.md): Populate exact Garmin webhook signature header
 *  and signature scheme after Starter Developer Portal approval.
 */
export async function verifyGarminIngress(
	request: Request,
	rawBody: string,
	env: Cloudflare.Env,
): Promise<boolean> {
	// Symbolic header name placeholder until Starter Developer Portal confirms the header.
	const symbolicHeaderName = "VERIFY_GARMIN_WEBHOOK_SIGNATURE_HEADER";
	const providedSig = request.headers.get(symbolicHeaderName);
	if (isSymbolicValue(env.GARMIN_WEBHOOK_SECRET)) {
		// Unverified symbolic mode: allow ingress in local/test harnesses without fake secrets.
		return true;
	}
	if (!providedSig) {
		return false;
	}
	return hmacVerifyBase64Url(rawBody, providedSig, env.GARMIN_WEBHOOK_SECRET);
}

/**
 * SSRF guard for Garmin callbackURL / FIT file downloads.
 * Allows only HTTPS URLs on *.garmin.com / *.garmin.cn, rejecting IP literals,
 * embedded credentials, localhost, and non-HTTPS schemes.
 */
export function isAllowedFitDownloadUrl(urlString: string): boolean {
	let parsed: URL;
	try {
		parsed = new URL(urlString);
	} catch {
		return false;
	}
	if (parsed.protocol !== "https:") return false;
	if (parsed.username || parsed.password) return false;

	const host = parsed.hostname.toLowerCase();
	if (!host || host === "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
		return false;
	}
	// Reject IPv4 or IPv6 literals
	if (/^\d{1,3}(\.\d{1,3}){3}$/.test(host) || host.includes(":")) {
		return false;
	}
	return ALLOWED_GARMIN_HOST_SUFFIXES.some(
		(suffix) => host === suffix || host.endsWith(`.${suffix}`),
	);
}

async function readBodyWithByteCap(
	request: Request,
	maxBytes: number,
): Promise<{ ok: true; text: string } | { ok: false; status: number; error: string }> {
	const contentLenHeader = request.headers.get("content-length");
	if (contentLenHeader) {
		const declared = Number.parseInt(contentLenHeader, 10);
		if (Number.isFinite(declared) && declared > maxBytes) {
			return { ok: false, status: 413, error: "PAYLOAD_TOO_LARGE" };
		}
	}

	if (!request.body) {
		return { ok: true, text: "" };
	}

	const reader = request.body.getReader();
	const chunks: Uint8Array[] = [];
	let total = 0;

	while (true) {
		const { done, value } = await reader.read();
		if (done) break;
		total += value.byteLength;
		if (total > maxBytes) {
			await reader.cancel();
			return { ok: false, status: 413, error: "PAYLOAD_TOO_LARGE" };
		}
		chunks.push(value);
	}

	const merged = new Uint8Array(total);
	let offset = 0;
	for (const chunk of chunks) {
		merged.set(chunk, offset);
		offset += chunk.byteLength;
	}
	return { ok: true, text: new TextDecoder().decode(merged) };
}

function extractFeedItems(feed: string, payload: Record<string, unknown>): WebhookItem[] {
	const candidateArrays = [
		payload[feed],
		payload.activities,
		payload.activityFiles,
		payload.dailies,
		payload.hrv,
		payload.sleeps,
		payload.deregistrations,
		payload.items,
	];
	for (const arr of candidateArrays) {
		if (Array.isArray(arr)) {
			return arr.filter((x): x is WebhookItem => typeof x === "object" && x !== null);
		}
	}
	if (typeof payload.userId === "string") {
		return [payload as WebhookItem];
	}
	return [];
}

function mapEventType(feed: string): string {
	switch (feed) {
		case "activity_files":
			return "ACTIVITY_FIT";
		case "activities":
			return "ACTIVITY_JSON";
		case "dailies":
			return "WELLNESS_DAILY";
		case "hrv":
			return "HRV";
		case "sleeps":
			return "SLEEP";
		case "deregister":
			return "DEREGISTER";
		default:
			return "ACTIVITY_JSON";
	}
}

export async function handleGarminWebhook(
	request: Request,
	feed: string,
	env: Cloudflare.Env,
): Promise<Response> {
	const normalizedFeed = feed.toLowerCase();
	if (!ALLOWED_FEEDS.has(normalizedFeed)) {
		return jsonResponse({ error: "UNKNOWN_WEBHOOK_FEED" }, 404);
	}

	const bodyRead = await readBodyWithByteCap(request, MAX_WEBHOOK_BODY_BYTES);
	if (!bodyRead.ok) {
		return jsonResponse({ error: bodyRead.error }, bodyRead.status);
	}

	const verified = await verifyGarminIngress(request, bodyRead.text, env);
	if (!verified) {
		return jsonResponse({ error: "INVALID_WEBHOOK_SIGNATURE" }, 401);
	}

	let parsedPayload: Record<string, unknown>;
	try {
		parsedPayload = JSON.parse(bodyRead.text) as Record<string, unknown>;
	} catch {
		return jsonResponse({ error: "INVALID_JSON" }, 400);
	}

	const items = extractFeedItems(normalizedFeed, parsedPayload);
	if (items.length === 0) {
		return jsonResponse({ accepted: 0 });
	}

	const userIds = Array.from(
		new Set(items.map((item) => item.userId).filter((id): id is string => typeof id === "string" && id.length > 0)),
	);
	if (userIds.length === 0) {
		return jsonResponse({ accepted: 0 });
	}

	const placeholders = userIds.map(() => "?").join(",");
	const linksResult = await env.DB.prepare(
		`SELECT athlete_key, garmin_user_id FROM athlete_links
		 WHERE garmin_user_id IN (${placeholders}) AND revoked_utc IS NULL`,
	)
		.bind(...userIds)
		.all<{ athlete_key: string; garmin_user_id: string }>();

	const userIdToAthlete = new Map<string, string>();
	for (const row of linksResult.results ?? []) {
		userIdToAthlete.set(row.garmin_user_id, row.athlete_key);
	}

	if (normalizedFeed === "deregister") {
		let purgedAthletes = 0;
		for (const athleteKey of new Set(userIdToAthlete.values())) {
			await purgeAthleteRelayData(athleteKey, env);
			purgedAthletes++;
		}
		return jsonResponse({ status: "DEREGISTERED", purged_athletes: purgedAthletes });
	}

	const now = nowUtcSeconds();
	const eventType = mapEventType(normalizedFeed);
	const statements: D1PreparedStatement[] = [];

	for (let i = 0; i < items.length; i++) {
		const item = items[i];
		const garminUserId = item.userId;
		if (!garminUserId) continue;
		const athleteKey = userIdToAthlete.get(garminUserId);
		if (!athleteKey) continue;

		const garminRefId = String(item.activityId ?? item.summaryId ?? `idx-${i}`);
		const keyPart = String(item.startTimeInSeconds ?? item.summaryId ?? i);
		const eventId = await computeRelayEventId(normalizedFeed, garminUserId, garminRefId, keyPart);

		const downloadUrl =
			typeof item.callbackURL === "string"
				? item.callbackURL
				: typeof item.fileUrl === "string"
					? item.fileUrl
					: null;

		let r2Key: string | null = null;
		let payloadJson: string | null = JSON.stringify(item);

		if (normalizedFeed === "activity_files" && downloadUrl) {
			if (!isAllowedFitDownloadUrl(downloadUrl)) {
				return jsonResponse({ error: "SSRF_HOST_REJECTED" }, 400);
			}
			const fitRes = await fetch(downloadUrl);
			if (!fitRes.ok) {
				return jsonResponse({ error: "FIT_UPSTREAM_FETCH_FAILED", status: fitRes.status }, 502);
			}
			const fitBuf = await fitRes.arrayBuffer();
			if (fitBuf.byteLength > MAX_FIT_DOWNLOAD_BYTES) {
				return jsonResponse({ error: "FIT_FILE_TOO_LARGE" }, 413);
			}
			const athleteHash = await sha256Hex(athleteKey);
			r2Key = `fit/${athleteHash}/${eventId}.fit`;
			await env.FIT_BUCKET.put(r2Key, fitBuf, {
				httpMetadata: { contentType: "application/octet-stream" },
			});
			payloadJson = null;
		}

		statements.push(
			env.DB.prepare(
				`INSERT OR IGNORE INTO relay_events (
					event_id, athlete_key, event_type, garmin_ref_id,
					payload_json, r2_object_key, received_utc, acked_utc
				) VALUES (?, ?, ?, ?, ?, ?, ?, NULL)`,
			).bind(eventId, athleteKey, eventType, garminRefId, payloadJson, r2Key, now),
		);
	}

	if (statements.length > 0) {
		// Batch in chunks of <= 45 so each invocation stays well under D1 Free's 50-query cap.
		for (let i = 0; i < statements.length; i += 45) {
			await env.DB.batch(statements.slice(i, i + 45));
		}
	}

	return jsonResponse({ accepted: statements.length });
}
