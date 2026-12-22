# 02 — Pure-Kotlin Math Engine, Coaching Router, Tapering & Fitness Tests

All logic in this file lives inside `:engine` (pure Kotlin JVM — zero `android.*`, Room, Retrofit, or Compose imports).

## 2.1 HR Zone Anchor Resolution & Max HR Spike Guardrail (`engine/hr/`)

- **Priority 1:** `lthr_bpm` valid (`120..210` bpm and strictly `< max_hr_bpm`). Use **Friel 5-Zone `%LTHR`**:
    - Z1 Recovery: `< 85% LTHR`
    - Z2 Aerobic Base: `85% – 89% LTHR`
    - Z3 Tempo / Steady: `90% – 94% LTHR`
    - Z4 Threshold (LT2): `95% – 99% LTHR`
    - Z5 VO2 / Anaerobic: `>= 100% LTHR` (`Z5a`: `100–102%`, `Z5b`: `103–105%`, `Z5c`: `> 105%`)
- **Priority 2 (blank/0 LTHR):** Derive from `%HRR` (Karvonen) if `resting_hr_baseline` exists, else `%MaxHR` (`Z1: <65%`, `Z2: 65–75%`, `Z3: 76–82%`, `Z4: 83–89%`, `Z5: >=90%`). Prompt once for manual bpm if *both* return `0`/null.
- **Max HR Spike Guardrail:** If incoming `.FIT` `zones_target.max_heart_rate > stored_max_hr + 5`, keep `stored_max_hr` active, write `pending_max_hr_bpm`, and show a one-tap Keep/Accept banner.

## 2.2 Engine Load (`engine_load_raw` — Stream-First `hrTSS`)

Normalise Banister exponential TRIMP so **60 min continuous at LTHR = exactly `100.0`**:

- `h(t) = clamp((HR(t) - RHR) / (HR_max - RHR), 0.0, 1.05)`
- `TRIMP_session = sum_t [ (delta_t / 60) * h(t) * 0.64 * exp(b * h(t)) ]`
- `h_LT = (LTHR - RHR) / (HR_max - RHR)`
- `TRIMP_60@LT = 60 * h_LT * 0.64 * exp(b * h_LT)`
- `engine_load_raw = (TRIMP_session / TRIMP_60@LT) * 100.0 * w_engine`

- **Coefficient `b`:** `1.92` (`MALE`), `1.67` (`FEMALE`), `1.80` (`NEUTRAL`).
- **Fallbacks:** Without HR stream, plug `avg_hr` into the same equation (`SUMMARY_EST`). Without HR, fall back to scaled `garmin_epoc_load` (`GARMIN_PROXY`) or RPE (`LOW_CONF`).
- **Readiness Caveat:** Do NOT overwrite `engine_load_raw` with HRV adjustments. Compute bounded daily caution factor `engine_abs_factor` in `[0.90, 1.15]` (driven when overnight HRV falls below 7d baseline band or Sleep Score < 60) and apply it *only* to the secondary dotted `engine_atl_eff` line and pivot triggers.

## 2.3 Chassis Load (`chassis_load` — Mechanical Impact)

Decoupled from heart rate so fast hills and mileage spikes show up even when lungs feel fresh:

- `ChassisLoad = 0.8333 * Duration_min * w_chassis * f_surface * f_intensity * f_grade`
- `f_intensity = clamp((v_GAP / v_easy)^1.3, 0.75, 1.85)` (computed per segment when streams exist; without pace stream, map HR zone: `Z1: 0.85, Z2: 1.00, Z3: 1.15, Z4: 1.35, Z5: 1.55`).
- `f_grade = clamp(1 + 0.00035 * elev_loss_m + 0.00015 * elev_gain_m, 1.0, 1.45)`.
- **Scale check:** 60 min flat easy road run = `50.0`. 60 min hilly trail race (`w_chassis=1.15, f_surface=1.08, v_GAP/v_easy=1.20, gain=333 m, loss=600 m`) = **`99.17`** (corrected from earlier rounded draft).

## 2.4 Dual CTL / ATL / TSB & Mismatch Rules

- Time constants: Engine `tau_C = 42, tau_A = 7`; Chassis `tau_C = 28, tau_A = 7`.
- `CTL_d = CTL_{d-1} + (Load_d - CTL_{d-1}) / tau_C`
- `ATL_d = ATL_{d-1} + (Load_d - ATL_{d-1}) / tau_A`
- `TSB_entering_d = CTL_{d-1} - ATL_{d-1}` (used for morning readiness/home cards)
- `TSB_eod_d = CTL_d - ATL_d`
- **Cold-start ACWR gate:** Return `acwr = null` whenever `CTL < 15.0`. Treat ACWR as one composite trigger, not a standalone diagnosis.
- **Mismatch State Precedence (evaluate daily):**
    1. `BOTH_OVERREACHED`: `(engine_tsb_entering <= -25 && chassis_tsb_entering <= -25)` OR catch-all `(engine_tsb_entering < -10 && chassis_tsb_entering < -10 && (engine_tsb_entering <= -20 || chassis_tsb_entering <= -20))` -> insert deload microcycle.
    2. `CHASSIS_BOTTLENECK`: `engine_tsb_entering >= -5` AND (`chassis_tsb_entering <= -20` OR `acwr_chassis >= 1.35` OR `chassis_ctl_7d_delta > 7.0`) -> swap running impact for low-impact cross-train or short flat Z1–Z2.
    3. `ENGINE_BOTTLENECK`: `chassis_tsb_entering >= -10` AND (`engine_tsb_entering <= -20` OR HRV below baseline 2+ consecutive mornings OR RHR up `5+ bpm` vs 28d median) -> keep easy aerobic ceiling, cancel intensity.
    4. `GREEN_BOTH`: otherwise.

## 2.5 Garmin-Style 3-Bucket Load Focus (Rolling 28-Day Split)

- Partition every sample's `engine_load_raw` slice so `low_aer_load + high_aer_load + anaer_load == engine_load_raw` (tolerance `1e-6`).
- **Low Aerobic:** `HR < 90% LTHR`.
- **High Aerobic:** `90% <= HR < 100% LTHR`.
- **Anaerobic:** `HR >= 100% LTHR` **plus HR-lag burst override**: if speed `>= 120%` of recent threshold speed (or VDOT I/R pace) for `>= 10` consecutive seconds, route those burst seconds to `anaer_load` regardless of lagged optical/chest HR and increment `burstOverrideSeconds`.
- Note for UI: an 80/20 *time/session* split plots near **~55–68% Low / ~22–32% High / ~5–12% Anaer** in *load %*.

## 2.6 Efficiency Factor (`EF`), Decoupling (`Pa:HR`) & MAF Trend

- **Steady-state gate:** `duration_active_s >= 1500` (25 min; `>= 40 min` for high confidence), discard first `600 s` warmup, pause ratio `< 5%`, HR CV `<= 6%`, elevation gain `< 15 m/km` (unless `gap_pace` exists).
- Split steady segment into halves `H1`, `H2`:
    - `EF = Speed_m_per_min / AvgHR_bpm`
    - `Decoupling % = ((EF_H1 - EF_H2) / EF_H1) * 100`
- Bands: `<= 5.0%` strong durability; `5.1–8.0%` moderate drift; `> 8.0%` high drift.
- **Heat confounder:** `heat_confounder = 1` when `avg_temp_c >= 22.0°C` (null temp sets `heat_confounder = 0, tempAvailable = false`).
- **Monthly MAF Trend:** Qualifying steady runs within `+/- 3 bpm` of MAF/Z2 reference HR (or linear pace-vs-HR fit inside Z2) -> `delta s/km at {HR_ref} bpm` over 30 and 90 days.

## 2.7 Biomechanical Fatigue Early-Warning (`Q4 vs Q2`)

- Evaluate runs `>= 30 min`, comparing `Q4` vs `Q2` (skip Q1 warmup).
- **Downhill mask:** If `Q4 avg_grade_pct < -3.0%`, skip evaluation (`formCollapseFlag = false, maskReason = DOWNHILL_Q4`). At `-3.0%` exact, evaluate normally.
- Require **>= 2 concurrent signals**:
    - HR drift `>= +4.0 bpm` (or `+3%`) at steady/slower pace
    - Cadence drop `>= 3.5%`
    - GCT lengthening `>= +5.0%` (pod / compatible watch only)
    - VO climb `>= +6.0%` (pod / compatible watch only)
- Confidence tag: `FULL_DYNAMICS` (GCT & VO present), `BASIC_WRIST` (HR + Cadence only), or `SENSOR_UNAVAILABLE`.

## 2.8 Coaching Method Router (`engine/coach/`)

| Method | Who Gets Routed Here | Time Split (Session/Min) | Load-Focus Band (28d) | Core Rules |
|---|---|---|---|---|
| `MAF` | Track A beginners, `< 20 km/wk`, `<= 3` runs/wk, or returning | `~95–100% <= MAF` | `85–95%` Low / `5–15%` High / `0%` Anaer | Ceiling = `180 - age + modifier` (`-10/-5/0/+5`). Walk break if `HR > MAF + 5` for 30 s. |
| `PYRAMIDAL` | Track A progressing (`20–45 km/wk`, `3–4` runs/wk) & Track B base | `~75–80%` Z1–Z2 / `~12–18%` Z3–Z4 / `~5%` Z5 | `58–70%` Low / `22–32%` High / `5–12%` Anaer | Default balanced model matching Garmin 3-bucket view. |
| `POLARIZED` | Track B, `>= 40 km/wk`, `>= 4–5` runs/wk, `>= 8 wks` | `~80%` easy / `~20%` quality | `55–68%` Low / `20–30%` High / `8–15%` Anaer | Max 1–2 hard days per 7d eq., `>= 48–72 h` separation. |
| `VDOT` | Track B PB-focused, `>= 30 km/wk`, recent 5k/10k/HM proxy | E base + M / T (LTHR) / I (VO2) / R | `55–65%` Low / `25–35%` High / `6–12%` Anaer | Short `R` reps target *pace/effort*, not lagged HR. |
| `NORWEGIAN` *(opt-in)* | Track B + explicit toggle + `>= 80 km/wk` (or `>= 7 h/wk`) + `>= 6` runs/wk + `6+ mo` base | Sub-threshold `~85–90% LTHR` + easy | `50–62%` Low / `30–40%` High / `2–8%` Anaer | Persistent UI caution: HR alone approximates 2–3 mmol/L roughly ~60–70% of the time without lactate testing. |

- **Timeframe Phase Splits:** `<8 wks`: skip extended Base, 10–14 d Taper; `8–11 wks`: `35% Base / 45% Build / 20% Peak+Taper`; `12–16 wks`: `40% / 40% / 20%`; `17–24+ wks`: `45% / 35% / 20%`.
- **Deload Cadence:** Every 3rd rolling cycle (Track A or age 40+) or 4th cycle (resilient Track B): cut volume ~25–30%, light strides, flat Chassis ramp.
- **Smart Queue Auto-Pivot Priority:**
    1. Illness / Injury manual flag (or RHR `+8 bpm` + HRV low 2+ nights) -> Rest / Easy Walk.
    2. `CHASSIS_BOTTLENECK` -> Low-Impact Cross-Train or Flat Z1–Z2 (`-30%` duration).
    3. `ENGINE_BOTTLENECK` / Garmin Readiness `< 30` / Sleep `< 55` -> Z2 Base (`40 min` cap); defer at most 1 quality session; never stack two hard days back-to-back.
    4. Prior long-run `FORM_COLLAPSE` -> Hold next long-run duration flat (`+0%`) + strides/cadence cue.
    5. Bucket deficit `> 10` percentage points -> nudge next flexible green slot toward lagging bucket.

### Canonical `steps_json` Format

```json
{
  "schemaVersion": 1,
  "sport": "RUNNING",
  "title": "LTHR Cruise Intervals 3x8 min",
  "targetBucket": "HIGH_AER",
  "steps": [
    { "order": 1, "type": "WARMUP", "endCondition": "TIME_S", "endValue": 600, "targetType": "HR_LTHR_PCT", "lowPct": 72, "highPct": 84, "targetIdRef": "GARMIN_HR_CUSTOM_RANGE" },
    { "order": 2, "type": "REPEAT", "iterations": 3, "children": [
      { "order": 1, "type": "INTERVAL", "endCondition": "TIME_S", "endValue": 480, "targetType": "HR_LTHR_PCT", "lowPct": 93, "highPct": 98, "targetIdRef": "GARMIN_HR_CUSTOM_RANGE" },
      { "order": 2, "type": "RECOVERY", "endCondition": "TIME_S", "endValue": 120, "targetType": "HR_LTHR_PCT", "lowPct": 65, "highPct": 79, "targetIdRef": "GARMIN_HR_CUSTOM_RANGE" }
    ]},
    { "order": 3, "type": "COOLDOWN", "endCondition": "TIME_S", "endValue": 480, "targetType": "HR_LTHR_PCT", "lowPct": 65, "highPct": 80, "targetIdRef": "GARMIN_HR_CUSTOM_RANGE" }
  ]
}
```

## 2.9 Race Event Priorities & Taper Engine (`engine/taper/` — Step 2.7)

| Distance | `PRIMARY_A` Full Taper | `SECONDARY_B`: `TRAIN_THROUGH` | `SECONDARY_B`: `MINI_TAPER` | `SOCIAL_C` |
|---|---|---|---|---|
| **5 km** | `5–7 d` (up to 10 high vol); post `3–5 d` | `105–110%` early week, 2 easy pre, post `2–3 d` | `4–5 d` (`-20–30%`); post `2–4 d` | Strides/steady; `0–1 d` |
| **10 km** | `7–10 d` (10–14 high vol); post `4–7 d` | `105–115%` early week, 2–3 easy pre, post `3–4 d` | `5–7 d` (`-25–35%`); post `3–5 d` | Tempo/long swap; `1–2 d` |
| **Half Marathon** | `10–14 d` (`7–10` low vol); post `7–14 d` | `105–115%` early week, 3 reduced pre, post `5–7 d` | `6–8 d` (`-25–35%`); post `5–7 d` | Controlled long run; `3–4 d` |
| **Marathon** | `14–21 d`; reverse taper `14–21 d` | **Warn against** `TRAIN_THROUGH` | `10–14 d`; post `10–21 d` | Avoid inside A-build |
| **Trail / Hilly** | Add `+2 to +4 d` | Same + cut downhill reps | Add `+1 to +2 d` pre/post | Easy time on feet |

- **Exponential `PRIMARY_A` curve:** `p = dayIdx / (totalDays - 1)` in `[0, 1]`; `v(p) = vEnd + (vStart - vEnd) * (1 - p)^k`.
    - Standard Track B: `vStart = 0.75, vEnd = 0.30, k = 1.6` (~53% avg cut).
    - Conservative Track A: `vStart = 0.85, vEnd = 0.40, k = 1.6` (~43% avg cut).
    - `T-1` override: `20–30 min` easy shakeout + `3–4 x 20 s` strides (or rest).
    - Keep 1–2 short race-pace/threshold touches; cut frequency only `0–20%`.
    - Race-morning target bands: Engine TSB `+5..+15` (5k/10k) or `+10..+20` (HM/M); Chassis TSB `+10..+25` (suppress TSB chase when `engine_ctl < 30`).
- **`SECONDARY_B` `MINI_TAPER`:** Linear `vStart = 0.85 -> vEnd = 0.60`. On post-race `.FIT` link, set `post_race_recal_flag = 1` (offer VDOT/pace update without overwriting Garmin LTHR).
- **`SECONDARY_B` `TRAIN_THROUGH`:** `T-10..T-4` scale load `1.05x–1.15x`, **clamped automatically to `1.00x`** if `CHASSIS_BOTTLENECK` or projected 7-day Chassis CTL jump `> 7.0`. `T-3..T-1` ease (`~60%`, `~50%`, shakeout/rest). Recovery unlocks quality only after min recovery days AND `readiness_band != REST` AND `chassis_tsb_entering >= -15`.
- **Back-Anchoring & Collisions:** Pin `PRIMARY_A` first -> trim colliding rolling microcycle slots (no hard slot on `T-2`) -> stamp `SECONDARY_B` -> fill gaps. Warn/block silent save on:
    - Multiple `PRIMARY_A` `< 10 wks` apart (14+ wks marathon): `CONFLICT_DOUBLE_A_PEAK`
    - `SECONDARY_B` inside A-taper (`<10–14 d` 10k / `<21 d` HM / `<42 d` Marathon): `CONFLICT_B_INSIDE_A_TAPER`
    - Marathon `TRAIN_THROUGH`: `WARN_MARATHON_TRAIN_THROUGH`
    - Two `SECONDARY_B` `< 14 d` apart: `MERGE_RECOVERY_DROP_BIG_WEEK`
- **Reverse Taper:** Generate easy Z1–Z2 rebuild back to `70–85%` when no future `PRIMARY_A` exists.

## 2.10 Fitness Test Battery & PB Gate (`engine/tests/` — Step 2.8)

| Test (`test_type`) | Protocol | Formula / Metric | Chassis Impact & Retest |
|---|---|---|---|
| `BRONCO` | Cones `0, 20, 40, 60 m`. 5 continuous rounds (`240 m`/round, `29` turns, **`1,200 m`** total). | `turnAdjustedSpeed = 1200 / (finish_time_s - 20.3)` (`0.7 s`/turn). Typical error `2.4%` -> flag `noise_flag = 1` when delta `< 2.4%`. | High (`chassis_weight = 1.40` turn surcharge). `6–8 wks`. |
| `TT_5K` | Flat 5 km max effort after warmup | Finish time -> VDOT (Daniels-Gilbert) + Riegel (`exp 1.06`) predictions | Mod-High. `8–12 wks`. |
| `RUN_2_4K` | Flat `2.4 km` (`6 x 400 m`) | `VO2max = (483 / time_min) + 3.5` | Moderate. `6–8 wks`. |
| `COOPER_12M` | Max distance in `12:00` | `VO2max = (distance_m - 504.9) / 44.73` | Moderate. `6–8 wks`. |
| `BEEP_20M` | `20 m` shuttles; `8.5 km/h` start, `+0.5 km/h`/level (levels `1–21`); 2 missed beeps | Final `Level.Shuttle`; rough guide `VO2max ~ 11.5 + 3.5 * level` | High (turns/decel). `8–12 wks`. |
| `MAF_5K` *(Track A Hero)* | Non-maximal `5 km` holding exact MAF HR | Avg pace at MAF HR + km 1–5 drift | Low (counts as Z2). `4–6 wks`. |
| `MAGIC_MILE` | `1,609 m` strong even effort | `5k = MM + 33 s/mi`; `10k = MM * 1.15`; `HM = MM * 1.20`; `M = MM * 1.30` (convert s/mi -> s/km via `/ 1.609344`) | Low-Mod. `4–6 wks`. |
| `SPRINT_400M` | 1 lap max after thorough warmup + strides | Pure time (`s`), no VO2 estimate | Moderate neuromuscular. Once/block. |
| `TT_1K` | `1 km` (`2.5` laps) max | Speed-to-5k bridge | Moderate. `6–8 wks`. |

- **Injury Safety Gate:** Scheduling `BRONCO`, `BEEP_20M`, `TT_5K`, or `SPRINT_400M` during `CHASSIS_BOTTLENECK` or `REST` warns and offers swapping to `MAF_5K` or shifting `+4 d`.
- **PB Candidate Gate:** Synced `.FIT` faster rolling segments or longest-run milestones insert strictly as `status = 'CANDIDATE'` (never overwrite `CONFIRMED`). Short spikes (e.g., `400 m < 45 s` or implausible `1 km` GPS teleport) set `is_gps_suspect = 1`.
- **Partial Dates:** `date_precision = 'EXACT' | 'MONTH' | 'YEAR'`; `YEAR` or old entries outside 12 months never trigger `"Last 12 mo Best"`.