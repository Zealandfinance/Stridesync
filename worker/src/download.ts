import { constantTimeEqual, sha256Hex } from "./crypto.ts";
import { jsonResponse } from "./types.ts";

export const APK_BETA_R2_OBJECT_KEY = "releases/stridesync-beta.apk";
export const APK_BETA_TOKEN_HASH_R2_KEY = "releases/stridesync-beta.apk.sha256";
export const APK_R2_OBJECT_KEY = "releases/stridesync-debug.apk";
export const APK_TOKEN_HASH_R2_KEY = "releases/stridesync-debug.apk.sha256";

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
