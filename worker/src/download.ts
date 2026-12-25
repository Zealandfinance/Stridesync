import { constantTimeEqual, sha256Hex } from "./crypto.ts";
import { jsonResponse } from "./types.ts";

export const APK_BETA_R2_OBJECT_KEY = "releases/stridesync-beta.apk";
export const APK_BETA_TOKEN_HASH_R2_KEY = "releases/stridesync-beta.apk.sha256";
export const APK_R2_OBJECT_KEY = "releases/stridesync-debug.apk";
export const APK_TOKEN_HASH_R2_KEY = "releases/stridesync-debug.apk.sha256";

export const ANDROID_APP_PACKAGE = "nz.stridesync";
export const RELEASE_CERT_SHA256 =
	"5F:69:60:DD:56:BA:A1:C7:0B:A8:7E:7E:60:66:EE:9F:D1:05:05:5A:40:2A:E7:45:24:88:97:43:B4:B1:49:DC";

function escapeHtml(raw: string): string {
	return raw
		.replaceAll("&", "&amp;")
		.replaceAll("<", "&lt;")
		.replaceAll(">", "&gt;")
		.replaceAll('"', "&quot;")
		.replaceAll("'", "&#39;");
}

/**
 * Serves Android Digital Asset Links for App Links verification (`autoVerify="true"`).
 */
export function handleAssetLinks(): Response {
	const payload = [
		{
			relation: ["delegate_permission/common.handle_all_urls"],
			target: {
				namespace: "android_app",
				package_name: ANDROID_APP_PACKAGE,
				sha256_cert_fingerprints: [RELEASE_CERT_SHA256],
			},
		},
	];
	return new Response(JSON.stringify(payload, null, 2), {
		status: 200,
		headers: {
			"content-type": "application/json; charset=utf-8",
			"cache-control": "public, max-age=3600",
		},
	});
}

/**
 * Serves a mobile-friendly landing page that lets Android runners open the
 * installed StrideSync app or download the beta APK with their invite token.
 */
export function handleInstallLandingPage(request: Request): Response {
	const url = new URL(request.url);
	const rawToken = url.searchParams.get("token")?.trim() ?? "";
	const hasToken = rawToken.length > 0;
	const encodedToken = hasToken ? encodeURIComponent(rawToken) : "";
	const fallbackPath = hasToken ? `/install?token=${encodedToken}` : "/install";
	const fallbackUrl = encodeURIComponent(`${url.origin}${fallbackPath}`);
	const openIntentHref = `intent://open#Intent;scheme=stridesync;package=${ANDROID_APP_PACKAGE};S.browser_fallback_url=${fallbackUrl};end`;
	const downloadSection = hasToken
		? `<a class="btn btn-primary" href="/v1/download/apk?token=${escapeHtml(encodedToken)}" download="StrideSync-beta.apk">Download StrideSync Beta (.apk)</a>`
		: `<form class="token-form" method="GET" action="/v1/download/apk">
				<label class="field-label" for="token">Invite code to download APK</label>
				<div class="field-row">
					<input id="token" name="token" type="password" placeholder="Enter beta invite code" required autocomplete="off" />
					<button class="btn btn-primary" type="submit">Download APK</button>
				</div>
			</form>`;

	const html = `<!doctype html>
<html lang="en">
<head>
	<meta charset="utf-8" />
	<meta name="viewport" content="width=device-width, initial-scale=1" />
	<meta name="robots" content="noindex, nofollow" />
	<title>StrideSync Beta — Running Load &amp; Taper Coach</title>
	<style>
		:root { color-scheme: dark; }
		* { box-sizing: border-box; }
		body {
			margin: 0;
			min-height: 100vh;
			display: flex;
			align-items: center;
			justify-content: center;
			padding: 20px;
			background: #0E1116;
			color: #E6EDF3;
			font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
			line-height: 1.5;
		}
		.card {
			width: 100%;
			max-width: 440px;
			background: #161B22;
			border: 1px solid #30363D;
			border-radius: 16px;
			padding: 24px;
		}
		.badge {
			display: inline-block;
			font-size: 12px;
			font-weight: 600;
			letter-spacing: 0.04em;
			text-transform: uppercase;
			color: #38BDF8;
			background: rgba(56, 189, 248, 0.12);
			border: 1px solid rgba(56, 189, 248, 0.35);
			border-radius: 999px;
			padding: 4px 10px;
		}
		h1 { margin: 14px 0 6px; font-size: 24px; line-height: 1.25; }
		p { margin: 0 0 18px; color: #9BA6B2; font-size: 15px; }
		.actions { display: flex; flex-direction: column; gap: 12px; }
		.btn {
			display: inline-flex;
			align-items: center;
			justify-content: center;
			min-height: 48px;
			padding: 12px 16px;
			border-radius: 12px;
			font-size: 15px;
			font-weight: 600;
			text-decoration: none;
			border: 1px solid transparent;
			cursor: pointer;
		}
		.btn-primary { background: #38BDF8; color: #08121A; }
		.btn-secondary {
			background: #21262D;
			color: #E6EDF3;
			border-color: #30363D;
		}
		.token-form { display: flex; flex-direction: column; gap: 8px; }
		.field-label { font-size: 13px; color: #9BA6B2; }
		.field-row { display: flex; flex-direction: column; gap: 10px; }
		input[type="password"] {
			min-height: 48px;
			padding: 10px 14px;
			border-radius: 12px;
			border: 1px solid #30363D;
			background: #0E1116;
			color: #E6EDF3;
			font-size: 15px;
		}
		.steps {
			margin: 20px 0 0;
			padding: 16px 0 0 18px;
			border-top: 1px solid #30363D;
			color: #9BA6B2;
			font-size: 14px;
		}
		.steps li + li { margin-top: 6px; }
	</style>
</head>
<body>
	<main class="card">
		<span class="badge">Android Closed Beta</span>
		<h1>StrideSync</h1>
		<p>Dual-load training tracker, taper planner, and workout builder for runners.</p>
		<div class="actions">
			<a class="btn btn-secondary" href="${escapeHtml(openIntentHref)}">Open StrideSync App</a>
			${downloadSection}
		</div>
		<ol class="steps">
			<li>Already installed? Tap <strong>Open StrideSync App</strong>.</li>
			<li>New install: download the <code>.apk</code> file and open it from your notifications or Files app.</li>
			<li>Allow <strong>Install unknown apps</strong> once for your browser when Android prompts.</li>
		</ol>
	</main>
</body>
</html>`;

	return new Response(html, {
		status: 200,
		headers: {
			"content-type": "text/html; charset=utf-8",
			"cache-control": "private, no-store",
			"x-robots-tag": "noindex, nofollow",
		},
	});
}

function extractDownloadToken(request: Request): string {
	const url = new URL(request.url);
	const queryToken = url.searchParams.get("token")?.trim() ?? "";
	if (queryToken.length > 0) return queryToken;

	const authHeader = request.headers.get("authorization") ?? "";
	if (authHeader.toLowerCase().startsWith("bearer ")) {
		return authHeader.slice(7).trim();
	}
	return "";
}

/**
 * Serves the private beta APK stored in R2 after verifying a caller-supplied
 * token against its SHA-256 hash stored alongside the object in R2.
 * Prefers `releases/stridesync-beta.apk` and falls back to `releases/stridesync-debug.apk`.
 */
export async function handleApkDownload(request: Request, env: Cloudflare.Env): Promise<Response> {
	const method = request.method.toUpperCase();
	const token = extractDownloadToken(request);
	if (!token) {
		return method === "HEAD"
			? new Response(null, { status: 401 })
			: jsonResponse({ error: "MISSING_DOWNLOAD_TOKEN" }, 401);
	}

	let apkKey = APK_BETA_R2_OBJECT_KEY;
	let filename = "StrideSync-beta.apk";
	let hashObj = await env.FIT_BUCKET.get(APK_BETA_TOKEN_HASH_R2_KEY);
	if (!hashObj) {
		apkKey = APK_R2_OBJECT_KEY;
		filename = "StrideSync-debug.apk";
		hashObj = await env.FIT_BUCKET.get(APK_TOKEN_HASH_R2_KEY);
	}
	if (!hashObj) {
		return method === "HEAD"
			? new Response(null, { status: 404 })
			: jsonResponse({ error: "APK_NOT_PUBLISHED" }, 404);
	}

	const expectedHash = (await hashObj.text()).trim().toLowerCase();
	const actualHash = await sha256Hex(token);
	if (!/^[a-f0-9]{64}$/.test(expectedHash) || !constantTimeEqual(actualHash, expectedHash)) {
		return method === "HEAD"
			? new Response(null, { status: 403 })
			: jsonResponse({ error: "INVALID_DOWNLOAD_TOKEN" }, 403);
	}

	if (method === "HEAD") {
		const headObj = await env.FIT_BUCKET.head(apkKey);
		if (!headObj) {
			return new Response(null, { status: 404 });
		}
		return new Response(null, {
			status: 200,
			headers: {
				"content-type": "application/vnd.android.package-archive",
				"content-disposition": `attachment; filename="${filename}"`,
				"content-length": String(headObj.size),
				"cache-control": "private, no-store",
				"x-robots-tag": "noindex, nofollow",
			},
		});
	}

	const apkObj = await env.FIT_BUCKET.get(apkKey);
	if (!apkObj) {
		return jsonResponse({ error: "APK_NOT_PUBLISHED" }, 404);
	}

	return new Response(apkObj.body, {
		status: 200,
		headers: {
			"content-type": "application/vnd.android.package-archive",
			"content-disposition": `attachment; filename="${filename}"`,
			"content-length": String(apkObj.size),
			"cache-control": "private, no-store",
			"x-robots-tag": "noindex, nofollow",
		},
	});
}
