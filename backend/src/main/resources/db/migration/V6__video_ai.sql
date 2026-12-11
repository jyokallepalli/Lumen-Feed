-- A suggested title and tags for each video, written by the "describe" step of the upload pipeline.
CREATE TABLE video_ai (
    video_id        UUID         PRIMARY KEY REFERENCES videos (id) ON DELETE CASCADE,
    suggested_title VARCHAR(100) NOT NULL,
    tags            TEXT         NOT NULL,   -- comma separated; tags never contain commas
    provider        VARCHAR(30)  NOT NULL,   -- which model wrote them ("local" = the built-in rules)
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
