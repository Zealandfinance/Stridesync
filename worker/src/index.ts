import {
	handleAuthCallback,
	handleAuthClaim,
	handleAuthDisconnect,
	handleAuthStart,
} from "./auth.ts";
import { runDailyPurge } from "./cron.ts";
import { handleApkDownload, handleAssetLinks, handleInstallLandingPage } from "./download.ts";
import {
	handleDirectActivitiesPull,
	handleDirectActivityFitDownload,
	handleDirectConnectionDelete,
	handleDirectConnectionStatus,
	handleDirectOAuthCallback,
	handleDirectOAuthStart,
	handleDirectWellnessPull,
	handleGarminWebhookChallenge,
	handleGarminWebhookPush,
} from "./garmin_direct.ts";
import { handleNarrate } from "./narrator.ts";
import { handleRelayAck, handleRelayEvents, handleRelayFit } from "./relay.ts";
import { jsonResponse } from "./types.ts";
import { handleGarminWebhook } from "./webhook.ts";
import { handleWorkoutDelete, handleWorkoutPush } from "./workouts.ts";

function withHeadSupport(method: string, response: Response): Response {
	return method === "HEAD"
		? new Response(null, { status: response.status, headers: response.headers })
		: response;
}

export default {
	async fetch(request: Request, env: Cloudflare.Env): Promise<Response> {
		const url = new URL(request.url);
		const path = url.pathname;
		const method = request.method.toUpperCase();
		const isGetOrHead = method === "GET" || method === "HEAD";

		if (isGetOrHead && (path === "/" || path === "/install" || path === "/open")) {
			return withHeadSupport(method, handleInstallLandingPage(request));
		}
		if (isGetOrHead && path === "/.well-known/assetlinks.json") {
			return withHeadSupport(method, handleAssetLinks());
		}

		if (isGetOrHead && path === "/health") {
			return withHeadSupport(method, jsonResponse({ ok: true, service: "stridesync-relay" }));
		}

		if (method === "GET" && path === "/v1/auth/start") {
			return handleDirectOAuthStart(request, env);
		}
		if (method === "POST" && path === "/v1/auth/start") {
			return handleAuthStart(request, env);
		}
		if (method === "GET" && path === "/v1/auth/callback") {
			const state = url.searchParams.get("state") ?? "";
			if (state.split(".").length === 3) {
				return handleAuthCallback(request, env);
			}
			return handleDirectOAuthCallback(request, env);
		}
		if (method === "POST" && path === "/v1/auth/claim") {
			return handleAuthClaim(request, env);
		}
		if (method === "DELETE" && path === "/v1/auth/disconnect") {
			return handleAuthDisconnect(request, env);
		}

		if (method === "GET" && path === "/v1/connections/status") {
			return handleDirectConnectionStatus(request, env);
		}
		if (method === "DELETE" && path === "/v1/connections") {
			return handleDirectConnectionDelete(request, env);
		}
		if (method === "GET" && path === "/v1/activities") {
			return handleDirectActivitiesPull(request, env);
		}
		if (method === "GET" && path === "/v1/wellness") {
			return handleDirectWellnessPull(request, env);
		}
		const activityFitMatch = path.match(/^\/v1\/activities\/([^/]+)\/fit$/);
		if (method === "GET" && activityFitMatch) {
			const summaryId = decodeURIComponent(activityFitMatch[1]);
			return handleDirectActivityFitDownload(request, summaryId, env);
		}

		if (method === "GET" && path === "/v1/webhooks/garmin") {
			return handleGarminWebhookChallenge(request);
		}
		if (method === "POST" && path === "/v1/webhooks/garmin") {
			return handleGarminWebhookPush(request, env);
		}
		if (method === "POST" && path.startsWith("/v1/garmin/webhook/")) {
			const feed = path.slice("/v1/garmin/webhook/".length);
			return handleGarminWebhook(request, feed, env);
		}

		if (method === "GET" && path === "/v1/relay/events") {
			return handleRelayEvents(request, env);
		}
		if (method === "GET" && path.startsWith("/v1/relay/fit/")) {
			const eventId = decodeURIComponent(path.slice("/v1/relay/fit/".length));
			return handleRelayFit(request, eventId, env);
		}
		if (method === "POST" && path === "/v1/relay/ack") {
			return handleRelayAck(request, env);
		}

		if (method === "POST" && path === "/v1/workouts/push") {
			return handleWorkoutPush(request, env);
		}
		if (method === "DELETE" && path.startsWith("/v1/workouts/")) {
			const clientWorkoutId = decodeURIComponent(path.slice("/v1/workouts/".length));
			return handleWorkoutDelete(request, clientWorkoutId, env);
		}

		if (method === "POST" && path === "/v1/narrate") {
			return handleNarrate(request, env);
		}

		if ((method === "GET" || method === "HEAD") && path === "/v1/download/apk") {
			return handleApkDownload(request, env);
		}

		return jsonResponse({ error: "NOT_FOUND" }, 404);
	},

	async scheduled(
		_controller: ScheduledController,
		env: Cloudflare.Env,
		ctx: ExecutionContext,
	): Promise<void> {
		ctx.waitUntil(runDailyPurge(env));
	},
} satisfies ExportedHandler<Cloudflare.Env>;
