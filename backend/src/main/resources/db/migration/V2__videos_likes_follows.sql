-- Videos move from files-on-disk metadata into the database. The video files stay on disk.
-- (Videos uploaded in steps 1 and 2 have no owner, so they are not imported.)
CREATE TABLE videos (
    id           UUID         PRIMARY KEY,
    owner_id     UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    title        VARCHAR(100) NOT NULL,
    content_type VARCHAR(20)  NOT NULL,
    status       VARCHAR(12)  NOT NULL DEFAULT 'PROCESSING'
                              CHECK (status IN ('PROCESSING', 'READY', 'FAILED')),
    uploaded_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- The feed reads the newest READY videos first; ties are broken by id.
CREATE INDEX videos_feed_idx ON videos (uploaded_at DESC, id DESC) WHERE status = 'READY';
CREATE INDEX videos_owner_idx ON videos (owner_id, uploaded_at DESC);
-- Startup recovery looks for unfinished work.
CREATE INDEX videos_processing_idx ON videos (uploaded_at) WHERE status = 'PROCESSING';

-- One like per user per video: the primary key makes a double like impossible.
CREATE TABLE likes (
    user_id    UUID        NOT NULL REFERENCES users (id)  ON DELETE CASCADE,
    video_id   UUID        NOT NULL REFERENCES videos (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, video_id)
);
CREATE INDEX likes_video_idx ON likes (video_id);

CREATE TABLE follows (
    follower_id UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    followee_id UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (follower_id, followee_id),
    CHECK (follower_id <> followee_id)
);
CREATE INDEX follows_followee_idx ON follows (followee_id);
