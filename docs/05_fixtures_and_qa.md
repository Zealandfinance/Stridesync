# 05 — Golden Unit-Test Fixtures (`F01–F15`) & End-to-End QA (`QA-1–QA-9`)

Place JVM unit tests under `engine/src/test/kotlin/nz/stridesync/engine/`. `./gradlew :engine:test` runs with zero emulator or Android dependencies.

## 5.1 Golden Unit-Test Suite Map

| Test Class | Covers | Tolerance |
|---|---|---|
| `HrZoneAndGuardrailTest` | `F01`: `%LTHR` Friel zones, `%MaxHR` fallback, `+5 bpm` spike guardrail | Exact int |
| `EngineLoadTrimpTest` | `F02`: Banister `hrTSS` (`60m @ LTHR = 100`), `b`, clamps, `w_engine` | `+/- 0.05` |
| `ChassisLoadTest` | `F03`: intensity exp `1.3`, surface/chassis weights, grade/speed clamps | `+/- 0.05` |
| `DualCtlAndMismatchTest` | `F04`: `42/7` vs `28/7` EMAs, `CTL < 15` gate, mismatch catch-all | `+/- 0.02` |
| `LoadFocusBurstOverrideTest` | `F05`: 28d sum invariant + `10 s` HR-lag burst override | `+/- 1e-6` |
| `EfficiencyAndDecouplingTest` | `F06`: `EF`, `Pa:HR`, warmup discard, `22.0 C` heat confounder | `+/- 0.02%` |
| `BiomechanicsMaskTest` | `F07`: `Q4 vs Q2` multi-signal gate, `BASIC_WRIST`, `-3.0%` mask | Exact flags |
| `TaperAndSchedulerTest` | `F08–F09`: A/B tapers, `TRAIN_THROUGH` clamp, 12d collisions | `+/- 0.005` |
| `GarminAndFitMapperTest` | `F10–F11`: `resolveHrBoundsBpm`, repeat flattening, DST, dedupe | Exact structs |
| `NarratorVerifierTest` | `F12`: numeric faithfulness verifier, sign-flip rejection | Exact enum |
| `FitnessTestsAndPbGateTest` | `F13–F15`: Bronco, Cooper/2.4k/Magic Mile, PB candidate & partial dates | `+/- 0.02` |

## 5.2 Golden Fixtures (`F01`–`F15`)

### `F01` — HR Zone Anchors & Spike Guardrail
- `(lthr=170, max=190, fitMax=190)` -> active `190`, pending `null`, `LTHR_FRIEL`.
- `(lthr=0, max=190, fitMax=null)` -> active `190`, pending `null`, `MAX_HR_PCT`.
- `(lthr=162, max=178, fitMax=183)` -> active `183`, pending `null` (`+5` boundary OK).
- `(lthr=162, max=178, fitMax=186)` -> active `178`, pending `186` (`+8` spike blocked).
- `(lthr=null, max=null, fitMax=0)` -> active `null`, pending `null`, `PROMPT_MANUAL`.

### `F02` — Engine Load (`RHR=50, LTHR=170, MaxHR=190`)
- `at_lthr_male` (`60m, 170 bpm, b=1.92, w=1.00`) -> **`100.00`**
- `at_lthr_female` (`60m, 170 bpm, b=1.67, w=1.00`) -> **`100.00`**
- `easy_z2_male` (`60m, 140 bpm, b=1.92, w=1.00`) -> **`49.70`**
- `easy_z2_female` (`60m, 140 bpm, b=1.67, w=1.00`) -> **`52.44`**
- `hard_30m_male` (`30m, 182 bpm, b=1.92, w=1.00`) -> **`64.84`**
- `cycling_60m_z2` (`60m, 140 bpm, b=1.92, w=0.90`) -> **`44.73`**
- `hr_clamp_high` (`10m, 205 bpm`, `h` clamped `1.05`, `b=1.92, w=1.00`) -> **`29.57`**
- `hr_floor_zero` (`20m, 45 bpm`, `h` clamped `0.0`) -> **`0.00`**

### `F03` — Chassis Load (`scale = 0.8333`)
- `flat_easy_road` (`60m, ROAD 1.00/1.00, v=1.00, 0/0m`) -> **`50.00`**
- `hilly_trail_race` (`60m, TRAIL 1.15/1.08, v=1.20 [f_int=1.2675], gain=333m / loss=600m [f_grade=1.2600]`) -> **`99.17`**
- `grade_clamp_cap` (`60m, TRAIL 1.15/1.08, v=1.00, 1000/1500m -> f_grade=1.45`) -> **`90.04`**
- `speed_clamp_high` (`10m, TRACK 0.90/0.95, v=1.75 -> f_int=1.85, 0/0m`) -> **`13.18`**
- `speed_clamp_low` (`30m, ROAD 1.00/1.00, v=0.70 -> f_int=0.75, 0/0m`) -> **`18.75`**
- `cycling_steady` (`60m, CYCLING 0.30/1.00, v=1.00, 0/0m`) -> **`15.00`**
- `swim_zero` (`45m, SWIM 0.00/1.00`) -> **`0.00`**

### `F04` — Dual CTL/ATL/TSB, ACWR Gate & Mismatch Classifier
- Yesterday `Eng(40,40), Cha(40,40)`; today `engLoad=82, chaLoad=96`:
    - Engine: `tsb_entering=0.00, ctl=41.00, atl=46.00, tsb_eod=-5.00, acwr=1.12`.
    - Chassis: `tsb_entering=0.00, ctl=42.00, atl=48.00, tsb_eod=-6.00, acwr=1.14`.
- ACWR gate: `ctl=14.99, atl=35.0` -> `null`; `ctl=15.00, atl=35.0` -> `2.33`.
- Mismatch cases:
    - `(Eng +4.2, Cha -22.5, acwrC 1.25, jump7d 4.0)` -> `CHASSIS_BOTTLENECK`
    - `(Eng +1.0, Cha -14.0, acwrC 1.35, jump7d 3.0)` -> `CHASSIS_BOTTLENECK`
    - `(Eng -21.0, Cha -8.0, hrvLowDays 0)` -> `ENGINE_BOTTLENECK`
    - `(Eng +2.0, Cha -4.0, hrvLowDays 2)` -> `ENGINE_BOTTLENECK`
    - `(Eng -26.0, Cha -25.0)` -> `BOTH_OVERREACHED`
    - `(Eng -26.0, Cha -24.0)` -> `BOTH_OVERREACHED` *(catch-all rule)*

### `F05` — Load Focus & HR-Lag Burst Override
- `lthr=170, thresholdSpeed=4.1667 m/s`, `120%` burst trigger = `5.00 m/s`.
- `9 s` at `5.05 m/s` (`HR=142 bpm`) -> `low_aer_load` (below 10 s gate).
- `15 s` at `5.05 m/s` (`HR=142 bpm`) -> `anaer_load`, `burstOverrideSeconds += 15`.
- Sum invariant: `abs((low + high + anaer) - engineLoadRaw) <= 1e-6`.

### `F06` — Efficiency Factor & Decoupling
- `duration_active_s = 1499` -> `isSteadyState = false, decouplingPct = null`.
- `H1(200.0, 140.0) -> EF 1.4286`, `H2(190.0, 143.5) -> EF 1.3240` -> **`7.32%`** (`MODERATE_DRIFT`).
- `EF 1.500 -> 1.425` = **`5.00%`** (`STRONG_DURABILITY`); `EF 1.500 -> 1.365` = **`9.00%`** (`HIGH_DRIFT`).
- Heat boundary: `21.9 C -> false`; `22.0 C -> true`; `null -> false, tempAvailable = false`.

### `F07` — Biomechanics (`Q4 vs Q2`) & Downhill Mask
- `FULL_DYNAMICS` (3 signals: HR `+4.2`, Cadence `-4.0%`, GCT `+6.0%`, VO `+3.0%`, grade `-0.8%`) -> `true, FULL_DYNAMICS`.
- `BASIC_WRIST` (GCT/VO null; HR `+4.5`, Cadence `-3.6%`) -> `true, BASIC_WRIST`.
- Single signal (Cadence `-4.0%` only) -> `false`.
- Downhill: `Q4 grade -3.1%` -> `false, DOWNHILL_Q4`; `Q4 grade -3.0%` -> evaluated normally.

### `F08` — Taper Curve & `TRAIN_THROUGH` Clamp
- Track B `PRIMARY_A` (`14 d`, `0.75->0.30, k=1.6`): `dayIdx=0 -> 0.7500`, `dayIdx=6 -> 0.4671`, `dayIdx=12 -> 0.3074`, `dayIdx=13 -> SHAKEOUT_20_30M`.
- Track A `PRIMARY_A` (`10 d`, `0.85->0.40, k=1.6`): `dayIdx=0 -> 0.8500`, `dayIdx=5 -> 0.5229`.
- `MINI_TAPER` (`7 d`, linear `0.85->0.60`): `dayIdx=3 -> 0.7250`.
- `TRAIN_THROUGH` (`base=60.0, mult=1.12`): `(no bottleneck, jump 4.5) -> 67.20`; `(bottleneck true, jump 4.5) -> 60.00`; `(no bottleneck, jump 7.4) -> 60.00`.

### `F09` — Back-Anchoring & Collision Detector
- 12-day cycle + `PRIMARY_A` HM `2027-03-21` (`14 d` taper): `TAPER = 2027-03-07..2027-03-20`; hard slot on `2027-03-19` (`T-2`) trimmed/moved out.
- Two `PRIMARY_A` `63 d` apart -> `CONFLICT_DOUBLE_A_PEAK`.
- `SECONDARY_B TRAIN_THROUGH` `12 d` before A-HM -> `CONFLICT_B_INSIDE_A_TAPER`.
- `SECONDARY_B TRAIN_THROUGH` Marathon -> `WARN_MARATHON_TRAIN_THROUGH`.
- Two `SECONDARY_B` `11 d` apart -> `MERGE_RECOVERY_DROP_BIG_WEEK`.
- Trail `10 km` (`600 m` climb) adds `+2..+4` taper/recovery days above road.

### `F10` — `WorkoutPayloadMapper` & `.FIT` Repeat Flattening
- `resolveHrBoundsBpm(93, 98, "HR_LTHR_PCT", 170, 190)` -> `(158, 167)`.
- `(80, 80, "HR_LTHR_PCT", 150, 190)` -> `(120, 122)` (min 2 bpm spread).
- `(30, 35, "HR_LTHR_PCT", 150, 190)` -> `(60, 62)` (60 bpm floor).
- `(65, 75, "HR_MAX_PCT", null, 190)` -> `(124, 143)`.
- Repeat flatten (`3x8m / 2m` + WU/CD): 5 rows (`[0] WU 600s`, `[1] INT 480s`, `[2] REC 120s`, `[3] REPEAT_UNTIL_STEPS_CMPLTD durationValue=1L targetValue=3L`, `[4] CD 480s`).

### `F11` — DST / Midnight Boundary & Deduplication
- `1766422800` (`2026-12-22T17:00:00Z`), offset `+780` (`NZDT +13:00`) -> `local_date = "2026-12-23"`.
- `WEBHOOK_JSON` (`prio 3`, `10020 m`, `"Morning Tempo"`) + `MANUAL_FIT_FULL` (`prio 1`, `+12 s` start, `1.2%` dur, `10000 m`) -> 1 canonical row keeping `prio 1` streams + filling nullable `garmin_activity_id`.
- Same day/sport with `45 s` start diff -> 2 separate rows.

### `F12` — `CoachNarrator` Numeric Verifier
Inputs: `{ engine_tsb_entering: 4.2, chassis_tsb_entering: -22.5, chassis_ctl_7d_delta: 6.4, days_to_next_event: 44 }`.
- `"Engine +4.2, Chassis -22.5 after +6.4 jump; 44 days out."` -> `ACCEPT`
- `"Engine +4, Chassis -23; swap to easy bike."` -> `ACCEPT` (rounded)
- `"Chassis dropped to -30.0 — take 3 rest days."` -> `FALLBACK_DETERMINISTIC` (`UNVERIFIED_NUMBER`)
- `"Chassis sits at +22.5 today — push hard."` -> `FALLBACK_DETERMINISTIC` (sign flip caught)

### `F13` — Bronco Calculator & Noise Gate (Step 2.8)
- `finishTimeS = 300.0` (`5:00`, `1,200 m`, `20.3 s` turns) -> `turnAdjustedSpeed = 1200.0 / 279.7 =` **`4.2903 m/s`** (`3:53/km`).
- Prior `300.0 s`, new `294.0 s` (`-2.0%`) -> `noiseFlag = 1`.
- Prior `300.0 s`, new `291.0 s` (`-3.0%`) -> `noiseFlag = 0`.

### `F14` — Cooper, 2.4 km & Magic Mile (Step 2.8)
- Cooper `2,400 m` -> `(2400 - 504.9) / 44.73 =` **`42.37 ml/kg/min`**.
- `2.4 km` in `10:00` -> `(483 / 10.0) + 3.5 =` **`51.80 ml/kg/min`**.
- Magic Mile `420 s` (`7:00/mi`): `5k = 453 s/mi` (`4:41/km`), `10k = 483 s/mi` (`5:00/km`), `HM = 504 s/mi` (`5:13/km`), `Marathon = 546 s/mi` (`5:39/km`).

### `F15` — PB Candidate Gate & Partial Dates (Step 2.8)
- Incoming `5 km = 1140 s` beating confirmed `1185 s` -> inserts `status = 'CANDIDATE'` (leaves `CONFIRMED` untouched).
- Incoming `400 m < 45 s` spike -> `is_gps_suspect = 1`.
- Manual PB `date_precision = 'YEAR', date_label = '2019'` -> displays `"2019"`, excluded from `"Last 12 mo Best"`.

## 5.3 End-to-End QA Runner Scenarios (`QA-1`–`QA-9`)

| # | Scenario | Key Check / Pass Criteria |
|---|---|---|
| `QA-1` | Onboarding 120-file `.zip` backfill + webhook dedupe | Resumes cleanly, zero ANR/OOM, 120 canonical rows (not 121), ACK after Room commit, `HIGH` confidence. |
| `QA-2` | Engine `+4.2` / Chassis `-22.5` mismatch (Track A & B) | Track A plain call (no CTL jargon); Track B pills + amber shading; `Pivot Today` + `Undo` work; Chart 1 keeps scroll. |
| `QA-3` | Steady run heat confounder (`14 C`, `24.5 C`, `null`) | `24.5 C` hollow amber dot + `🌡` pill; `Exclude Heat` hides without delete; `null` temp shows fallback note. |
| `QA-4` | `FULL_DYNAMICS`, `BASIC_WRIST`, `-3.5%` Q4 downhill | Merged GCT/VO column for wrist-only; grey hatch `"Q4 downhill — skipped"` does not hold long run flat. |
| `QA-5` | 12-day rolling cycle + B-inside-A-taper collision | Blocks silent save; renders hatched `B_BIG_WEEK` clamped `1.00x` on bottleneck; `T-1` always shakeout. |
| `QA-6` | `.ssbackup` export, wrong passphrase, tamper, restore | Wrong passphrase & 1-byte manifest flip leave DB intact; fresh restore keeps all 16 tables minus OAuth token. |
| `QA-7` | `CoachNarrator` OFF default, hallucination, 429, timeout | Zero calls when OFF; `-30.0` discarded; 6th call/day + `5 s` hang fall back cleanly within `4 s`; zero PII sent. |
| `QA-8` | NZDT `06:00` + `15 s` burst + `+8 bpm` Max HR + `.FIT` watch export | Logs NZDT date (not UTC yesterday); burst hits `anaer_load`; spike banner prompts; `.fit` loads on real watch with 3x repeat + raw bpm. |
| `QA-9` | Bronco `5:22` timer + `CHASSIS_BOTTLENECK` + fake `2:15` `1 km` PB | Screen stays awake; 15 taps compute `3.977 m/s` turn-adjusted speed + fade card; warns during bottleneck (suggests MAF); GPS teleport quarantined in `CANDIDATE` (`is_gps_suspect = 1`). |

## 5.4 Beta Release Gate

Do not invite external beta testers until: all `F01–F15` JVM suites pass, `QA-1`–`QA-9` pass on at least one physical Android phone + physical Garmin watch, the **Garmin Starter Portal Checklist** (`04_sync_security_legal.md`) is signed off, and an NZ privacy lawyer clears the Privacy Policy + AI Transparency Statement.