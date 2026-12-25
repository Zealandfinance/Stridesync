# StrideSync — Beta Release Checklist (Human-Gated Items)

Generated after full automated audit across `:engine`, `:core-database`, `:core-security`, `:app`, and `worker/`. All automated unit tests, TypeScript/Vitest checks, Debug APK, and R8 Release-shrunk APK builds pass cleanly; the items below require external credentials, hardware, or legal review before public/closed-beta rollout.

---

## 1. Garmin Starter Developer Portal Symbolic Constants

All portal-specific IDs, URLs, and header names are intentionally symbolic (`VERIFY_*` / `-1`) and gated by [`GarminPortalConstants.isPortalVerified()`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/engine/src/main/kotlin/nz/stridesync/engine/garmin/GarminPortalConstants.kt), [`GarminOAuthCoordinator`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/app/src/main/java/nz/stridesync/sync/GarminOAuthCoordinator.kt), [`WorkoutPushCoordinator`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/app/src/main/java/nz/stridesync/sync/WorkoutPushCoordinator.kt), [`GarminEventAdapter`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/engine/src/main/kotlin/nz/stridesync/engine/garmin/GarminEventAdapter.kt), and [`worker/cloudflare.config.ts`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/worker/cloudflare.config.ts).

Update after Starter Developer Portal approval (`docs/04_sync_security_legal.md`):

- [ ] **App [`GarminPortalConstants`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/engine/src/main/kotlin/nz/stridesync/engine/garmin/GarminPortalConstants.kt):**
  - [ ] `OAUTH_AUTHORIZE_URL` (replace `"VERIFY_GARMIN_OAUTH_AUTHORIZE_URL"`)
  - [ ] `OAUTH_TOKEN_URL` (replace `"VERIFY_GARMIN_OAUTH_TOKEN_URL"`)
  - [ ] `WORKOUT_UPLOAD_ENDPOINT` (replace `"VERIFY_GARMIN_WORKOUT_UPLOAD_ENDPOINT"`)
  - [ ] `WEBHOOK_SIGNATURE_HEADER` (replace `"VERIFY_GARMIN_WEBHOOK_SIGNATURE_HEADER"`)
  - [ ] `WORKOUT_TARGET_TYPE_HR_CUSTOM_RANGE_ID` (replace `-1`)
  - [ ] `WORKOUT_TARGET_TYPE_SPEED_CUSTOM_RANGE_ID` (replace `-1`)
  - [ ] `WORKOUT_TARGET_TYPE_OPEN_ID` (replace `-1`)
  - [ ] `END_CONDITION_TIME_S_ID` (replace `-1`)
  - [ ] `END_CONDITION_DISTANCE_M_ID` (replace `-1`)
  - [ ] `END_CONDITION_LAP_BUTTON_ID` (replace `-1`)
- [ ] **Worker [`worker/src/webhook.ts`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/worker/src/webhook.ts):**
  - [ ] Replace `VERIFY_GARMIN_WEBHOOK_SIGNATURE_HEADER` in `verifyGarminIngress()` with exact portal webhook HMAC signature header & scheme.
- [ ] **Starter Portal Capabilities Verification:**
  - [ ] Confirm PKCE OAuth 2.0 scope parameters, redirect URI (`stridesync://auth/done` relay callback), and token refresh rotation rules.
  - [ ] Confirm Training API step schema caps (`MAX_TOTAL_STEPS`, repeat depth, target value encoding) match [`WorkoutPayloadMapper`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/engine/src/main/kotlin/nz/stridesync/engine/garmin/WorkoutPayloadMapper.kt).
  - [ ] Confirm whether Starter exposes a read endpoint for Race Calendar events before wiring [`PortalPendingGarminEventAdapter`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/engine/src/main/kotlin/nz/stridesync/engine/garmin/GarminEventAdapter.kt).

---

## 2. Live Cloudflare Worker Secrets, Bindings & Deployment (`cf`)

Never commit live secrets into APK sources, Gradle files, or [`worker/cloudflare.config.ts`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/worker/cloudflare.config.ts). Provision and deploy from `worker/` using the `cf` CLI (`npm run deploy` -> `cf deploy`):

- [ ] **Provision D1 & R2 resources referenced in [`worker/cloudflare.config.ts`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/worker/cloudflare.config.ts):**
  - [ ] Create D1 database `stridesync-relay-db` (`DB` binding) and apply [`worker/migrations/0001_init.sql`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/worker/migrations/0001_init.sql).
  - [ ] Create R2 bucket `stridesync-fit-bucket` (`FIT_BUCKET` binding) with SSRF allowlist domains verified.
- [ ] **Populate non-secret Worker text bindings in Cloudflare / [`worker/cloudflare.config.ts`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/worker/cloudflare.config.ts):**
  - [ ] `GARMIN_CLIENT_ID`
  - [ ] `GARMIN_AUTH_URL`
  - [ ] `GARMIN_TOKEN_URL`
  - [ ] `GARMIN_USER_ID_URL`
  - [ ] `GARMIN_DEREGISTER_URL`
  - [ ] `GARMIN_WORKOUT_UPLOAD_URL`
  - [ ] `GARMIN_WORKOUT_DELETE_URL`
  - [ ] `LLM_ENDPOINT_URL` & `LLM_MODEL_TAG` (optional; `NARRATOR_ENABLED` stays `"false"` until audited)
- [ ] **Set Worker encrypted secrets via Cloudflare (`cf` / dashboard — never committed):**
  - [ ] `GARMIN_CLIENT_SECRET`
  - [ ] `TOKEN_ENCRYPTION_KEY_B64` (32-byte base64 AES-256 key for D1 OAuth token encryption)
  - [ ] `STATE_HMAC_SECRET`
  - [ ] `GARMIN_WEBHOOK_SECRET`
  - [ ] `LLM_API_KEY` (only if `NARRATOR_ENABLED="true"` in beta)
- [ ] **Wire Android Relay Base URL:**
  - [ ] Update [`RelayApiClient.DEFAULT_SYMBOLIC_BASE_URL`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/app/src/main/java/nz/stridesync/sync/RelayApiClient.kt) (`"https://VERIFY_STRIDESYNC_RELAY_ORIGIN"`) to the deployed HTTPS Worker origin.
- [ ] **Smoke-test live endpoints in sandbox/staging:**
  - [ ] `GET /health`
  - [ ] `POST /v1/auth/start` -> Garmin Custom Tab -> `GET /v1/auth/callback` -> `POST /v1/auth/claim`
  - [ ] Webhook `.FIT` ingress -> `GET /v1/relay/events` -> `GET /v1/relay/fit/{event_id}` -> `POST /v1/relay/ack` -> R2 deletion
  - [ ] `DELETE /v1/auth/disconnect` and 30-day scheduled cron purge (`src/cron.ts`)
  - [ ] Verify `< 50` D1 queries per Worker invocation in Cloudflare analytics.

---

## 3. Physical Garmin Watch Offline `.FIT` Workout Check

Unit tests verify `.FIT` decoding back via `com.garmin:fit` `21.223.0` (`FitDecoder`), raw BPM `+100` offset, and `REPEAT_UNTIL_STEPS_CMPLT` back-references ([`WorkoutExportAndPushTest`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/app/src/test/java/nz/stridesync/WorkoutExportAndPushTest.kt) and [`BetaQaAuditHarnessRobolectricTest`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/app/src/test/java/nz/stridesync/BetaQaAuditHarnessRobolectricTest.kt)), while hardware watch import requires manual check:

- [ ] Export `lthrCruiseIntervals3x8m` (or structured workout via [`FitWorkoutExporter`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/app/src/main/java/nz/stridesync/fit/FitWorkoutExporter.kt) share sheet) as `.fit`.
- [ ] Copy `.fit` over USB/MTP into physical watch directory `\GARMIN\NewFiles\`.
- [ ] Disconnect watch, open **Training -> Workouts** on watch, and confirm:
  - [ ] Workout name, Warmup, `3x` Repeat block (Active + Recovery), and Cooldown appear intact.
  - [ ] Custom HR BPM target zone bounds (encoded as `bpm + 100`) match expected BPM values on watch without off-by-100 `%Max` misinterpretation.
  - [ ] Run at least one lap transition to verify step advancement and audio/vibration alerts.

---

## 4. Legal, Privacy & Release Signing Sign-Off (NZ Privacy Act 2020 + Garmin Clause 15.10)

- [ ] **Legal review of [`docs/04_sync_security_legal.md`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/docs/04_sync_security_legal.md) §4.9 and in-app [`ProfileScreens`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/app/src/main/java/nz/stridesync/ui/profile/ProfileScreens.kt) Privacy & AI copy:**
  - [ ] Populate legal operator name, registered Privacy Officer contact email, Cloudflare processing region disclosure, and D1/R2 retention schedule (max 30 days relay / revoked purge).
  - [ ] Sign off on NZ Privacy Act 2020 compliance (including IPP 3A indirect collection transparency, right to access/correct/export `.ssbackup`, and disconnect/deletion flow) and Garmin API Agreement Clause 15.10 AI non-training/non-disclosure requirements.
  - [ ] Verify AI Transparency Statement wording matches actual [`RelayCoachNarrator`](file:///C:/Users/rober/AndroidStudioProjects/Stridesync/app/src/main/java/nz/stridesync/sync/RelayCoachNarrator.kt) behavior (OFF by default, anonymised numeric metrics only, 5/day Worker limit, numeric faithfulness gate).
- [ ] **Release Signing & Play / Internal Testing Track:**
  - [ ] Configure release signing keystore outside VCS (never commit keystore passwords in Gradle files) and produce signed `.aab` / `.apk`.
  - [ ] Verify release-shrunk build on a physical Android device (API 26+ and API 36) with `TalkBack` enabled across Today, Insights (all 4 charts), Plan Macro Timeline, Baseline Tests & PBs (`TestRunnerScreen`), and Profile/Backup screens.
