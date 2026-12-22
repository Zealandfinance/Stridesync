# AGENTS.md — StrideSync Architecture & Coding Rules

## Project Identity & Toolchain
- App name: **StrideSync** (`nz.stridesync.*`), Android small-beta (up to ~1,000 runners).
- IDE baseline: Android Studio Rabbit 3 (2026.2.3 Patch 1), AGP 9.5.0, Kotlin + Jetpack Compose, Material3 1.5.0.
- Charting: **Vico 3.4.0** + Compose Canvas. Do NOT substitute MPAndroidChart or WebView charts.
- FIT parsing/export: **`com.garmin:fit` 21.223.0** via Maven Central (do NOT vendor legacy zip jars).
- SDK targets: `minSdk = 26`, `targetSdk = 36`. Default units: `METRIC` (`km`, `min/km`, `m`), toggleable to `IMPERIAL`.
- Backend relay: Cloudflare Workers (TypeScript) + **D1** + **R2** under `worker/`. Do NOT use Cloudflare Queues (24 h Free-tier message expiry risks losing push-only Starter data).

## Module Boundary Rules
- `:engine` MUST remain **pure Kotlin JVM** with zero `android.*`, Room, Retrofit, or Compose imports. All math, routing, tapering, test scoring, workout mapping, and verifier logic live in `:engine` and must pass `./gradlew :engine:test` before UI work merges.
- `:core-database` owns Room entities, DAOs, `GZIP_COL_F32_V1` stream compression, and passphrase-encrypted `.ssbackup` export/restore. Never store 1 Hz streams as individual SQLite rows.
- `:core-security` owns `AndroidKeyStore` AES-256-GCM sealing (`RelaySecretCipher`) for `athlete_key` and `relay_bearer_token` only. Do NOT use deprecated `EncryptedSharedPreferences`.
- `:app` consumes flows from ViewModels and never calls Room, crypto, or HTTP directly inside Composables.

## Non-Negotiable Technical & Safety Invariants
1. **No invented Garmin IDs or URLs:** Leave `GarminPortalConstants` (`workoutTargetTypeId`, `endConditionId`, OAuth endpoints, webhook verification headers) strictly symbolic (`VERIFY_*` / `-1`) with TODO comments pointing to `docs/04_sync_security_legal.md` until the developer fills them in from the approved Starter Developer Portal.
2. **Zero secrets in APK:** Never hard-code Garmin `client_secret`, Cloudflare tokens, or LLM API keys in `BuildConfig`, Gradle files, or Kotlin sources. Never store Garmin OAuth tokens on-device; store them encrypted in D1 only.
3. **Backup separation:** Set `android:allowBackup="false"` (or exclude `datastore/relay_secrets*`). Portable `.ssbackup` files use `PBKDF2WithHmacSHA256` (310,000 iterations) + AES-256-GCM with manifest AAD, explicitly excluding OAuth/Keystore secrets.
4. **D1 Free-tier limits:** Keep every Worker invocation under **50 D1 queries** using `env.DB.batch([...])`. Store raw `.FIT` blobs in R2, never D1. Delete `relay_events` and R2 blobs only after authenticated `POST /v1/relay/ack` (plus 30-day cron purge).
5. **Local date anchoring:** Always derive `local_date` from `start_epoch_utc + utc_offset_minutes` so early NZDT/NZST runs never land on yesterday's UTC slot.
6. **Math invariants:**
    - Normalise `engine_load_raw` so 60 min continuous at LTHR = `100.0` (do NOT overwrite raw load with HRV). Apply readiness factor `[0.90, 1.15]` solely to `engine_atl_eff`.
    - Keep `low_aer_load + high_aer_load + anaer_load == engine_load_raw` (tolerance `1e-6`).
    - Suppress `ACWR` whenever `CTL < 15.0`.
    - Apply `F04` catch-all: when both TSBs are `< -10` and either is `<= -20`, classify as `BOTH_OVERREACHED`.
    - `CoachNarrator` is **OFF by default**, receives only anonymised numeric snapshots (zero PII/GPS/names/titles), times out at `<= 4 s`, and discards outputs failing the numeric faithfulness check (`UNVERIFIED_NUMBER`).
7. **Deterministic PBs & HR thresholds:** Never silently overwrite confirmed `personal_records` (`CONFIRMED`); always stage detected runs as `CANDIDATE`. Never silently overwrite `max_hr_bpm` when an incoming `.FIT` jumps by more than `+5 bpm` (`pending_max_hr_bpm`).
8. **AI transparency & tone:** Copy uses plain, grounded New Zealand/international English—zero hype, no medical diagnoses. Every AI-worded flashcard carries an `"AI Summary"` badge + `"Show deterministic text"` toggle.

## UI & Accessibility Rules
- Dark-mode default (`#0E1116`), high-contrast Daylight Light theme toggle, WCAG AA (`>= 4.5:1` body text, `>= 3.0:1` strokes).
- Never convey status by colour alone; pair solid/dashed/dotted strokes, icons, hatch patterns, and signed text deltas.
- Apply `fontFeatureSettings = "tnum"` on all numeric KPIs, paces, bpm, and countdowns.
- Minimum touch target `48 x 48 dp`; never fix card heights (`heightIn(min = 148.dp)`); support `100–200%` font scaling and `TalkBack` chart summaries.
- Check `ValueAnimator.areAnimatorsEnabled()` / reduce-motion preference before flipping flashcards.
- Vico 3.4.0 charts inside `LazyColumn` default to tap-to-inspect with explicit `chartAreaHeight`, visible-x-range preservation keyed by `local_date`, and a `Lock/Pan` toggle plus `Expand` fullscreen route.

## Build & Verification Protocol (Before Finishing Any Milestone)
1. Read only the relevant file(s) under `docs/` cited in the milestone prompt.
2. Make minimal, scoped edits. Do not rewrite untouched modules.
3. Run `./gradlew :engine:test` (whenever `:engine` changes) and `./gradlew assembleDebug` (plus `npx tsc --noEmit` inside `worker/` when touching the Worker). Fix compiler or test failures before replying.
4. For UI milestones, launch the emulator, inspect screenshots in both Dark and Light themes at default and large font scales, check Logcat for crashes/ANRs, and report any unverified hardware-only items (physical Garmin watch, Starter Portal schemas, LLM API keys) explicitly.