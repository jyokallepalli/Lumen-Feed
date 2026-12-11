package io.jyothirmai.clearfeed;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Each person's feed sliders, and the videos they asked for less of. */
public class PreferenceRepository {
    private final JdbcClient jdbc;

    public PreferenceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Saved sliders, or the defaults for someone who never touched them. */
    public FeedRanker.Prefs get(UUID userId) {
        return jdbc.sql("SELECT recency, popularity, following, discovery FROM user_preferences WHERE user_id = ?")
                .param(userId)
                .query((rs, row) -> new FeedRanker.Prefs(
                        rs.getInt("recency"), rs.getInt("popularity"), rs.getInt("following"), rs.getInt("discovery")))
                .optional()
                .orElse(FeedRanker.Prefs.DEFAULT);
    }

    public FeedRanker.Prefs save(UUID userId, FeedRanker.Prefs prefs) {
        jdbc.sql("""
                        INSERT INTO user_preferences (user_id, recency, popularity, following, discovery)
                        VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT (user_id) DO UPDATE SET
                            recency = EXCLUDED.recency, popularity = EXCLUDED.popularity,
                            following = EXCLUDED.following, discovery = EXCLUDED.discovery,
                            updated_at = now()
                        """)
                .params(userId, prefs.recency(), prefs.popularity(), prefs.following(), prefs.discovery())
                .update();
        return prefs;
    }

    /** "Less like this". Saying it twice changes nothing. */
    public void lessLikeThis(UUID userId, UUID videoId, UUID ownerId) {
        jdbc.sql("INSERT INTO feed_feedback (user_id, video_id, owner_id) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
                .params(userId, videoId, ownerId).update();
    }

    /** Undo. */
    public void undoLessLikeThis(UUID userId, UUID videoId) {
        jdbc.sql("DELETE FROM feed_feedback WHERE user_id = ? AND video_id = ?").params(userId, videoId).update();
    }
}
