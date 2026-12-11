package io.jyothirmai.clearfeed;

import org.springframework.jdbc.core.simple.JdbcClient;

/** Writes view counts. One statement does everything, so it is atomic without a transaction. */
public class VideoStatsRepository {
    private final JdbcClient jdbc;

    public VideoStatsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Counts the view unless this event id was already counted (a repeated Kafka delivery) or
     * the video no longer exists. Returns true if a view was added.
     */
    public boolean record(ViewEvent event) {
        return jdbc.sql("""
                        WITH first_time AS (
                            INSERT INTO processed_events (event_id) VALUES (CAST(:event AS uuid))
                            ON CONFLICT DO NOTHING
                            RETURNING event_id)
                        INSERT INTO video_stats (video_id, views)
                        SELECT CAST(:video AS uuid), 1 FROM first_time
                        WHERE EXISTS (SELECT 1 FROM videos WHERE id = CAST(:video AS uuid))
                        ON CONFLICT (video_id) DO UPDATE SET views = video_stats.views + 1
                        """)
                .param("event", event.id())
                .param("video", event.videoId())
                .update() > 0;
    }
}
