import { cloudflareTest } from "@cloudflare/vitest-plugin";
import { defineConfig } from "vite-plus";

export default defineConfig({
	plugins: [
		cloudflareTest({
			config: true,
			miniflare: {
				bindings: {
					GARMIN_CLIENT_ID: "VERIFY_GARMIN_CLIENT_ID",
					TOKEN_ENCRYPTION_KEY_B64: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
					STATE_HMAC_SECRET: "test-state-hmac-secret-32-bytes-minimum",
					GARMIN_CLIENT_SECRET: "test-garmin-client-secret",
					GARMIN_WEBHOOK_SECRET: "VERIFY_TEST_UNSET",
					LLM_API_KEY: "test-llm-key",
				},
			},
		}),
	],
});
