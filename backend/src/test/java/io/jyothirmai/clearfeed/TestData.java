package io.jyothirmai.clearfeed;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Direct database setup for API tests: a finished video with an age, and its tags. */
final class TestData {
    private TestData() { }

    static UUID video(JdbcClient jdbc, String ownerUsername, String title, int ageSeconds, String status) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO videos (id, owner_id, title, content_type, status, uploaded_at)
                VALUES (?, (SELECT id FROM users WHERE username = ?), ?, 'video/mp4', ?, ?)
                """)
                .params(id, ownerUsername, title, status, OffsetDateTime.now().minusSeconds(ageSeconds))
                .update();
        return id;
    }

    static UUID readyVideo(JdbcClient jdbc, String ownerUsername, String title, int ageSeconds) {
        return video(jdbc, ownerUsername, title, ageSeconds, "READY");
    }

    /** Comma separated, like the describe step writes them. */
    static void tags(JdbcClient jdbc, UUID videoId, String tags) {
        jdbc.sql("INSERT INTO video_ai (video_id, suggested_title, tags, provider) VALUES (?, 'Suggested', ?, 'local')")
                .params(videoId, tags)
                .update();
    }
}
