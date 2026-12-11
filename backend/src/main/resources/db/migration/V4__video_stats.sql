-- View counts, written by the Kafka consumer (never by the web request that played the video).
CREATE TABLE video_stats (
    video_id UUID   PRIMARY KEY REFERENCES videos (id) ON DELETE CASCADE,
    views    BIGINT NOT NULL DEFAULT 0 CHECK (views >= 0)
);

-- Kafka delivers each event at least once, so the same event can arrive twice (after a crash or
-- a rebalance). Each event id is recorded here in the same statement that counts the view, so a
-- repeat does nothing.
CREATE TABLE processed_events (
    event_id   UUID        PRIMARY KEY,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
