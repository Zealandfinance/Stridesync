import { env, exports } from "cloudflare:workers";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vite-plus/test";
import schemaSql from "../migrations/0001_init.sql?raw";
import directSchemaSql from "../schema.sql?raw";
import { runDailyPurge } from "../src/cron.ts";
import { computeRelayEventId, sha256Hex } from "../src/crypto.ts";
import { validateNarratePayload, verifyNarrativeNumbers } from "../src/narrator.ts";
import { isAllowedFitDownloadUrl } from "../src/webhook.ts";

async function applyMigration(): Promise<void> {
	for (const rawSql of [schemaSql, directSchemaSql]) {
		const cleaned = rawSql
			.split("\n")
			.filter((line) => !line.trimStart().startsWith("--"))
			.join("\n");
		const statements = cleaned
			.split(";")
			.map((s) => s.trim())
			.filter((s) => s.length > 0);
		await env.DB.batch(statements.map((sql) => env.DB.prepare(sql)));
	}
}

async function clearDatabase(): Promise<void> {
	await env.DB.batch([
		env.DB.prepare("DELETE FROM relay_events"),
		env.DB.prepare("DELETE FROM workout_push_log"),
		env.DB.prepare("DELETE FROM narrator_usage"),
		env.DB.prepare("DELETE FROM athlete_links"),
		env.DB.prepare("DELETE FROM oauth_states"),
		env.DB.prepare("DELETE FROM direct_session_tokens"),
		env.DB.prepare("DELETE FROM garmin_connections"),
		env.DB.prepare("DELETE FROM garmin_activities"),
	]);
}

async function seedConnectedAthlete(
	athleteKey = "athlete-uuid-001",
	garminUserId = "garmin-u-001",
): Promise<string> {
	const bearerToken = `bearer-secret-${athleteKey}`;
	const tokenHash = await sha256Hex(bearerToken);
	const now = Math.floor(Date.now() / 1000);
	await env.DB.prepare(
		`INSERT INTO athlete_links (
			athlete_key, garmin_user_id, app_token_hash, consent_version,
			oauth_version, token_ciphertext, token_iv, token_expires_utc, created_utc, revoked_utc
		) VALUES (?, ?, ?, '2026-12-v1', 'OAUTH2_PKCE', ?, ?, ?, ?, NULL)`,
	)
		.bind(
			athleteKey,
			garminUserId,
			tokenHash,
			new Uint8Array([1, 2, 3, 4]),
			new Uint8Array(12),
			now + 3600,
			now,
		)
		.run();
	return bearerToken;
}

describe("StrideSync Worker Relay", () => {
	beforeAll(async () => {
		await applyMigration();
	});

	beforeEach(async () => {
		await clearDatabase();
	});

	afterEach(() => {
		vi.restoreAllMocks();
	});

	it("responds on /health", async () => {
		const res = await exports.default.fetch("https://example.com/health");
		expect(res.status).toBe(200);
		const json = (await res.json()) as { ok: boolean };
		expect(json.ok).toBe(true);
	});

	it("computes deterministic idempotency event_ids", async () => {
		const a = await computeRelayEventId("activities", "u1", "act123", "1797958800");
		const b = await computeRelayEventId("activities", "u1", "act123", "1797958800");
		const c = await computeRelayEventId("activities", "u1", "act124", "1797958800");
		expect(a).toBe(b);
		expect(a).toHaveLength(64);
		expect(a).not.toBe(c);
	});

	it("verifies F12 numeric faithfulness and rejects hallucinations and sign flips", () => {
		const metrics = {
			engine_tsb_entering: 4.2,
			chassis_tsb_entering: -22.5,
			chassis_ctl_7d_delta: 6.4,
			days_to_next_event: 44,
		};

		expect(
			verifyNarrativeNumbers(
				"Engine +4.2",
				"Chassis -22.5 after +6.4 jump; 44 days out.",
				metrics,
			).status,
		).toBe("ACCEPT");

		expect(
			verifyNarrativeNumbers("Engine +4", "Chassis -23; swap to easy bike.", metrics).status,
		).toBe("ACCEPT");

		const hallucinated = verifyNarrativeNumbers(
			"Chassis alert",
			"Chassis dropped to -30.0 — take 3 rest days.",
			metrics,
		);
		expect(hallucinated).toEqual({
			status: "FALLBACK_DETERMINISTIC",
			reason: "UNVERIFIED_NUMBER",
		});

		const signFlip = verifyNarrativeNumbers(
			"Ready to push",
			"Chassis sits at +22.5 today — push hard.",
			metrics,
		);
		expect(signFlip).toEqual({
			status: "FALLBACK_DETERMINISTIC",
			reason: "SIGN_FLIP",
		});
	});

	it("enforces strict /v1/narrate allowlist, PII rejection, feature flag, and 5/day cap", async () => {
		const validBase = {
			flashcard_id: "fc-1",
			category: "MISMATCH",
			persona_track: "TIME_GOAL",
			method_id: "PYRAMIDAL",
			severity: "CAUTION",
			confidence: "HIGH",
			heat_confounder: false,
			metrics: { engine_tsb_entering: 4.2, chassis_tsb_entering: -22.5 },
			recommended_action_code: "PIVOT_CROSS_TRAIN",
		};

		expect(validateNarratePayload({ ...validBase, extra_key: "nope" }).ok).toBe(false);
		expect(
			validateNarratePayload({ ...validBase, flashcard_id: "runner@example.com" }).ok,
		).toBe(false);
		expect(
			validateNarratePayload({ ...validBase, flashcard_id: "https://evil.example/a" }).ok,
		).toBe(false);
		expect(
			validateNarratePayload({ ...validBase, recommended_action_code: "-41.2865, 174.7762" }).ok,
		).toBe(false);
		expect(validateNarratePayload(validBase).ok).toBe(true);

		const bearer = await seedConnectedAthlete();

		// Unknown key returns 400
		const badRes = await exports.default.fetch("https://example.com/v1/narrate", {
			method: "POST",
			headers: {
				authorization: `Bearer ${bearer}`,
				"content-type": "application/json",
			},
			body: JSON.stringify({ ...validBase, athlete_name: "Alice" }),
		});
		expect(badRes.status).toBe(400);

		// Feature flag OFF by default returns deterministic fallback
		const offRes = await exports.default.fetch("https://example.com/v1/narrate", {
			method: "POST",
			headers: {
				authorization: `Bearer ${bearer}`,
				"content-type": "application/json",
			},
			body: JSON.stringify(validBase),
		});
		expect(offRes.status).toBe(200);
		expect(await offRes.json()).toEqual({
			status: "FALLBACK_DETERMINISTIC",
			reason: "NARRATOR_DISABLED",
		});

		// Verify atomic D1 5/day cap when enabled against mocked LLM endpoint
		const enabledEnv = {
			...env,
			NARRATOR_ENABLED: "true",
			LLM_ENDPOINT_URL: "https://llm.mock.local/narrate",
			LLM_MODEL_TAG: "test-llm",
		} as unknown as Cloudflare.Env;

		vi.spyOn(globalThis, "fetch").mockImplementation(async () => {
			return new Response(
				JSON.stringify({ headline: "Engine +4.2", body: "Chassis -22.5 today." }),
				{ status: 200, headers: { "content-type": "application/json" } },
			);
		});

		const { handleNarrate } = await import("../src/narrator.ts");
		for (let i = 0; i < 5; i++) {
			const res = await handleNarrate(
				new Request("https://example.com/v1/narrate", {
					method: "POST",
					headers: {
						authorization: `Bearer ${bearer}`,
						"content-type": "application/json",
					},
					body: JSON.stringify(validBase),
				}),
				enabledEnv,
			);
			expect(res.status).toBe(200);
			const json = (await res.json()) as { status: string };
			expect(json.status).toBe("ACCEPT");
		}

		// 6th call on same UTC day returns 429 RATE_LIMITED
		const capped = await handleNarrate(
			new Request("https://example.com/v1/narrate", {
				method: "POST",
				headers: {
					authorization: `Bearer ${bearer}`,
					"content-type": "application/json",
				},
				body: JSON.stringify(validBase),
			}),
			enabledEnv,
		);
		expect(capped.status).toBe(429);
		expect(await capped.json()).toEqual({
			status: "FALLBACK_DETERMINISTIC",
			reason: "RATE_LIMITED",
		});
	});

	it("handles PKCE auth start, single-use 120s handoff claim, and disconnect purge", async () => {
		const startRes = await exports.default.fetch("https://example.com/v1/auth/start", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: JSON.stringify({
				athlete_key: "athlete-pkce-1",
				device_id: "pixel-9",
				consent_version: "2026-12-v1",
			}),
		});
		expect(startRes.status).toBe(200);
		const startJson = (await startRes.json()) as {
			authorize_url: string;
			state: string;
			portal_constants_verified: boolean;
		};
		expect(startJson.authorize_url).toContain("code_challenge_method=S256");
		expect(startJson.portal_constants_verified).toBe(false);

		// Simulate OAuth callback with mocked Garmin token endpoint
		vi.spyOn(globalThis, "fetch").mockImplementation(async () => {
			return new Response(
				JSON.stringify({
					access_token: "garmin-access-xyz",
					refresh_token: "garmin-refresh-xyz",
					expires_in: 3600,
					user_id: "garmin-user-999",
				}),
				{ status: 200, headers: { "content-type": "application/json" } },
			);
		});

		const { handleAuthCallback } = await import("../src/auth.ts");
		const cbEnv = {
			...env,
			GARMIN_TOKEN_URL: "https://apis.garmin.com/oauth/token",
		} as unknown as Cloudflare.Env;

		const cbRes = await handleAuthCallback(
			new Request(
				`https://example.com/v1/auth/callback?code=auth-code-1&state=${encodeURIComponent(startJson.state)}`,
			),
			cbEnv,
		);
		expect(cbRes.status).toBe(302);
		const location = cbRes.headers.get("location")!;
		expect(location.startsWith("stridesync://auth/done?code=")).toBe(true);
		const handoffCode = new URL(location).searchParams.get("code")!;

		// First claim succeeds
		const claim1 = await exports.default.fetch("https://example.com/v1/auth/claim", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: JSON.stringify({ handoff_code: handoffCode, athlete_key: "athlete-pkce-1" }),
		});
		expect(claim1.status).toBe(200);
		const claimJson = (await claim1.json()) as { relay_bearer_token: string; garmin_connected: boolean };
		expect(claimJson.garmin_connected).toBe(true);
		expect(claimJson.relay_bearer_token.length).toBeGreaterThan(20);

		// Replay claim is rejected (single-use)
		const claim2 = await exports.default.fetch("https://example.com/v1/auth/claim", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: JSON.stringify({ handoff_code: handoffCode, athlete_key: "athlete-pkce-1" }),
		});
		expect(claim2.status).toBe(401);

		// Disconnect purges athlete_links
		const discRes = await exports.default.fetch("https://example.com/v1/auth/disconnect", {
			method: "DELETE",
			headers: { authorization: `Bearer ${claimJson.relay_bearer_token}` },
		});
		expect(discRes.status).toBe(204);
		const remaining = await env.DB.prepare("SELECT COUNT(*) as c FROM athlete_links").first<{ c: number }>();
		expect(remaining?.c).toBe(0);
	});

	it("validates SSRF allowlist, 5 MB body cap, webhook idempotency, R2 pull/ACK, workout push, deregister, and cron purge", async () => {
		expect(isAllowedFitDownloadUrl("https://apis.garmin.com/wellness-api/rest/activityFile?id=1")).toBe(
			true,
		);
		expect(isAllowedFitDownloadUrl("http://apis.garmin.com/file.fit")).toBe(false);
		expect(isAllowedFitDownloadUrl("https://169.254.169.254/latest")).toBe(false);
		expect(isAllowedFitDownloadUrl("https://evil.example.com/file.fit")).toBe(false);

		const bearer = await seedConnectedAthlete("athlete-w-1", "garmin-w-1");

		// 5 MB body cap
		const tooBig = new Uint8Array(5 * 1024 * 1024 + 10);
		const capRes = await exports.default.fetch("https://example.com/v1/garmin/webhook/activities", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: tooBig,
		});
		expect(capRes.status).toBe(413);

		// Duplicate webhook inserts once via INSERT OR IGNORE
		const webhookPayload = JSON.stringify({
			activities: [
				{
					userId: "garmin-w-1",
					activityId: "act-999",
					startTimeInSeconds: 1797958800,
					durationInSeconds: 1800,
				},
			],
		});
		const w1 = await exports.default.fetch("https://example.com/v1/garmin/webhook/activities", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: webhookPayload,
		});
		const w2 = await exports.default.fetch("https://example.com/v1/garmin/webhook/activities", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: webhookPayload,
		});
		expect(w1.status).toBe(200);
		expect(w2.status).toBe(200);

		const pull1 = await exports.default.fetch("https://example.com/v1/relay/events", {
			headers: { authorization: `Bearer ${bearer}` },
		});
		const pullJson = (await pull1.json()) as { events: Array<{ event_id: string }> };
		expect(pullJson.events).toHaveLength(1);

		// Push workout in symbolic mode (202 PENDING) + delete
		const pushRes = await exports.default.fetch("https://example.com/v1/workouts/push", {
			method: "POST",
			headers: {
				authorization: `Bearer ${bearer}`,
				"content-type": "application/json",
			},
			body: JSON.stringify({
				client_workout_id: "cwo-1",
				scheduled_date: "2026-12-24",
				payload_json: "{}",
			}),
		});
		expect(pushRes.status).toBe(202);

		// Store an R2 FIT blob event and verify GET + ACK deletes both D1 and R2
		const fitBytes = new Uint8Array([14, 16, 46, 70, 73, 84]);
		const r2Key = "fit/test/ev-fit-1.fit";
		await env.FIT_BUCKET.put(r2Key, fitBytes);
		await env.DB.prepare(
			`INSERT INTO relay_events (event_id, athlete_key, event_type, garmin_ref_id, payload_json, r2_object_key, received_utc, acked_utc)
			 VALUES ('ev-fit-1', 'athlete-w-1', 'ACTIVITY_FIT', 'fit-ref-1', NULL, ?, ?, NULL)`,
		)
			.bind(r2Key, Math.floor(Date.now() / 1000))
			.run();

		const fitRes = await exports.default.fetch("https://example.com/v1/relay/fit/ev-fit-1", {
			headers: { authorization: `Bearer ${bearer}` },
		});
		expect(fitRes.status).toBe(200);
		expect(new Uint8Array(await fitRes.arrayBuffer())).toEqual(fitBytes);

		const ackRes = await exports.default.fetch("https://example.com/v1/relay/ack", {
			method: "POST",
			headers: {
				authorization: `Bearer ${bearer}`,
				"content-type": "application/json",
			},
			body: JSON.stringify({ event_ids: ["ev-fit-1", pullJson.events[0].event_id] }),
		});
		expect(ackRes.status).toBe(200);
		expect(await ackRes.json()).toEqual({ acked: 2, deleted_r2: 1 });
		expect(await env.FIT_BUCKET.get(r2Key)).toBeNull();

		// Cron purge clears >30d relay_events/R2 and >90d workout_push_log
		const now = Math.floor(Date.now() / 1000);
		await env.FIT_BUCKET.put("fit/old.fit", new Uint8Array([1, 2]));
		await env.DB.batch([
			env.DB.prepare(
				`INSERT INTO relay_events (event_id, athlete_key, event_type, r2_object_key, received_utc)
				 VALUES ('old-ev', 'athlete-w-1', 'ACTIVITY_FIT', 'fit/old.fit', ?)`,
			).bind(now - 31 * 86400),
			env.DB.prepare(
				`INSERT INTO workout_push_log (client_workout_id, athlete_key, scheduled_date, status, updated_utc)
				 VALUES ('old-wo', 'athlete-w-1', '2026-01-01', 'PUSHED', ?)`,
			).bind(now - 91 * 86400),
		]);

		const purge = await runDailyPurge(env, now);
		expect(purge.deletedRelayEvents).toBe(1);
		expect(purge.deletedR2Objects).toBe(1);
		expect(purge.deletedWorkoutLogs).toBe(1);
		expect(await env.FIT_BUCKET.get("fit/old.fit")).toBeNull();

		// Immediate DEREGISTER purge
		const deregRes = await exports.default.fetch("https://example.com/v1/garmin/webhook/deregister", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: JSON.stringify({ deregistrations: [{ userId: "garmin-w-1" }] }),
		});
		expect(deregRes.status).toBe(200);
		const left = await env.DB.prepare("SELECT COUNT(*) as c FROM athlete_links").first<{ c: number }>();
		expect(left?.c).toBe(0);
	});

	it("handles GET /v1/auth/start PKCE redirect, D1 oauth_states callback -> stridesync://oauth/success, and /v1/webhooks/garmin challenge + idempotent upsert", async () => {
		// 1. GET /v1/auth/start?userId=app-user-42 -> 302 to Garmin oauth2Confirm + D1 oauth_states
		const startRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/auth/start?userId=app-user-42",
			{ redirect: "manual" },
		);
		expect(startRes.status).toBe(302);
		const location = startRes.headers.get("location");
		expect(location).toBeTruthy();
		const redirectUrl = new URL(location!);
		expect(`${redirectUrl.origin}${redirectUrl.pathname}`).toBe("https://connect.garmin.com/oauth2Confirm");
		expect(redirectUrl.searchParams.get("redirect_uri")).toBe(
			"https://worker.wellywind.workers.dev/v1/auth/callback",
		);
		expect(redirectUrl.searchParams.get("code_challenge_method")).toBe("S256");
		const state = redirectUrl.searchParams.get("state")!;
		expect(state.length).toBeGreaterThan(16);

		const savedState = await env.DB.prepare(
			"SELECT state, code_verifier, app_user_id FROM oauth_states WHERE state = ?",
		)
			.bind(state)
			.first<{ state: string; code_verifier: string; app_user_id: string }>();
		expect(savedState?.app_user_id).toBe("app-user-42");

		// 2. GET /v1/auth/callback -> token exchange + userId fetch + upsert garmin_connections + 302 stridesync://oauth/success
		const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
			const urlStr = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
			if (urlStr === "https://connectapi.garmin.com/di-oauth2-service/oauth/token") {
				return new Response(
					JSON.stringify({
						access_token: "garmin-access-xyz",
						refresh_token: "garmin-refresh-abc",
						expires_in: 3600,
					}),
					{ status: 200, headers: { "content-type": "application/json" } },
				);
			}
			if (urlStr === "https://apis.garmin.com/wellness-api/rest/user/id") {
				return new Response(JSON.stringify({ userId: "garmin-user-999" }), {
					status: 200,
					headers: { "content-type": "application/json" },
				});
			}
			return new Response("unexpected", { status: 500 });
		});

		const beforeNow = Math.floor(Date.now() / 1000);
		const cbRes = await exports.default.fetch(
			`https://worker.wellywind.workers.dev/v1/auth/callback?code=auth-code-99&state=${encodeURIComponent(state)}`,
			{ redirect: "manual" },
		);
		expect(cbRes.status).toBe(302);
		expect(cbRes.headers.get("location")).toBe("stridesync://oauth/success");
		expect(fetchMock).toHaveBeenCalledTimes(2);

		// State deleted (replay rejected)
		const replayRes = await exports.default.fetch(
			`https://worker.wellywind.workers.dev/v1/auth/callback?code=auth-code-99&state=${encodeURIComponent(state)}`,
			{ redirect: "manual" },
		);
		expect(replayRes.status).toBe(400);

		// Connection stored encrypted in D1 with expires_at = now + (3600 - 600)
		const conn = await env.DB.prepare(
			"SELECT app_user_id, garmin_user_id, access_token, refresh_token, expires_at FROM garmin_connections WHERE app_user_id = ?",
		)
			.bind("app-user-42")
			.first<{
				app_user_id: string;
				garmin_user_id: string;
				access_token: string;
				refresh_token: string;
				expires_at: number;
			}>();
		expect(conn?.garmin_user_id).toBe("garmin-user-999");
		expect(conn?.access_token.startsWith("gcm_v1:")).toBe(true);
		expect(conn?.access_token).not.toContain("garmin-access-xyz");
		expect(conn?.refresh_token.startsWith("gcm_v1:")).toBe(true);
		expect(conn!.expires_at).toBeGreaterThanOrEqual(beforeNow + 2995);
		expect(conn!.expires_at).toBeLessThanOrEqual(beforeNow + 3010);

		// 3. GET /v1/webhooks/garmin?challenge=... -> HTTP 200 {"challenge":"..."}
		const challengeRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/webhooks/garmin?challenge=verify-me-123",
		);
		expect(challengeRes.status).toBe(200);
		expect(await challengeRes.json()).toEqual({ challenge: "verify-me-123" });

		// 4. POST /v1/webhooks/garmin -> idempotent upsert on summary_id
		const webhookPayload = {
			activities: [
				{
					summaryId: "sum-1001",
					userId: "garmin-user-999",
					activityType: "RUNNING",
					startTimeInSeconds: 1798000000,
					durationInSeconds: 2400,
					distanceInMeters: 8500.5,
					averageHeartRateInBeatsPerMinute: 152,
				},
			],
		};
		const push1 = await exports.default.fetch("https://worker.wellywind.workers.dev/v1/webhooks/garmin", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: JSON.stringify(webhookPayload),
		});
		expect(push1.status).toBe(200);
		expect(await push1.json()).toEqual({ ok: true, received: 1 });

		// Duplicate summary_id updates cleanly without creating a second row
		const push2 = await exports.default.fetch("https://worker.wellywind.workers.dev/v1/webhooks/garmin", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: JSON.stringify({
				activities: [{ ...webhookPayload.activities[0], distanceInMeters: 8550.0 }],
			}),
		});
		expect(push2.status).toBe(200);

		const actRows = await env.DB.prepare(
			"SELECT summary_id, garmin_user_id, activity_type, distance_meters, avg_hr FROM garmin_activities",
		).all<{
			summary_id: string;
			garmin_user_id: string;
			activity_type: string;
			distance_meters: number;
			avg_hr: number;
		}>();
		expect(actRows.results?.length).toBe(1);
		expect(actRows.results?.[0].summary_id).toBe("sum-1001");
		expect(actRows.results?.[0].distance_meters).toBe(8550.0);
		expect(actRows.results?.[0].avg_hr).toBe(152);

		// 5. GET /v1/connections/status -> connected true, returns per-device session_token ONCE, never exposes OAuth tokens
		const statusRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/connections/status?userId=app-user-42",
		);
		expect(statusRes.status).toBe(200);
		const statusJson = (await statusRes.json()) as Record<string, unknown>;
		expect(statusJson.connected).toBe(true);
		expect(statusJson.garmin_user_id).toBe("garmin-user-999");
		expect(statusJson.access_token).toBeUndefined();
		expect(statusJson.refresh_token).toBeUndefined();
		const sessionToken = statusJson.session_token as string;
		expect(typeof sessionToken).toBe("string");
		expect(sessionToken.length).toBeGreaterThan(20);

		// Subsequent /status calls do NOT re-emit session_token
		const statusRes2 = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/connections/status?userId=app-user-42",
		);
		expect(((await statusRes2.json()) as Record<string, unknown>).session_token).toBeUndefined();

		// Unauthenticated ?userId= request is rejected cleanly
		const unauthActsRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/activities?userId=app-user-42&limit=50",
		);
		expect(unauthActsRes.status).toBe(401);

		// 6. GET /v1/activities -> returns synced activities with valid per-device Bearer token
		const actsPullRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/activities?userId=app-user-42&limit=50",
			{ headers: { authorization: `Bearer ${sessionToken}` } },
		);
		expect(actsPullRes.status).toBe(200);
		const actsPullJson = (await actsPullRes.json()) as {
			connected: boolean;
			activities: Array<{ summary_id: string; distance_meters: number; r2_fit_key: string | null }>;
		};
		expect(actsPullJson.connected).toBe(true);
		expect(actsPullJson.activities).toHaveLength(1);
		expect(actsPullJson.activities[0].summary_id).toBe("sum-1001");
		expect(actsPullJson.activities[0].distance_meters).toBe(8550.0);
		expect(actsPullJson.activities[0].r2_fit_key).toBeNull();

		// 6b. GET /v1/activities/:summaryId/fit -> 404 when r2_fit_key is null
		const missingFitRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/activities/sum-1001/fit?userId=app-user-42",
			{ headers: { authorization: `Bearer ${sessionToken}` } },
		);
		expect(missingFitRes.status).toBe(404);

		// 6c. activityFiles webhook stores .fit in R2 & GET /v1/activities/:summaryId/fit streams it with application/vnd.ant.fit
		const sampleFitBytes = new Uint8Array([14, 16, 65, 1, 2, 3, 4, 5]);
		fetchMock.mockImplementationOnce(async (input) => {
			const urlStr = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
			expect(urlStr).toBe("https://apis.garmin.com/wellness-api/rest/activityFile?id=1001");
			return new Response(sampleFitBytes, { status: 200 });
		});

		const fitPushRes = await exports.default.fetch("https://worker.wellywind.workers.dev/v1/webhooks/garmin", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: JSON.stringify({
				activityFiles: [
					{
						summaryId: "sum-1001",
						userId: "garmin-user-999",
						fileType: "FIT",
						callbackURL: "https://apis.garmin.com/wellness-api/rest/activityFile?id=1001",
					},
				],
			}),
		});
		expect(fitPushRes.status).toBe(200);

		const fitDownloadRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/activities/sum-1001/fit?userId=app-user-42",
			{ headers: { authorization: `Bearer ${sessionToken}` } },
		);
		expect(fitDownloadRes.status).toBe(200);
		expect(fitDownloadRes.headers.get("content-type")).toBe("application/vnd.ant.fit");
		expect(new Uint8Array(await fitDownloadRes.arrayBuffer())).toEqual(sampleFitBytes);

		// 6d. Wrong user cannot read sum-1001 FIT
		const unauthFitRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/activities/sum-1001/fit?userId=someone-else",
		);
		expect(unauthFitRes.status).toBe(404);

		// 6e. Direct Health API dailies/sleeps/hrv webhook -> GET /v1/wellness
		const healthRes = await exports.default.fetch("https://worker.wellywind.workers.dev/v1/webhooks/garmin", {
			method: "POST",
			headers: { "content-type": "application/json" },
			body: JSON.stringify({
				dailies: [{ userId: "garmin-user-999", calendarDate: "2026-12-24", restingHeartRateInBeatsPerMinute: 49, averageStressLevel: 24, bodyBatteryHighestValue: 88 }],
				sleeps: [{ userId: "garmin-user-999", calendarDate: "2026-12-24", overallSleepScore: 84, durationInSeconds: 27900 }],
				hrv: [{ userId: "garmin-user-999", calendarDate: "2026-12-24", lastNightAvg: 72.5, weeklyAvg: 68.0 }],
			}),
		});
		expect(healthRes.status).toBe(200);

		const wellnessRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/wellness?userId=app-user-42&limit=10",
			{ headers: { authorization: `Bearer ${sessionToken}` } },
		);
		expect(wellnessRes.status).toBe(200);
		const wellnessJson = (await wellnessRes.json()) as {
			connected: boolean;
			wellness: Array<{ calendar_date: string; resting_hr: number; sleep_score: number; hrv_nightly_ms: number }>;
		};
		expect(wellnessJson.connected).toBe(true);
		expect(wellnessJson.wellness).toHaveLength(1);
		expect(wellnessJson.wellness[0].resting_hr).toBe(49);
		expect(wellnessJson.wellness[0].sleep_score).toBe(84);
		expect(wellnessJson.wellness[0].hrv_nightly_ms).toBe(72.5);

		// 6f. Direct Training API workout create + schedule + idempotency + delete using per-device Bearer token
		fetchMock.mockImplementation(async (input) => {
			const urlStr = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
			if (urlStr === "https://apis.garmin.com/training-api/workout/workout") {
				return new Response(JSON.stringify({ workoutId: 998877 }), {
					status: 200,
					headers: { "content-type": "application/json" },
				});
			}
			if (urlStr === "https://apis.garmin.com/training-api/workout/schedule") {
				return new Response("554433", {
					status: 200,
					headers: { "content-type": "application/json" },
				});
			}
			if (urlStr.startsWith("https://apis.garmin.com/training-api/workout/schedule/") ||
				urlStr.startsWith("https://apis.garmin.com/training-api/workout/workout/")) {
				return new Response(null, { status: 204 });
			}
			return new Response("unexpected", { status: 500 });
		});

		const directPushRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/workouts/push?userId=app-user-42",
			{
				method: "POST",
				headers: {
					authorization: `Bearer ${sessionToken}`,
					"content-type": "application/json",
				},
				body: JSON.stringify({
					client_workout_id: "cwo-direct-1",
					scheduled_date: "2026-12-25",
					payload_json: JSON.stringify({ workoutName: "Easy 45m", sport: "RUNNING", steps: [] }),
				}),
			},
		);
		expect(directPushRes.status).toBe(200);
		const directPushJson = (await directPushRes.json()) as {
			garmin_workout_id: string;
			garmin_schedule_id: string;
			status: string;
		};
		expect(directPushJson.garmin_workout_id).toBe("998877");
		expect(directPushJson.garmin_schedule_id).toBe("554433");
		expect(directPushJson.status).toBe("PUSHED");

		const directPushReplay = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/workouts/push?userId=app-user-42",
			{
				method: "POST",
				headers: {
					authorization: `Bearer ${sessionToken}`,
					"content-type": "application/json",
				},
				body: JSON.stringify({
					client_workout_id: "cwo-direct-1",
					scheduled_date: "2026-12-25",
					payload_json: JSON.stringify({ workoutName: "Easy 45m", sport: "RUNNING", steps: [] }),
				}),
			},
		);
		expect(directPushReplay.status).toBe(200);
		expect(((await directPushReplay.json()) as { idempotent: boolean }).idempotent).toBe(true);

		const directDelWorkoutRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/workouts/cwo-direct-1?userId=app-user-42",
			{
				method: "DELETE",
				headers: { authorization: `Bearer ${sessionToken}` },
			},
		);
		expect(directDelWorkoutRes.status).toBe(200);

		// 7. DELETE /v1/connections -> disconnects user cleanly
		const delConnRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/connections?userId=app-user-42",
			{
				method: "DELETE",
				headers: { authorization: `Bearer ${sessionToken}` },
			},
		);
		expect(delConnRes.status).toBe(200);
		const afterDelPull = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/activities?userId=app-user-42",
		);
		expect(afterDelPull.status).toBe(404);
	});

	it("serves APK from R2 only when valid download token matches stored SHA-256 hash", async () => {
		const token = "secret-phone-install-token-123";
		const tokenHash = await sha256Hex(token);
		const fakeApkBytes = new Uint8Array([0x50, 0x4b, 0x03, 0x04, 0x14, 0x00]);

		await env.FIT_BUCKET.put("releases/stridesync-debug.apk.sha256", tokenHash);
		await env.FIT_BUCKET.put("releases/stridesync-debug.apk", fakeApkBytes);

		const missingRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/download/apk",
		);
		expect(missingRes.status).toBe(401);

		const badRes = await exports.default.fetch(
			"https://worker.wellywind.workers.dev/v1/download/apk?token=wrong-token",
		);
		expect(badRes.status).toBe(403);

		const headRes = await exports.default.fetch(
			`https://worker.wellywind.workers.dev/v1/download/apk?token=${token}`,
			{ method: "HEAD" },
		);
		expect(headRes.status).toBe(200);
		expect(headRes.headers.get("content-type")).toBe("application/vnd.android.package-archive");
		expect(headRes.headers.get("content-length")).toBe(String(fakeApkBytes.length));

		const okRes = await exports.default.fetch(
			`https://worker.wellywind.workers.dev/v1/download/apk?token=${token}`,
		);
		expect(okRes.status).toBe(200);
		expect(okRes.headers.get("content-disposition")).toContain("StrideSync-debug.apk");
		const downloaded = new Uint8Array(await okRes.arrayBuffer());
		expect(Array.from(downloaded)).toEqual(Array.from(fakeApkBytes));
	});

	it("serves install landing page and Android App Links assetlinks.json", async () => {
		const landingRes = await exports.default.fetch(
			"https://stridesync.wellywind.workers.dev/?token=beta%20code%3Cscript%3E",
		);
		expect(landingRes.status).toBe(200);
		expect(landingRes.headers.get("content-type")).toContain("text/html");
		const html = await landingRes.text();
		expect(html).toContain("Open StrideSync App");
		expect(html).toContain("Download StrideSync Beta (.apk)");
		expect(html).not.toContain("<script>");

		const noTokenRes = await exports.default.fetch("https://stridesync.wellywind.workers.dev/");
		expect(noTokenRes.status).toBe(200);
		const noTokenHtml = await noTokenRes.text();
		expect(noTokenHtml).toContain('action="/v1/download/apk"');

		const assetLinksRes = await exports.default.fetch(
			"https://stridesync.wellywind.workers.dev/.well-known/assetlinks.json",
		);
		expect(assetLinksRes.status).toBe(200);
		expect(assetLinksRes.headers.get("content-type")).toContain("application/json");
		const links = await assetLinksRes.json<
			Array<{
				target: { package_name: string; sha256_cert_fingerprints: string[] };
			}>
		>();
		expect(links[0].target.package_name).toBe("nz.stridesync");
		expect(links[0].target.sha256_cert_fingerprints[0]).toMatch(/^[A-F0-9]{2}(:[A-F0-9]{2}){31}$/);

		const headLanding = await exports.default.fetch("https://stridesync.wellywind.workers.dev/", {
			method: "HEAD",
		});
		expect(headLanding.status).toBe(200);
		const headAssetLinks = await exports.default.fetch(
			"https://stridesync.wellywind.workers.dev/.well-known/assetlinks.json",
			{ method: "HEAD" },
		);
		expect(headAssetLinks.status).toBe(200);
	});
});
