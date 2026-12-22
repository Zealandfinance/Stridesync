# 01 — Data Schemas, Storage Architecture & Deduplication

Clean baseline starting at Room `version = 1` with **16 tables** (Steps 2, 2.7, and 2.8 already merged).

## 1.1 End-to-End Data Flow & Deduplication Rules

1. **Ingress (Cloudflare Worker -> R2 + D1):** Garmin POSTs OAuth-linked activity summaries, `.FIT` file notifications, and daily wellness pings. The Worker validates the signature, saves raw `.FIT` blobs in **R2**, inserts a thin event row in **D1**, and returns HTTP `200` immediately. No long-term health histories sit in D1.
2. **Pull & ACK (Android `SyncWorker`):** On app open (or background WorkManager sync), the phone fetches unacknowledged rows from D1 in batches, downloads referenced `.FIT` blobs from R2, decodes them with `com.garmin:fit` (`21.223.0`), merges them into Room, and POSTs an ACK list back so the Worker deletes acknowledged D1 rows and R2 objects.
3. **Deduplication & Source Priority:** Merge into one canonical `activities` row using this precedence order:
    - **Exact ID match:** `garmin_activity_id` matches, or `fit_sha256` matches.
    - **Fuzzy match (fallback when a manual `.FIT` lacks Garmin's ID):** Same `sport_key`, `abs(start_epoch_utc diff) <= 30 s`, `abs(duration_elapsed_s diff) <= 5%`, and (when distance exists) `abs(distance_m diff) <= 2%`.
    - **Winner priority (`source_priority`):** `1` = `MANUAL_FIT_FULL` (streams + dynamics) beats `2` = `WEBHOOK_FIT` beats `3` = `WEBHOOK_JSON` (summary only) beats `4` = `MANUAL_ENTRY`. Lower-priority rows can fill *null* fields (e.g., Garmin title or activity ID) without overwriting full sensor streams.
4. **Dirty-Date Recompute (`engine/`):** Any insert, import, HR-zone change, or sport-multiplier edit records `earliest_dirty_date`. After a batch import completes inside a single Room transaction, one incremental recompute pass updates `daily_load_series`, `insight_flashcards`, and `planned_workouts` forward from that date.

## 1.2 Cloudflare D1 Thin Relay Schema (`worker/migrations/0001_init.sql`)

Designed to avoid Cloudflare Queues' 24-hour Free-tier retention limit and stay within D1 Free caps (5M row reads/day, 100k row writes/day, 50 queries per Worker invocation — batch calls with `env.DB.batch([...])`, max 50 MB query result). Only two covering secondary indexes are created to keep extra write overhead low.

```sql
-- Minimal mapping between app install key and encrypted Garmin OAuth credentials.
-- Never stores user name, email, GPS tracks, or computed training history.
CREATE TABLE athlete_links (
    athlete_key        TEXT PRIMARY KEY,          -- Random UUIDv4 generated on device
    garmin_user_id     TEXT UNIQUE NOT NULL,      -- From Garmin OAuth token exchange
    app_token_hash     TEXT UNIQUE,               -- SHA-256 hash of 256-bit relay_bearer_token
    consent_version    TEXT,                      -- e.g. "2026-12-v1"
    oauth_version      TEXT NOT NULL DEFAULT 'OAUTH2_PKCE',
    token_ciphertext   BLOB NOT NULL,             -- AES-GCM encrypted access/refresh JSON
    token_iv           BLOB NOT NULL,
    token_expires_utc  INTEGER NOT NULL,
    created_utc        INTEGER NOT NULL,
    revoked_utc        INTEGER
);

-- Transient ingress inbox. Rows are deleted ONLY after the Android client sends ACK.
CREATE TABLE relay_events (
    event_id           TEXT PRIMARY KEY,          -- Deterministic sha256(feed:garmin_user_id:garmin_ref_id:key)
    athlete_key        TEXT NOT NULL,
    event_type         TEXT NOT NULL,             -- ACTIVITY_JSON | ACTIVITY_FIT | WELLNESS_DAILY | HRV | SLEEP | DEREGISTER
    garmin_ref_id      TEXT,                      -- summaryId or activityId
    payload_json       TEXT,                      -- Raw JSON for summary/wellness events; NULL for R2 binary
    r2_object_key      TEXT,                      -- e.g. fit/<sha256_athlete>/<event_id>.fit
    received_utc       INTEGER NOT NULL,
    acked_utc          INTEGER,
    FOREIGN KEY (athlete_key) REFERENCES athlete_links(athlete_key)
);

-- Covering index for phone delta pulls + cleanup sweeps
CREATE INDEX idx_relay_unacked ON relay_events (athlete_key, acked_utc, received_utc);

-- Idempotent outbound workout push audit (prevents double-pushing on retries)
CREATE TABLE workout_push_log (
    client_workout_id  TEXT PRIMARY KEY,
    athlete_key        TEXT NOT NULL,
    garmin_workout_id  TEXT,
    scheduled_date     TEXT NOT NULL,             -- YYYY-MM-DD local date
    status             TEXT NOT NULL,             -- PENDING | PUSHED | FAILED | DELETED
    http_status        INTEGER,
    updated_utc        INTEGER NOT NULL,
    FOREIGN KEY (athlete_key) REFERENCES athlete_links(athlete_key)
);

CREATE INDEX idx_push_athlete_date ON workout_push_log (athlete_key, scheduled_date);

-- Optional feature-flagged daily rate counter for CoachNarrator proxy abuse control
CREATE TABLE narrator_usage (
    athlete_key        TEXT NOT NULL,
    utc_day            TEXT NOT NULL,             -- YYYY-MM-DD
    call_count         INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (athlete_key, utc_day)
);
```

## 1.3 On-Device Room SQLite Schema (`core-database`, `version = 1`, 16 Tables)

High-frequency 1 Hz (or 5 s downsampled) streams are stored gzipped inside `activity_stream_blobs` (`GZIP_COL_F32_V1`, ~15–30 MB for 3 years) rather than individual SQLite rows, paired with 4-row `activity_quarters` summaries for fast heatmap queries.

```sql
-- 1. athlete_profile
-- Note: authoritative race goals live in race_events (table 13).
CREATE TABLE athlete_profile (
    id                      INTEGER PRIMARY KEY CHECK (id = 1),
    persona_track           TEXT NOT NULL,         -- ENGINE_BUILDER (A) | TIME_GOAL (B)
    sex_coefficient_band    TEXT NOT NULL DEFAULT 'NEUTRAL', -- MALE (1.92) | FEMALE (1.67) | NEUTRAL (1.80)
    age_years               INTEGER,
    maf_modifier            INTEGER NOT NULL DEFAULT 0,      -- -10, -5, 0, +5
    unit_system             TEXT NOT NULL DEFAULT 'METRIC',  -- METRIC | IMPERIAL
    -- Active HR anchors (default trusted from Garmin)
    lthr_bpm                INTEGER,
    max_hr_bpm              INTEGER,
    resting_hr_baseline     INTEGER,
    easy_pace_s_per_km      REAL,                  -- Reference pace for Chassis intensity scaling
    hr_anchor_source        TEXT NOT NULL DEFAULT 'GARMIN',  -- GARMIN | MANUAL
    pending_max_hr_bpm      INTEGER,               -- Set if single run jumps > 5 bpm
    pending_max_hr_act_id   TEXT,
    -- Scheduling preferences
    microcycle_length_days  INTEGER NOT NULL DEFAULT 7,      -- 7 | 10 | 12 | 14
    run_days_per_cycle      INTEGER NOT NULL DEFAULT 4,
    pinned_day_rules_json   TEXT NOT NULL DEFAULT '[]',      -- Rest / cross-train day offsets
    active_method_id        TEXT NOT NULL DEFAULT 'AUTO',    -- AUTO | MAF | PYRAMIDAL | POLARIZED | VDOT | NORWEGIAN
    norwegian_opt_in        INTEGER NOT NULL DEFAULT 0,
    coach_narrator_enabled  INTEGER NOT NULL DEFAULT 0,      -- Feature flag (OFF by default)
    seeded_ctl_estimate     REAL,                  -- Optional cold-start estimate from weekly hours
    updated_utc             INTEGER NOT NULL
);

-- 2. hr_zone_history (prevents past CTL/zone splits mutating when LTHR updates today)
CREATE TABLE hr_zone_history (
    id                      INTEGER PRIMARY KEY AUTOINCREMENT,
    effective_from_local    TEXT NOT NULL,         -- YYYY-MM-DD
    lthr_bpm                INTEGER,
    max_hr_bpm              INTEGER,
    resting_hr_bpm          INTEGER,
    source                  TEXT NOT NULL          -- GARMIN_FIT | MANUAL
);
CREATE INDEX idx_hr_zone_date ON hr_zone_history (effective_from_local DESC);

-- 3. sport_multipliers (editable cross-training & surface weights)
CREATE TABLE sport_multipliers (
    sport_key               TEXT PRIMARY KEY,      -- ROAD_RUN | TRAIL_RUN | TRACK | TREADMILL | CYCLING | FIELD_SPORT | GYM_LEGS | HIKE_WALK | SWIM
    label                   TEXT NOT NULL,
    engine_weight           REAL NOT NULL,         -- Multiplier on hrTSS
    chassis_weight          REAL NOT NULL,         -- Multiplier on mechanical impact
    default_surface_factor  REAL NOT NULL,         -- e.g. 0.94 grass, 1.00 road, 1.08 trail
    counts_as_run_km        INTEGER NOT NULL DEFAULT 0
);

-- 4. activities (canonical merged activity table)
CREATE TABLE activities (
    id                      TEXT PRIMARY KEY,      -- UUIDv4
    garmin_activity_id      TEXT UNIQUE,
    garmin_summary_id       TEXT,
    fit_sha256              TEXT UNIQUE,
    source_priority         INTEGER NOT NULL,      -- 1=MANUAL_FIT_FULL .. 4=MANUAL_ENTRY
    sport_key               TEXT NOT NULL,
    sub_sport               TEXT,
    start_epoch_utc         INTEGER NOT NULL,
    utc_offset_minutes      INTEGER NOT NULL,      -- Preserves NZDT/NZST local day boundary
    local_date              TEXT NOT NULL,         -- YYYY-MM-DD in recorded offset
    duration_active_s       INTEGER NOT NULL,
    duration_elapsed_s      INTEGER NOT NULL,
    distance_m              REAL NOT NULL DEFAULT 0,
    elevation_gain_m        REAL,
    elevation_loss_m        REAL,
    surface_factor_override REAL,
    avg_hr                  REAL,
    max_hr                  REAL,
    avg_pace_s_per_km       REAL,
    gap_pace_s_per_km       REAL,                  -- Grade-adjusted pace when elevation stream exists
    avg_cadence_spm         REAL,
    avg_gct_ms              REAL,                  -- Ground contact time (nullable on wrist-only)
    avg_vo_mm               REAL,                  -- Vertical oscillation (nullable on wrist-only)
    avg_temp_c              REAL,
    garmin_epoc_load        REAL,
    garmin_aerobic_te       REAL,
    garmin_anaerobic_te     REAL,
    has_streams             INTEGER NOT NULL DEFAULT 0,
    has_running_dynamics    INTEGER NOT NULL DEFAULT 0,
    -- Computed outputs (written only by :engine)
    load_quality            TEXT NOT NULL,         -- STREAM_EXACT | SUMMARY_EST | GARMIN_PROXY | LOW_CONF
    engine_load_raw         REAL NOT NULL DEFAULT 0,
    chassis_load            REAL NOT NULL DEFAULT 0,
    low_aer_load            REAL NOT NULL DEFAULT 0,
    high_aer_load           REAL NOT NULL DEFAULT 0,
    anaer_load              REAL NOT NULL DEFAULT 0,
    is_steady_state         INTEGER NOT NULL DEFAULT 0,
    efficiency_factor       REAL,
    decoupling_pct          REAL,
    heat_confounder         INTEGER NOT NULL DEFAULT 0,
    form_collapse_flag      INTEGER NOT NULL DEFAULT 0,
    form_collapse_conf      TEXT NOT NULL DEFAULT 'NONE', -- NONE | BASIC_WRIST | FULL_DYNAMICS
    excluded_from_baseline  INTEGER NOT NULL DEFAULT 0,
    FOREIGN KEY (sport_key) REFERENCES sport_multipliers(sport_key)
);
CREATE INDEX idx_activities_local_date ON activities (local_date DESC);

-- 5. activity_quarters (pre-sliced Q1..Q4 for fast biomechanical heatmap rendering)
CREATE TABLE activity_quarters (
    activity_id             TEXT NOT NULL,
    quarter_index           INTEGER NOT NULL CHECK (quarter_index BETWEEN 1 AND 4),
    avg_hr                  REAL,
    avg_pace_s_per_km       REAL,
    avg_cadence_spm         REAL,
    avg_gct_ms              REAL,
    avg_vo_mm               REAL,
    avg_grade_pct           REAL,
    PRIMARY KEY (activity_id, quarter_index),
    FOREIGN KEY (activity_id) REFERENCES activities(id) ON DELETE CASCADE
);

-- 6. activity_stream_blobs (gzipped columnar arrays)
CREATE TABLE activity_stream_blobs (
    activity_id             TEXT PRIMARY KEY,
    sample_interval_s       INTEGER NOT NULL,      -- 1 or 5
    codec                   TEXT NOT NULL,         -- GZIP_COL_F32_V1
    blob                    BLOB NOT NULL,
    FOREIGN KEY (activity_id) REFERENCES activities(id) ON DELETE CASCADE
);

-- 7. daily_wellness
CREATE TABLE daily_wellness (
    local_date              TEXT PRIMARY KEY,      -- YYYY-MM-DD
    sleep_score             INTEGER,
    sleep_duration_s        INTEGER,
    hrv_nightly_ms          REAL,
    hrv_7d_avg_ms           REAL,
    hrv_baseline_low        REAL,
    hrv_baseline_high       REAL,
    resting_hr              INTEGER,
    stress_avg              INTEGER,
    body_battery_high       INTEGER,
    garmin_readiness        INTEGER,               -- 0..100 when available
    readiness_composite     INTEGER,               -- Engine-computed 0..100 fallback
    readiness_band          TEXT,                  -- READY | CAUTION | REST
    illness_injury_manual   INTEGER NOT NULL DEFAULT 0
);

-- 8. daily_load_series (materialised daily series powering Vico 3.4.0 charts)
CREATE TABLE daily_load_series (
    local_date              TEXT PRIMARY KEY,
    engine_load_raw         REAL NOT NULL DEFAULT 0,
    engine_abs_factor       REAL NOT NULL DEFAULT 1.0,  -- Readiness caution factor [0.90..1.15]
    chassis_load            REAL NOT NULL DEFAULT 0,
    engine_ctl              REAL NOT NULL DEFAULT 0,    -- 42d EMA
    engine_atl              REAL NOT NULL DEFAULT 0,    -- 7d EMA
    engine_atl_eff          REAL NOT NULL DEFAULT 0,    -- Readiness-adjusted acute curve (dotted overlay)
    engine_tsb_entering     REAL NOT NULL DEFAULT 0,    -- Yesterday CTL - Yesterday ATL
    engine_tsb_eod          REAL NOT NULL DEFAULT 0,    -- Today CTL - Today ATL
    chassis_ctl             REAL NOT NULL DEFAULT 0,    -- 28d EMA
    chassis_atl             REAL NOT NULL DEFAULT 0,    -- 7d EMA
    chassis_tsb_entering    REAL NOT NULL DEFAULT 0,
    chassis_tsb_eod         REAL NOT NULL DEFAULT 0,
    acwr_engine             REAL,                       -- NULL if engine_ctl < 15
    acwr_chassis            REAL,                       -- NULL if chassis_ctl < 15
    low_aer_28d             REAL NOT NULL DEFAULT 0,
    high_aer_28d            REAL NOT NULL DEFAULT 0,
    anaer_28d               REAL NOT NULL DEFAULT 0,
    mismatch_state          TEXT NOT NULL DEFAULT 'INSUFFICIENT_DATA',
    baseline_confidence     TEXT NOT NULL DEFAULT 'LOW', -- LOW (<14d) | MED (14-27d) | HIGH (28d+)
    maf_pace_s_per_km       REAL
);

-- 9. training_plans
CREATE TABLE training_plans (
    id                      TEXT PRIMARY KEY,
    method_id               TEXT NOT NULL,
    phase_json              TEXT NOT NULL,         -- Base/Build/Peak/Taper boundaries
    start_local_date        TEXT NOT NULL,
    end_local_date          TEXT NOT NULL,
    microcycle_length_days  INTEGER NOT NULL,
    is_active               INTEGER NOT NULL DEFAULT 1
);

-- 10. planned_workouts (Rolling Smart Queue workouts, incl. Step 2.7 event phases)
CREATE TABLE planned_workouts (
    id                      TEXT PRIMARY KEY,
    plan_id                 TEXT NOT NULL,
    microcycle_index        INTEGER NOT NULL,
    sequence_order          INTEGER NOT NULL,
    is_deload_cycle         INTEGER NOT NULL DEFAULT 0,
    phase                   TEXT NOT NULL,         -- BASE | BUILD | PEAK | B_BIG_WEEK | TAPER | RACE | POST_RACE_RECOVERY | REVERSE_TAPER | TEST_DAY
    scheduled_local_date    TEXT,                  -- Nullable when floating in Smart Queue
    title                   TEXT NOT NULL,
    rationale_code          TEXT NOT NULL,         -- Links to deterministic explanation template
    target_bucket           TEXT NOT NULL,         -- LOW_AER | HIGH_AER | ANAEROBIC | RECOVERY | CROSS
    target_system           TEXT NOT NULL,         -- HR_LTHR | HR_MAX | RUN_WALK | PACE_VDOT
    steps_json              TEXT NOT NULL,         -- Canonical steps -> Training API JSON / .FIT
    expected_engine_load    REAL NOT NULL,
    expected_chassis_load   REAL NOT NULL,
    status                  TEXT NOT NULL,         -- QUEUED | PUSHED | COMPLETED | PIVOTED | SKIPPED
    pivoted_from_id         TEXT,
    pivot_reason_code       TEXT,
    garmin_workout_id       TEXT,
    linked_activity_id      TEXT,
    linked_event_id         TEXT,                  -- Nullable FK -> race_events.id (Step 2.7)
    FOREIGN KEY (plan_id) REFERENCES training_plans(id) ON DELETE CASCADE,
    FOREIGN KEY (linked_event_id) REFERENCES race_events(id) ON DELETE SET NULL
);
CREATE INDEX idx_planned_status_date ON planned_workouts (plan_id, status, scheduled_local_date);

-- 11. insight_flashcards
CREATE TABLE insight_flashcards (
    id                      TEXT PRIMARY KEY,
    created_local_date      TEXT NOT NULL,
    persona_track           TEXT NOT NULL,
    category                TEXT NOT NULL,         -- MISMATCH | DECOUPLING | MAF | DYNAMICS | PIVOT | MYTH
    severity                TEXT NOT NULL,         -- INFO | TIP | CAUTION | ALERT
    metric_snapshot_json    TEXT NOT NULL,         -- Exact immutable numbers read by templates/LLM
    template_headline       TEXT NOT NULL,
    template_body           TEXT NOT NULL,
    narrator_override_body  TEXT,                  -- Populated ONLY when CoachNarrator flag enabled
    narrator_model_tag      TEXT,
    dismissed               INTEGER NOT NULL DEFAULT 0
);

-- 12. sync_state
CREATE TABLE sync_state (
    id                      INTEGER PRIMARY KEY CHECK (id = 1),
    last_pull_utc           INTEGER,
    last_recompute_date     TEXT,
    earliest_dirty_date     TEXT,
    imported_fit_count      INTEGER NOT NULL DEFAULT 0
);

-- 13. race_events (Step 2.7 — authoritative event calendar)
CREATE TABLE race_events (
    id                      TEXT PRIMARY KEY,          -- UUIDv4
    plan_id                 TEXT,                      -- FK to training_plans.id
    name                    TEXT NOT NULL,
    event_date_local        TEXT NOT NULL,             -- YYYY-MM-DD (local event date)
    distance_m              INTEGER NOT NULL,
    elevation_gain_m        REAL,
    sport_key               TEXT NOT NULL DEFAULT 'ROAD_RUN', -- ROAD_RUN | TRAIL_RUN | TRACK
    priority                TEXT NOT NULL,             -- PRIMARY_A | SECONDARY_B | SOCIAL_C
    b_mode                  TEXT,                      -- TRAIN_THROUGH | MINI_TAPER (NULL unless SECONDARY_B)
    goal_time_s             INTEGER,
    source                  TEXT NOT NULL DEFAULT 'MANUAL', -- MANUAL | ICS_IMPORT | GPX_COURSE | GARMIN_SYNC
    garmin_event_ref        TEXT,                      -- Reserved if Starter portal confirms event read API
    taper_days_computed     INTEGER NOT NULL,
    taper_days_override     INTEGER,
    recovery_days_computed  INTEGER NOT NULL,
    recovery_days_override  INTEGER,
    status                  TEXT NOT NULL DEFAULT 'UPCOMING', -- UPCOMING | COMPLETED | CANCELLED
    linked_activity_id      TEXT,                      -- Populated on post-race match
    post_race_recal_flag    INTEGER NOT NULL DEFAULT 0,
    FOREIGN KEY (plan_id) REFERENCES training_plans(id) ON DELETE SET NULL,
    FOREIGN KEY (sport_key) REFERENCES sport_multipliers(sport_key)
);
CREATE INDEX idx_race_events_date ON race_events (status, event_date_local);

-- 14. fitness_test_results (Step 2.8)
CREATE TABLE fitness_test_results (
    id                      TEXT PRIMARY KEY,          -- UUIDv4
    test_type               TEXT NOT NULL,             -- BRONCO | TT_5K | RUN_2_4K | COOPER_12M | BEEP_20M | MAF_5K | MAGIC_MILE | SPRINT_400M | TT_1K
    performed_local_date    TEXT NOT NULL,             -- YYYY-MM-DD
    linked_activity_id      TEXT,                      -- Nullable FK -> activities.id
    finish_time_s           REAL,                      -- BRONCO, TT_5K, RUN_2_4K, MAGIC_MILE, SPRINT_400M, TT_1K
    distance_m              REAL,                      -- COOPER_12M or measured course distance
    beep_level              INTEGER,                   -- BEEP_20M
    beep_shuttle            INTEGER,                   -- BEEP_20M
    avg_hr_bpm              REAL,                      -- MAF_5K or test avg HR
    splits_json             TEXT,                      -- e.g. Bronco 15 taps / 5 rounds, MAF 1 km splits
    estimated_vo2max        REAL,                      -- Nullable (NULL for 400m / speed-only)
    estimated_vdot          REAL,
    turn_adjusted_speed_mps REAL,                      -- Bronco: 1200 / (finish_time_s - 20.3)
    noise_flag              INTEGER NOT NULL DEFAULT 0,-- 1 if Bronco delta < 2.4% vs prior test
    surface                 TEXT NOT NULL DEFAULT 'ROAD', -- ROAD | TRACK | GRASS | TURF_4G | TRAIL | TREADMILL
    footwear_note           TEXT,
    temp_c                  REAL,
    wind_note               TEXT,
    notes                   TEXT,
    FOREIGN KEY (linked_activity_id) REFERENCES activities(id) ON DELETE SET NULL
);
CREATE INDEX idx_tests_type_date ON fitness_test_results (test_type, performed_local_date DESC);

-- 15. personal_records (Step 2.8)
CREATE TABLE personal_records (
    id                      TEXT PRIMARY KEY,          -- UUIDv4
    record_key              TEXT NOT NULL,             -- D_400M | D_1K | D_1MI | D_2_4K | D_5K | D_10K | D_15K | D_HM | D_30K | D_MARATHON | CUSTOM | MAX_DIST_M | MAX_DUR_S | MAX_ELEV_M | MAX_7D_KM
    custom_distance_m       REAL,                      -- Only when record_key = 'CUSTOM'
    value_numeric           REAL NOT NULL,             -- Seconds for time PBs; metres / seconds / km for lifetime records
    date_precision          TEXT NOT NULL DEFAULT 'EXACT', -- EXACT | MONTH | YEAR
    date_label              TEXT NOT NULL,             -- "2026-12-20" | "2021-05" | "2019"
    sort_epoch_utc          INTEGER NOT NULL,          -- First day of month/year for partial dates
    entry_kind              TEXT NOT NULL,             -- OFFICIAL_RACE | TRAINING_SEGMENT | MANUAL | TEST_RESULT
    surface                 TEXT NOT NULL DEFAULT 'ROAD', -- ROAD | TRACK | TRAIL | TREADMILL | NET_DOWNHILL
    event_or_route_name     TEXT,
    linked_activity_id      TEXT,
    status                  TEXT NOT NULL DEFAULT 'CONFIRMED', -- CONFIRMED | CANDIDATE | IGNORED
    is_gps_suspect          INTEGER NOT NULL DEFAULT 0,
    is_current_anchor       INTEGER NOT NULL DEFAULT 0, -- User-opted recent best for VDOT/pace check
    notes                   TEXT,
    FOREIGN KEY (linked_activity_id) REFERENCES activities(id) ON DELETE SET NULL
);
CREATE INDEX idx_records_key_status ON personal_records (record_key, status, value_numeric ASC);

-- 16. test_schedules (Step 2.8)
CREATE TABLE test_schedules (
    test_type               TEXT PRIMARY KEY,
    enabled                 INTEGER NOT NULL DEFAULT 1,
    retest_interval_days    INTEGER NOT NULL,          -- Defaults 42–56 d
    last_reminded_date      TEXT
);
```

## 1.4 Default Seed Rows (`sport_multipliers`)

All weights are editable heuristics seeded on first DB creation:

| `sport_key` | `engine_weight` | `chassis_weight` | `default_surface_factor` | `counts_as_run_km` |
|---|---:|---:|---:|---:|
| `ROAD_RUN` | `1.00` | `1.00` | `1.00` | `1` |
| `TRAIL_RUN` | `1.00` | `1.15` | `1.08` | `1` |
| `TRACK` | `1.00` | `0.90` | `0.95` | `1` |
| `TREADMILL` | `1.00` | `0.95` | `0.96` | `1` |
| `CYCLING` | `0.90` | `0.30` | `1.00` | `0` |
| `FIELD_SPORT` | `0.85` | `0.85` | `0.94` | `0` |
| `GYM_LEGS` | `0.55` | `0.75` | `1.00` | `0` |
| `HIKE_WALK` | `0.75` | `0.30` | `1.00` | `0` |
| `SWIM` | `0.80` | `0.00` | `1.00` | `0` |