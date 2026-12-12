package io.jyothirmai.clearfeed;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The topics (video tags) each person asked for more or less of. */
public class TopicRepository {
    public record TopicCount(String topic, long videos) { }

    private final JdbcClient jdbc;

    public TopicRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** topic -> 1 (more) or -1 (less). */
    public Map<String, Integer> weights(UUID userId) {
        Map<String, Integer> result = new HashMap<>();
        jdbc.sql("SELECT topic, weight FROM topic_prefs WHERE user_id = :user")
                .param("user", userId)
                .query((rs, row) -> {
                    result.put(rs.getString("topic"), rs.getInt("weight"));
                    return null;
                })
                .list();
        return result;
    }

    /** Saying it twice, or changing your mind, just overwrites. */
    public void set(UUID userId, String topic, int weight) {
        jdbc.sql("""
                        INSERT INTO topic_prefs (user_id, topic, weight) VALUES (:user, :topic, :weight)
                        ON CONFLICT (user_id, topic) DO UPDATE SET weight = EXCLUDED.weight, updated_at = now()""")
                .param("user", userId).param("topic", topic).param("weight", weight)
                .update();
    }

    public void remove(UUID userId, String topic) {
        jdbc.sql("DELETE FROM topic_prefs WHERE user_id = :user AND topic = :topic")
                .param("user", userId).param("topic", topic).update();
    }

    /** The topics used by the most finished videos, to offer as choices. */
    public List<TopicCount> popular(int limit) {
        return jdbc.sql("""
                        SELECT t AS topic, count(*) AS videos
                        FROM video_ai a
                        JOIN videos v ON v.id = a.video_id AND v.status = 'READY',
                             unnest(string_to_array(a.tags, ',')) AS t
                        WHERE t <> ''
                        GROUP BY t
                        ORDER BY count(*) DESC, t
                        LIMIT :limit""")
                .param("limit", limit)
                .query((rs, row) -> new TopicCount(rs.getString("topic"), rs.getLong("videos")))
                .list();
    }
}
