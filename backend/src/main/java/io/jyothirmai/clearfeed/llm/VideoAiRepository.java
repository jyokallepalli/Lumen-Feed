package io.jyothirmai.clearfeed.llm;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Keeps each video's suggested title and tags (one row per video; running the step again overwrites it). */
public class VideoAiRepository {
    private final JdbcClient jdbc;

    public VideoAiRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns false if the video no longer exists. */
    public boolean save(UUID videoId, Description description) {
        return jdbc.sql("""
                        INSERT INTO video_ai (video_id, suggested_title, tags, provider)
                        SELECT CAST(:id AS UUID), :title, :tags, :provider WHERE EXISTS (SELECT 1 FROM videos WHERE id = CAST(:id AS UUID))
                        ON CONFLICT (video_id) DO UPDATE
                           SET suggested_title = EXCLUDED.suggested_title, tags = EXCLUDED.tags,
                               provider = EXCLUDED.provider, created_at = now()""")
                .param("id", videoId)
                .param("title", description.title())
                .param("tags", String.join(",", description.tags()))
                .param("provider", description.provider())
                .update() > 0;
    }

    public Optional<Description> find(UUID videoId) {
        return jdbc.sql("SELECT suggested_title, tags, provider FROM video_ai WHERE video_id = :id")
                .param("id", videoId)
                .query((rs, row) -> new Description(rs.getString("suggested_title"),
                        List.copyOf(Arrays.asList(rs.getString("tags").split(","))), rs.getString("provider")))
                .optional();
    }

}
