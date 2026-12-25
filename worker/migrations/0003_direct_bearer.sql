-- Per-device 256-bit bearer tokens for hardened Direct Garmin Relay sessions.
CREATE TABLE IF NOT EXISTS direct_session_tokens (
    app_user_id      TEXT PRIMARY KEY,
    token_hash       TEXT NOT NULL,
    pending_token_ct TEXT,
    claimed_at       INTEGER,
    created_at       INTEGER NOT NULL
);
