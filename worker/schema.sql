-- StrideSync Garmin Connect OAuth 2.0 PKCE & Webhook Relay schema (D1)

CREATE TABLE IF NOT EXISTS oauth_states (
    state         TEXT PRIMARY KEY,
    code_verifier TEXT NOT NULL,
    app_user_id   TEXT NOT NULL,
    created_at    INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS garmin_connections (
    app_user_id    TEXT PRIMARY KEY,
    garmin_user_id TEXT NOT NULL,
    access_token   TEXT NOT NULL,
    refresh_token  TEXT,
    expires_at     INTEGER NOT NULL,
    updated_at     INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_garmin_connections_garmin_user_id
    ON garmin_connections (garmin_user_id);

CREATE TABLE IF NOT EXISTS garmin_activities (
    summary_id         TEXT PRIMARY KEY,
    garmin_user_id     TEXT NOT NULL,
    activity_type      TEXT,
    start_time_seconds INTEGER,
    duration_seconds   INTEGER,
    distance_meters    REAL,
    avg_hr             REAL,
    raw_json           TEXT NOT NULL,
    r2_fit_key         TEXT,
    received_at        INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_garmin_activities_user_start
    ON garmin_activities (garmin_user_id, start_time_seconds DESC);

CREATE INDEX IF NOT EXISTS idx_garmin_activities_user_received
    ON garmin_activities (garmin_user_id, received_at DESC);

CREATE TABLE IF NOT EXISTS direct_workout_pushes (
    client_workout_id  TEXT PRIMARY KEY,
    app_user_id        TEXT NOT NULL,
    garmin_workout_id  TEXT,
    garmin_schedule_id TEXT,
    scheduled_date     TEXT NOT NULL,
    status             TEXT NOT NULL,
    http_status        INTEGER,
    updated_utc        INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_direct_workout_pushes_user_date
    ON direct_workout_pushes (app_user_id, scheduled_date);

CREATE TABLE IF NOT EXISTS garmin_wellness (
    garmin_user_id    TEXT NOT NULL,
    calendar_date     TEXT NOT NULL,
    resting_hr        INTEGER,
    stress_avg        INTEGER,
    body_battery_high INTEGER,
    sleep_score       INTEGER,
    sleep_duration_s  INTEGER,
    hrv_nightly_ms    REAL,
    hrv_7d_avg_ms     REAL,
    raw_json          TEXT NOT NULL,
    updated_at        INTEGER NOT NULL,
    PRIMARY KEY (garmin_user_id, calendar_date)
);

CREATE TABLE IF NOT EXISTS direct_session_tokens (
    app_user_id      TEXT PRIMARY KEY,
    token_hash       TEXT NOT NULL,
    pending_token_ct TEXT,
    claimed_at       INTEGER,
    created_at       INTEGER NOT NULL
);

