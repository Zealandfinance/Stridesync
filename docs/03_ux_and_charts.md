# 03 — Navigation, Dual-Persona UX, Charts, Theme & Onboarding

Targets **Material3 `1.5.0`**, **Vico `3.4.0`**, **Compose Canvas**, `minSdk 26`, `targetSdk 36`. Every element binds to `docs/01_schemas.md` and `docs/02_math_and_coach.md`.

## 3.1 App Navigation Map (`@Serializable` Type-Safe Routes)

4 top-level bottom tabs (`NavigationBar`). Consistent top bar across tabs: **left** = rolling cycle badge (`Cycle 4 · Day 3/12`); **right** = 4-state **Sync Status dot** (shape + colour + label: check = Synced, spinning arc = Pulling, amber `!` = Unacked/stale > 48 h, muted dash = Offline) + **Persona Switch chip** (`A` Engine / `B` Goal — toggles `persona_track` without mutating data).

| Tab | Start Route | Child Destinations & Sheets |
|---|---|---|
| **1. Today** | `TodayRoute` | `WorkoutDetailRoute(workoutId)`, `PivotDecisionSheet`, inline `MaxHrConfirmBanner`, `FlashcardDeckModal(cardId)`, `ActivityDebriefRoute(activityId)` |
| **2. Insights** | `InsightsRoute` | `ChartFullscreenRoute(chartType)` (optional landscape lock), `MetricGlossarySheet(topic)`, `ActivityDebriefRoute(activityId)`, `DynamicsLegendSheet`, bottom card -> `RecordsAndTestsRoute` |
| **3. Plan** | `PlanRoute` | `WorkoutDetailRoute(workoutId)`, `RaceEventEditorSheet(eventId?)`, `EventImportSheet` (`.ics` / GPX / disabled Garmin Race Sync row), `MethodRouterSheet`, `FitWorkoutExportSheet(workoutId)` |
| **4. Profile** | `ProfileRoute` | `RecordsAndTestsRoute(initialTab)`, `TestRunnerRoute(testType)`, `RecordHistorySheet(recordKey)`, `HrZonesRoute`, `SportMultipliersRoute`, `SyncAndBackupRoute`, `GarminConnectRoute`, `FitImportRoute`, `PrivacyAndAiRoute`, `UnitAndThemeSheet` |

- **Onboarding:** `OnboardingGraph` runs until `athlete_profile` exists.
- **Deep links:** `stridesync://workout/{id}`, `stridesync://event/{id}`, `stridesync://sync`.

## 3.2 Dual-Persona Home Screens (`TodayRoute`)

One ViewModel (`TodayUiState`), `16 dp` horizontal padding, `12 dp` spacing:

| Slot | Track A: **Build My Engine** (`ENGINE_BUILDER`) | Track B: **Chase a Number** (`TIME_GOAL`) |
|---|---|---|
| **0. Guardrail Banner** | Conditional (`pending_max_hr_bpm`, `CHASSIS_BOTTLENECK`, illness, `LOW` baseline). Plain 1-line + chips. | Same triggers with exact delta (`178 -> 186 bpm (+8)` + `Keep 178` / `Accept 186`). |
| **1. Hero Verdict Card** | Traffic badge (`EASY/REST/STEADY/GO`) + 1-sentence call; zero CTL/TSB jargon (+ quiet `"Show full load numbers"` link). | Readiness badge + dual pills: `Engine Form: +4` (blue) · `Chassis Form: -22` (dashed orange) + tactical verdict. |
| **2. Today's Session Card** | Title, single HR ceiling bar (or Run-Walk MAF cue), `Feeds: Easy Base`, `Push to Watch` / `Export .FIT` / `Pivot` / `Skip`. | Microcycle slot (`Build · C3 D4/10`), structured step pills, expected `Engine +68 / Chassis +64`, bucket pill, `Push` / `Pivot`. |
| **3. Mini Race Countdown** | `Half Marathon · 6w 2d · Build Phase` -> jumps to `PlanRoute`. | Countdown + phase badge (`B_BIG_WEEK`, `TAPER`, etc.) + projected taper TSB target. |
| **4. Visual Teaser** | `"Free Speed"` MAF sparkline (`"4 s/km faster at 142 bpm since Nov"`). | Mini 42d Dual Engine vs Chassis sparkline + horizontal 3-Bucket Load Focus bar. |
| **5. Flashcard Carousel** | `HorizontalPager`, max 3 active, 24 dp peek. Leads `MYTH`, `MAF`, `PIVOT`. | Leads `MISMATCH`, `DECOUPLING`, `DYNAMICS`, post-race `recal`. |
| **6. Rolling Queue Preview** | Next 3 swipe-reorderable flexible slots. | Next 4–5 slots, pinned locks, projected 7d Chassis ramp (`+3.8 CTL/wk`). |

- **Post-run state:** If an activity landed within 6 hours, place a compact **Latest Run Card** above Today's Session showing duration, `EF`, `Decoupling %` (`🌡 Heat` pill if `heat_confounder = 1`), and `Form Collapse` cue.

## 3.3 Visual Race Timeline & Taper Band UX (`PlanRoute`)

Top segmented toggle: **`Timeline`** | **`Queue`**.
- **Dual-Taper Advisory:** Dismissible header reminding runners not to mix Garmin Connect's Race Calendar taper with StrideSync's taper.
- **Macro Timeline (Compose Canvas + LazyRow):**
    - Proportional hatched phase ribbon: `BASE` (slate-blue), `BUILD` (indigo), `PEAK` (violet), `B_BIG_WEEK` (amber diagonal hatch), `TAPER` (emerald descending wedge showing `v(p)`), `POST_RACE_RECOVERY` / `REVERSE_TAPER` (muted teal).
    - Vertical dashed microcycle ticks `C1`, `C2`, `C3` matching `7/10/12/14`-day length; deload badge `DL`.
    - Top pins: `PRIMARY_A` (gold-ring diamond), `SECONDARY_B` (triangle tagged `BIG WK` or `MINI`), `SOCIAL_C` (neutral dot).
    - Aligned projected weekly load bars underneath (`Engine` blue fill, `Chassis` orange outline).
- **`RaceEventEditorSheet`:** Name, Date, Distance chips (`5 km, 10 km, Half, Marathon, Custom`), Sport + Elevation Gain, Priority (`A / B / C`), B-mode radio cards (`TRAIN_THROUGH` vs `MINI_TAPER`), computed taper/recovery defaults + override steppers, pre-save collision guard banner with one-tap fix chips.
- **Post-race recalibration card** when `post_race_recal_flag = 1`.
- **Import sheet (`+` FAB):** Manual, `.ics`, GPX (auto-fills distance + elevation), and disabled row `"Garmin Race Sync (awaiting portal confirmation)"`.
- **Retest nudge:** Subtle prompt every 6–8 weeks in `PlanRoute` (suppressed during `TAPER` and `POST_RACE_RECOVERY`).

## 3.4 Flashcard Anatomy (`insight_flashcards`)

- Two-sided flip card (280 ms Y-axis rotation; cross-fade when Android Reduce Motion / animations disabled).
- Max ~22 words on front face (`minHeight 148 dp`, never fixed height).
- Categories: `MISMATCH`, `DECOUPLING`, `MAF`, `DYNAMICS`, `PIVOT`, `MYTH`.
- **Front face:** Top meta row (severity dot, category CAPS, relative date, **Source Pill**: `Deterministic` check or `AI Summary` sparkle) -> Headline (`TitleMedium`) -> Delta body (`BodyMedium`) -> Action row (`Primary tonal button`, `Why?`, `Dismiss`).
- **Back face / Evidence Sheet:** Exact metric table (`Metric · Today · 28d Baseline · Threshold`), confidence/caveat chip (`HIGH`, `BASIC_WRIST`, `Heat 24.5°C`), plus **AI Transparency Footer** + `"Show deterministic text"` toggle whenever `narrator_override_body != null`.

## 3.5 Four Flagship Interactive Charts (`InsightsRoute`)

- **Shared contract:** Fixed Vico `3.4.0` `chartAreaHeight` (`220.dp` inline, `300.dp+` fullscreen), visible-x-range preservation keyed by `local_date`, tap-to-inspect default inside `LazyColumn`, header `Lock/Pan` toggle + `Expand` (`ChartFullscreenRoute`), TalkBack summary text, haptic ticks on scrub peaks/events, chips `6W | 3M | 6M | 1Y | All`, baseline confidence watermark (`LOW < 14d` hides `ACWR`, `MED 14–27d`, `HIGH 28d+`).
- **Chart 1 — Dual Engine vs. Chassis (Vico 3.4.0 + Canvas underlay):**
    - Upper: `Engine CTL` solid blue (`2.5 dp`), `Chassis CTL` dashed orange (`2.5 dp`, `10/6`), optional dotted purple `engine_atl_eff` (`1.5 dp`), subtle bottom raw stems (hollow ring for `SUMMARY_EST`/`GARMIN_PROXY`).
    - Lower TSB strip (`-40..+30`): `+5..+20` green band, Engine solid blue, Chassis dashed orange, amber `18%` mismatch fill for `CHASSIS_BOTTLENECK` / blue-violet for `ENGINE_BOTTLENECK`, vertical event pins + taper wash. Sticky top scrubber readout (hides `ACWR` when `CTL < 15`).
    - Empty: ghost silhouette + `"Import Garmin .FIT history or sync first run"`.
- **Chart 2 — 3-Bucket Load Focus Bullet Bars (Compose Canvas):**
    - 3 horizontal pill rails (`Low Aerobic`, `High Aerobic`, `Anaerobic`) with framed method target brackets, actual bar + `%` + delta chip, subtitle noting 80/20 time ≈ 55–68% Low load, **`Load %` / `Time %`** toggle, `"incl. X burst min"` chip for HR-lag overrides, tap row -> top 5 contributors sheet + `"Suggest workout"`.
    - Empty/MAF: dashed outline if HR missing; clean `Target 0%` in MAF mode; `X/28 days` label when `<14 d`.
- **Chart 3 — Aerobic Efficiency & Decoupling (Vico 3.4.0):**
    - Toggle **`EF & MAF`** (scatter + 30d trend + `30d/90d s/km @ HR_ref` KPI) | **`Decoupling %`** (bars vs `5.0%` emerald / `8.0%` amber lines).
    - Hollow amber-ringed dots/bars + sun badge for `heat_confounder = 1` (`>= 22.0°C`). Filter chips: `Steady >=25m`, `Long >=60m`, `Exclude Heat`.
    - Fallbacks: empty steady-run tip, temp-unavailable note, `Flat/Raw Pace` tag without elevation.
- **Chart 4 — Biomechanical Fatigue `Q1–Q4` Heatmap (Compose Canvas):**
    - Last 8–12 runs `>= 30 min`, pinned date label left, 4 `Q4 - Q2` columns (`HR Drift`, `Cadence`, `GCT`, `VO`) printing signed deltas + neutral->amber->coral ramp + `FORM COLLAPSE` row border when `>= 2` signals hit.
    - Tap row -> inline `Q1->Q4` sparkline drawer.
    - Fallbacks: `BASIC_WRIST` merges GCT/VO into a clean slate placeholder header; `Q4 grade < -3.0%` shows diagonal grey hatch `"Q4 downhill — skipped"`; missing cadence shows `SENSOR_UNAVAILABLE` card.

## 3.6 Personal Bests & Fitness Test Runner UX (Step 2.8)

- **`RecordsAndTestsRoute(initialTab)`** (two tabs: `Personal Bests` | `Fitness Tests`):
    - **Personal Bests:** 4 lifetime hero cards (`Longest Single Run`, `Longest Duration`, `Biggest Elev Gain`, `Biggest 7d Volume`), distance PB cards (`400m, 1k, 1mi, 2.4k, 5k, 10k, 15k, HM, 30k, Marathon` + Custom) showing All-Time + `Last 12 mo Best`, `Official Race` vs `Training Segment`, surface chips, partial dates (`EXACT / MONTH / YEAR`), pending gold `NEW PB?` review banner (`Accept PB` / `Ignore GPS Glitch` / `Keep as Training Best Only`). Tap card -> `RecordHistorySheet` (Vico progression + Top 5–10 distinct activities).
    - **Fitness Tests:** Cards for all 9 tests, last result, Bronco `< 2.4%` noise note, `Schedule Test` (Smart Queue + `CHASSIS_BOTTLENECK` MAF-swap warning), `Push to Watch` / `Import Result`.
- **`TestRunnerRoute(testType)`** (screen-awake `FLAG_KEEP_SCREEN_ON`):
    - `BRONCO`: 3-2-1 audio countdown, huge daylight `Start` / `Lap (15 taps)` buttons, PB pacing bar, round 1–5 fade check, `turn_adjusted_speed_mps` save.
    - `BEEP_20M`: local `ToneGenerator` / bundled WAV beeps (zero network), Level / Shuttle / km/h / Distance display, 2-miss strike counter, instant save.

## 3.7 Colour, Contrast & Typography Tokens (`StrideSyncTheme.kt`)

Dark default (`#0E1116`), Daylight Light toggle (`#F7F9FC`), WCAG AA (`>= 4.5:1` body, `>= 3.0:1` strokes).

| Role | Dark Hex | Light Hex | Usage |
|---|---:|---:|---|
| `background` | `#0E1116` | `#F7F9FC` | Scaffold |
| `surface` | `#161B22` | `#FFFFFF` | Cards & nav bar |
| `surfaceElevated` | `#1E2530` | `#EFF3F8` | Sheets, chips, rails |
| `outlineSubtle` | `#2D3645` | `#CBD5E1` | Hairlines, grid |
| `textPrimary` | `#F0F4F8` | `#0F172A` | Headlines, KPIs |
| `textSecondary` | `#A8B3C2` | `#475569` | Card body |
| `textMuted` | `#8D99AA` | `#64748B` | Axes, timestamps |
| `enginePrimary` | `#38BDF8` | `#0369A1` | Engine CTL/TSB, Low Aer |
| `chassisSecondary` | `#FB923C` | `#C2410C` | Chassis CTL/TSB (dashed), `B_BIG_WEEK` |
| `statusReady` | `#34D399` | `#047857` | Ready, `TAPER`, Decoupling <=5% |
| `statusCaution` | `#FACC15` | `#A16207` | Caution, Heat ring |
| `statusAlert` | `#F87171` | `#B91C1C` | Rest/Overreached, Form Collapse |
| `bucketHighAer` | `#818CF8` | `#4F46E5` | High Aer, `BUILD` |
| `bucketAnaer` | `#E879F9` | `#A21CAF` | Anaer, burst tag |

- **Typography:** System `Roboto`/`Inter`; `fontFeatureSettings = "tnum"` on all metrics. `DisplayMetric 32/36 sp`, `HeadlineMedium 22/28 sp`, `TitleMedium 16/22 sp`, `BodyMedium 14/20 sp`, `LabelSmall 11 sp (+0.4 sp tracking, tnum)`.
- **Spacing & Targets:** `4 dp` grid, card radius `16 dp`, chips `8 dp`, buttons `12 dp`, `1 dp` hairline border, min touch target `48 x 48 dp`, `heightIn(min = ...)` supporting `100–200%` font scaling.

## 3.8 6-Step Onboarding & `.FIT` Import Flow

1. **Welcome, Privacy & AI Notice:** On-device storage explanation, NZ Privacy Act IPP 3A indirect collection notice (Garmin), `CoachNarrator` **OFF by default**.
2. **Choose Persona Track & Units:** `Build My Engine` vs `Chase a Number`, `METRIC`/`IMPERIAL`, theme.
3. **Connect Garmin + Bulk `.FIT` / `.zip` Import:** OAuth card (shows `Pending portal approval` if inactive) + SAF `OpenMultipleDocuments` / `.zip` stream import with live progress bar + weekly-hours cold-start (`seeded_ctl_estimate`) option. Parse on `Dispatchers.IO` inside `WorkManager`, yield every 25 files, commit in batches of 20, run ONE dirty-date recompute.
4. **Confirm HR Anchors & MAF Basics:** Auto-fill `lthr_bpm`/`max_hr_bpm` from `.FIT` `zones_target` (inline manual prompt if `0`/blank), age, `MAF modifier`, `sex_coefficient_band`.
5. **Microcycle, Pinned Days & Sports:** `7 / 10 / 12 / 14`-day chips, `run_days_per_cycle`, pinned rest/cross-train slots, expandable `sport_multipliers`.
6. **Optional Goal Race & Finish:** Add `PRIMARY_A` (or General Fitness), preview Method Router pick + Garmin dual-taper note -> **`Build My Plan`** -> lands on `TodayRoute` with soft backup nudge in Profile.