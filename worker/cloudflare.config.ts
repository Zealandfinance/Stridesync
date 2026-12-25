import { bindings, defineConfig, triggers } from "cf/config";
import * as entrypoint from "./src/index.ts" with { type: "cf-worker" };

export default defineConfig({
	worker: {
		name: "worker",
		compatibilityDate: "2026-12-17",
		entrypoint,
		observability: {
			enabled: true,
			logs: { enabled: true },
			traces: { enabled: true, headSamplingRate: 0.05 },
			issues: { enabled: true },
		},
		triggers: [triggers.scheduled({ schedule: "0 3 * * *" })],
		env: {
			DB: bindings.d1({ name: "stridesync-relay-db" }),
			FIT_BUCKET: bindings.r2({ name: "stridesync-fit-bucket" }),
			// Symbolic Garmin Starter Portal endpoints/IDs (docs/04_sync_security_legal.md)
			GARMIN_AUTH_URL: bindings.text("VERIFY_GARMIN_OAUTH_AUTHORIZE_URL"),
			GARMIN_TOKEN_URL: bindings.text("VERIFY_GARMIN_OAUTH_TOKEN_URL"),
			GARMIN_USER_ID_URL: bindings.text("VERIFY_GARMIN_USER_ID_URL"),
			GARMIN_DEREGISTER_URL: bindings.text("VERIFY_GARMIN_DEREGISTER_URL"),
			GARMIN_WORKOUT_UPLOAD_URL: bindings.text("VERIFY_GARMIN_WORKOUT_UPLOAD_URL"),
			GARMIN_WORKOUT_DELETE_URL: bindings.text("VERIFY_GARMIN_WORKOUT_DELETE_URL"),
			NARRATOR_ENABLED: bindings.text("false"),
			LLM_ENDPOINT_URL: bindings.text("VERIFY_LLM_ENDPOINT_URL"),
			LLM_MODEL_TAG: bindings.text("VERIFY_LLM_MODEL_TAG"),
			// Secrets configured via `npx wrangler secret put` / `cf secret put` / Cloudflare dashboard
			GARMIN_CLIENT_ID: bindings.secret(),
			GARMIN_CLIENT_SECRET: bindings.secret(),
			TOKEN_ENCRYPTION_KEY_B64: bindings.secret(),
			STATE_HMAC_SECRET: bindings.secret(),
			GARMIN_WEBHOOK_SECRET: bindings.secret(),
			LLM_API_KEY: bindings.secret(),
		},
	},
});
