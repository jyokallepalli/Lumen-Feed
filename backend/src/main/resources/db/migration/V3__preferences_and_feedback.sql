-- How much each person wants each signal to count in their "For you" feed (0 = ignore, 100 = max).
CREATE TABLE user_preferences (
    user_id    UUID        PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    recency    SMALLINT    NOT NULL CHECK (recency    BETWEEN 0 AND 100),
    popularity SMALLINT    NOT NULL CHECK (popularity BETWEEN 0 AND 100),
    following  SMALLINT    NOT NULL CHECK (following  BETWEEN 0 AND 100),
    discovery  SMALLINT    NOT NULL CHECK (discovery  BETWEEN 0 AND 100),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- "Less like this": the video disappears for this person and its creator is ranked lower.
-- owner_id is stored here so the feed can count feedback per creator without a join.
CREATE TABLE feed_feedback (
    user_id    UUID        NOT NULL REFERENCES users (id)  ON DELETE CASCADE,
    video_id   UUID        NOT NULL REFERENCES videos (id) ON DELETE CASCADE,
    owner_id   UUID        NOT NULL REFERENCES users (id)  ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, video_id)
);
CREATE INDEX feed_feedback_owner_idx ON feed_feedback (user_id, owner_id);
