-- Minimal mapping between app install key and encrypted Garmin OAuth credentials.
-- Never stores user name, email, GPS tracks, or computed training history.
CREATE TABLE IF NOT EXISTS athlete_links (
    athlete_key        TEXT PRIMARY KEY,
    garmin_user_id     TEXT UNIQUE NOT NULL,
    app_token_hash     TEXT UNIQUE,
    consent_version    TEXT,
    oauth_version      TEXT NOT NULL DEFAULT 'OAUTH2_PKCE',
    token_ciphertext   BLOB NOT NULL,
    token_iv           BLOB NOT NULL,
    token_expires_utc  INTEGER NOT NULL,
    created_utc        INTEGER NOT NULL,
    revoked_utc        INTEGER
);

-- Transient ingress inbox. Rows are deleted ONLY after the Android client sends ACK.
CREATE TABLE IF NOT EXISTS relay_events (
    event_id           TEXT PRIMARY KEY,
    athlete_key        TEXT NOT NULL,
    event_type         TEXT NOT NULL,
    garmin_ref_id      TEXT,
    payload_json       TEXT,
    r2_object_key      TEXT,
    received_utc       INTEGER NOT NULL,
    acked_utc          INTEGER,
    FOREIGN KEY (athlete_key) REFERENCES athlete_links(athlete_key)
);

-- Covering index for phone delta pulls + cleanup sweeps
CREATE INDEX IF NOT EXISTS idx_relay_unacked ON relay_events (athlete_key, acked_utc, received_utc);

-- Idempotent outbound workout push audit (prevents double-pushing on retries)
CREATE TABLE IF NOT EXISTS workout_push_log (
    client_workout_id  TEXT PRIMARY KEY,
    athlete_key        TEXT NOT NULL,
    garmin_workout_id  TEXT,
    scheduled_date     TEXT NOT NULL,
    status             TEXT NOT NULL,
    http_status        INTEGER,
    updated_utc        INTEGER NOT NULL,
    FOREIGN KEY (athlete_key) REFERENCES athlete_links(athlete_key)
);

CREATE INDEX IF NOT EXISTS idx_push_athlete_date ON workout_push_log (athlete_key, scheduled_date);

-- Optional feature-flagged daily rate counter for CoachNarrator proxy abuse control
CREATE TABLE IF NOT EXISTS narrator_usage (
    athlete_key        TEXT NOT NULL,
    utc_day            TEXT NOT NULL,
    call_count         INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (athlete_key, utc_day)
);
