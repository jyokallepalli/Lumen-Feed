package io.jyothirmai.clearfeed;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Likes, follows and profile numbers. */
public class SocialRepository {
    public record LikeState(boolean liked, long likeCount) { }

    public record Profile(UUID id, String username, long followers, long following, boolean followedByMe) { }

    private static final UUID NOBODY = new UUID(0, 0);

    private static final RowMapper<Profile> PROFILE = (rs, row) -> new Profile(
            rs.getObject("id", UUID.class),
            rs.getString("username"),
            rs.getLong("followers"),
            rs.getLong("following"),
            rs.getBoolean("followed_by_me"));

    private final JdbcClient jdbc;

    public SocialRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Liking twice is not an error: the second insert does nothing. */
    public LikeState like(UUID userId, UUID videoId) {
        jdbc.sql("INSERT INTO likes (user_id, video_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(userId, videoId).update();
        return new LikeState(true, likeCount(videoId));
    }

    public LikeState unlike(UUID userId, UUID videoId) {
        jdbc.sql("DELETE FROM likes WHERE user_id = ? AND video_id = ?").params(userId, videoId).update();
        return new LikeState(false, likeCount(videoId));
    }

    private long likeCount(UUID videoId) {
        return jdbc.sql("SELECT count(*) FROM likes WHERE video_id = ?").param(videoId).query(Long.class).single();
    }

    public void follow(UUID followerId, UUID followeeId) {
        jdbc.sql("INSERT INTO follows (follower_id, followee_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(followerId, followeeId).update();
    }

    public void unfollow(UUID followerId, UUID followeeId) {
        jdbc.sql("DELETE FROM follows WHERE follower_id = ? AND followee_id = ?")
                .params(followerId, followeeId).update();
    }

    public Optional<Profile> profile(String username, UUID viewer) {
        return jdbc.sql("""
                        SELECT u.id, u.username,
                               (SELECT count(*) FROM follows WHERE followee_id = u.id) AS followers,
                               (SELECT count(*) FROM follows WHERE follower_id = u.id) AS following,
                               EXISTS (SELECT 1 FROM follows
                                       WHERE follower_id = :viewer AND followee_id = u.id) AS followed_by_me
                        FROM users u WHERE u.username = :username
                        """)
                .param("viewer", viewer == null ? NOBODY : viewer)
                .param("username", username)
                .query(PROFILE)
                .optional();
    }
}
