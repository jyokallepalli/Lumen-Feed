-- Topics a person wants more or less of. A topic is one of the tags written for videos (see video_ai).
CREATE TABLE topic_prefs (
    user_id    UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    topic      VARCHAR(24) NOT NULL,
    weight     SMALLINT    NOT NULL CHECK (weight IN (-1, 1)),   -- 1 = more of this, -1 = less of this
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, topic)
);

CREATE TABLE comments (
    id         UUID         PRIMARY KEY,
    video_id   UUID         NOT NULL REFERENCES videos (id) ON DELETE CASCADE,
    user_id    UUID         NOT NULL REFERENCES users (id)  ON DELETE CASCADE,
    body       VARCHAR(300) NOT NULL CHECK (length(btrim(body)) > 0),
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX comments_video_idx ON comments (video_id, created_at DESC, id DESC);
