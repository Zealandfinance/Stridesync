# 04 — Garmin Sync, Security, Backup, `CoachNarrator` & Legal Draft

All portal-specific Garmin OAuth URLs, webhook signature headers, and numeric `workoutTargetTypeId` constants stay strictly **symbolic** until verified inside the approved Garmin Connect Starter Developer Portal.

## 4.1 Security Boundaries

- **Garmin OAuth tokens:** Stored encrypted **only** in Cloudflare D1 (`athlete_links`), never on Android.
- **App-to-Relay auth:** Worker mints 256-bit `relay_bearer_token`; D1 stores SHA-256 hash (`app_token_hash`).
- **On-device secrets:** `RelaySecretCipher` (`AndroidKeyStore` AES-256-GCM + AAD) seals only `athlete_key`, `relay_bearer_token`, and `last_consent_version` inside DataStore. Do NOT use deprecated `EncryptedSharedPreferences`. Set `android:allowBackup="false"` (and exclude `datastore/relay_secrets*` in backup XML).
- **Portable Room backup (`.ssbackup`):** Passphrase + `PBKDF2WithHmacSHA256` (310,000 iterations) -> AES-256-GCM, excluding OAuth/Keystore secrets.
- **Zero secrets in APK:** Never embed `client_secret`, Cloudflare tokens, or LLM keys in `BuildConfig` or Gradle.
- **Worker tooling:** Cloudflare `cf` CLI `1.0` (`cloudflare.config.ts`) is the recommended default (classic `wrangler.toml` / `wrangler.jsonc` remains compatible — stick to one config file in `worker/`).

## 4.2 Garmin OAuth 2.0 Flow (PKCE + Single-Use Handoff)

```text
Android (Custom Tab)             Cloudflare Worker                  Garmin Starter Portal
        |-- 1. POST /v1/auth/start ----->|                                    |
        |   { athlete_key, device_id }   |-- Mint PKCE verifier + challenge   |
        |<-- { authorize_url, state } ---|-- Sign HMAC state (10 min exp)     |
        |-- 2. Open authorize_url in Chrome Custom Tab ---------------------->|
        |                                |          User signs in & consents  |
        |<-- 3. App Link / [https://relay.example/v1/auth/callback](https://relay.example/v1/auth/callback) ------------|
        |                                |-- 4. Verify state HMAC + TTL       |
        |                                |-- 5. POST GARMIN_TOKEN_URL ------->|
        |                                |<-- access/refresh tokens + userId -|
        |                                |-- AES-GCM encrypt into D1          |
        |                                |-- Mint relay_bearer_token (hash D1)|
        |<-- 6. 302 stridesync://auth/done?code=<one_time_handoff_120s> ------|
        |-- 7. POST /v1/auth/claim ----->|                                    |
        |   { handoff_code, athlete_key }|                                    |
        |<-- { relay_bearer_token, garmin_connected: true } ------------------|
```

- On `invalid_grant` refresh failure: set `revoked_utc`, return `401 GARMIN_REAUTH_REQUIRED`.
- Env constants to populate from Starter Portal: `GARMIN_AUTH_URL`, `GARMIN_TOKEN_URL`, `GARMIN_USER_ID_URL`, `GARMIN_DEREGISTER_URL`, scopes, expiry windows, plus `oauth_version` check (confirm OAuth 2.0 PKCE vs legacy OAuth 1.0a).

## 4.3 `RelaySecretCipher` (`core-security`)

- Key alias: `stridesync_relay_token_key_v1`, `AES/GCM/NoPadding`, `256`-bit key, `TAG_BITS = 128`, `setRandomizedEncryptionRequired(true)`, `setUserAuthenticationRequired(false)` (allows background WorkManager pulls).
- Bind AAD to `"athlete_key|token_type"`.
- Catch `KeyPermanentlyInvalidatedException` / `AEADBadTagException`: wipe only the broken token blob (keep Room intact) and prompt 1-tap reconnect.

## 4.4 Cloudflare Worker Endpoint Matrix (`worker/`)

Batch D1 operations using `env.DB.batch([...])` (counts as 1 query toward D1 Free's 50-query/invocation cap).

| Method & Path | Auth | Purpose | Target |
|---|---|---|---|
| `POST /v1/auth/start` | Public (IP rate-limit) | Mint PKCE + HMAC `state` + `authorize_url` | `200 JSON` |
| `GET /v1/auth/callback` | Signed `state` HMAC | Exchange code, encrypt tokens in D1, issue `handoff_code` | `302` |
| `POST /v1/auth/claim` | `handoff_code` + `athlete_key` | Return `relay_bearer_token` once, store SHA-256 hash | `200 JSON` |
| `POST /v1/garmin/webhook/{feed}` | `verifyGarminIngress()` stub | Activity, `.FIT`, Wellness, HRV, Sleep, Deregister (5 MB body cap, SSRF host allowlist for R2 stream fetches, `INSERT OR IGNORE` idempotency, immediate `DEREGISTER` purge) | `200` ~2 s |
| `GET /v1/relay/events` | `Bearer <relay_bearer_token>` | Pull up to `50` unacked rows (`received_utc ASC`) | `200 JSON` |
| `GET /v1/relay/fit/{event_id}` | `Bearer <relay_bearer_token>` | Stream raw `.FIT` from R2 after ownership check | `200 octet-stream` |
| `POST /v1/relay/ack` | `Bearer <relay_bearer_token>` | Verify ownership, delete R2 blobs + D1 rows (max 100 IDs/batch) | `200 JSON` |
| `POST /v1/workouts/push` | `Bearer <relay_bearer_token>` | Idempotent push via `workout_push_log` | `200/202 JSON` |
| `DELETE /v1/workouts/{client_workout_id}` | `Bearer <relay_bearer_token>` | Delete pushed workout if supported | `200 JSON` |
| `POST /v1/narrate` | `Bearer <relay_bearer_token>` | Feature-flagged `CoachNarrator` proxy | `200 JSON` |
| `DELETE /v1/auth/disconnect` | `Bearer <relay_bearer_token>` | Call Garmin deregister + purge D1/R2 | `204` |

- **Daily Cron Trigger:** Purge `relay_events` + R2 objects older than **30 days** and `workout_push_log` older than **90 days**.

## 4.5 `GarminPortalConstants` & Portal Verification Checklist

Gate live pushes behind `portalConstantsVerified = false` until every `VERIFY_*` / `-1` constant is filled verbatim from the approved Garmin Starter Portal docs:

- `SPORT_RUNNING`, `STEP_WARMUP`, `STEP_INTERVAL`, `STEP_RECOVERY`, `STEP_COOLDOWN`, `STEP_REPEAT_GROUP` -> `"VERIFY_*"`
- `END_COND_TIME_ID`, `END_COND_DISTANCE_ID`, `END_COND_LAP_BUTTON_ID` -> `-1`
- `TARGET_NO_TARGET_ID`, `TARGET_HR_ZONE_ID`, `TARGET_HR_CUSTOM_RANGE_ID`, `TARGET_PACE_CUSTOM_ID` -> `-1`
- `MAX_TOTAL_STEPS = 50`, `MAX_REPEAT_DEPTH = 2` (verify portal caps)

**Portal Verification Checklist:**
- [ ] Authoritative numeric `workoutTargetTypeId` & `conditionTypeId` / `endConditionId` integers
- [ ] HR range units (raw bpm vs FIT-offset `+100`) & watch zone 1–5 matching
- [ ] Pace/speed units (`m/s` ascending slower->faster vs `s/km`)
- [ ] Separate `POST /workout` + `POST /schedule` sequence & delete/update endpoints
- [ ] Step count cap, repeat nesting cap, title UTF-8/emoji limit, notes sync
- [ ] MAF / run-walk ceiling mapping behaviour on target watches
- [ ] HTTP rate-limit headers, duplicate schedule behaviour, `4xx` error shapes
- [ ] Check whether Starter exposes any read endpoint for Race Calendar events (`GarminEventAdapter` stub)

## 4.6 Offline `.FIT` Workout Export Fallback (`com.garmin:fit` `21.223.0`)

- Message sequence: `FileIdMesg` (`File.WORKOUT`, `Manufacturer.DEVELOPMENT`, unique uint16 product, serial hash, timestamp) -> `WorkoutMesg` (`Sport.RUNNING`, `wktName.take(64)`, `numValidSteps`) -> flattened `WorkoutStepMesg` array (repeat children at `startIdx..endIdx`, followed immediately by `WktStepDuration.REPEAT_UNTIL_STEPS_CMPLTD`, `durationValue = startIdx.toLong()`, `targetValue = iterations.toLong()`).
- Check `com.garmin:fit` `21.223.0` Javadoc for custom HR encoding (classic FIT uses `1..100` for `%MaxHR` and `bpm + 100` above `100`, e.g., `158 bpm` -> `258`) and confirm on a physical watch via `\GARMIN\NewFiles`.
- Deliver via `FileProvider` + `Intent.ACTION_SEND` (`application/octet-stream`) + 3-line USB copy guide.

## 4.7 Encrypted Portable Room Backup (`.ssbackup` v1)

```text
[ 12 bytes ] Magic header: "STRIDESYNC\x01\x00"
[  4 bytes ] Manifest length (uint32 big-endian, <= 64 KB)
[  M bytes ] Manifest JSON (UTF-8, bound as AES-GCM AAD)
[  C bytes ] AES-256-GCM ciphertext of GZIP payload (last 16 B = GCM tag)
```

- **Manifest keys:** `formatVersion (1)`, `roomSchemaVersion`, `appVersionName`, `createdUtc`, `kdf ("PBKDF2-HMAC-SHA256")`, `iterations (310000)`, `saltBase64`, `ivBase64`, `activityCount`, `eventCount`, `plaintextSha256`.
- **Snapshot:** Consistent SQLite copy via `VACUUM INTO` (all 16 Room tables; zero OAuth/Keystore tokens).
- **Passphrase:** Minimum 10 characters; clear unrecoverable warning. Shred staging plaintext `.db` in `finally`.
- **Atomic Restore:** Check magic/version/schema -> derive key -> GCM+AAD decrypt -> SHA-256 check -> `PRAGMA integrity_check` -> close Room -> rename active DB to `.bak` -> move restored DB + clear `-wal`/`-shm` -> reopen -> delete `.bak` after first successful read -> prompt Garmin reconnect.

## 4.8 `CoachNarrator` Worker Proxy Contract (OFF by Default)

- Endpoint: `POST /v1/narrate` (`Authorization: Bearer <relay_bearer_token>`, `X-Consent-Version: 2026-12-v1`).
- Rate limit: atomic D1 `narrator_usage` cap **`5` calls / UTC day / athlete** (`429 RATE_LIMITED`).
- Strict JSON allowlist (reject unknown keys with `400`; reject email, URL, or lat/lon patterns): `flashcard_id`, `category`, `persona_track`, `method_id`, `severity`, `confidence`, `heat_confounder`, `metrics` (numeric map only), `recommended_action_code`. Zero names, titles, GPS, or raw `.FIT` fields.
- System rule: zero-training API provider contract, plain NZ English, headline <= 9 words, body <= 26 words, strict JSON `{"headline":"...","body":"..."}`.
- **Post-Response Numeric Faithfulness Verifier:** Extract signed numbers from `headline + " " + body`; accept only if matching an input value in `metrics` within `+/- 0.1` (or rounded integer when enabled; reject sign flips such as `+22.5` vs `-22.5`). Discard invalid text and return `{"status":"FALLBACK_DETERMINISTIC","reason":"UNVERIFIED_NUMBER"}`.
- Android timeout: `4 s`; any timeout/429/fallback/disabled flag shows deterministic template copy seamlessly.

## 4.9 Draft AI Transparency Statement & Privacy Policy (NZ Privacy Act 2020 + Garmin Clause 15.10)

> Working beta draft — fill in operator name, Privacy Officer email, Cloudflare processing region, and chosen LLM provider/country, and obtain NZ privacy lawyer review before external beta invites.

- **AI Transparency Statement (top of Privacy Policy + `PrivacyAndAiRoute`):** State plainly that zones, loads, tapers, and watch workouts are computed **deterministically on-device**. `CoachNarrator` AI wording is **optional and OFF by default**. When enabled, only stripped anonymised metric snapshots pass via the Cloudflare relay to *[LLM provider & region, zero-training terms]*; names, emails, Garmin IDs, titles, GPS routes, and `.FIT` files are never sent. Every AI card shows an `"AI Summary"` badge + `"Show deterministic text"` toggle + automatic numeric verification fallback.
- **Privacy Policy sections to display:** (1) Operator & local-first storage, (2) **IPP 3A indirect collection notice** (in force 1 May 2026) covering Garmin OAuth feeds vs direct user input, (3) Purposes (no ads/sale/brokers), (4) Transient Cloudflare D1/R2 relay (`ACK` delete, 30-day auto purge) & **IPP 12** offshore processor disclosure, (5) Not medical advice & LTHR individual error notice, (6) Keystore + `.ssbackup` security, (7) Disconnect Garmin (`DELETE /v1/auth/disconnect`) + 90-day `workout_push_log` expiry, (8) Access/correction rights & Office of the Privacy Commissioner (`privacy.org.nz`), (9) Beta status & independent Garmin trademark notice.