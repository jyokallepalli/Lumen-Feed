package io.jyothirmai.clearfeed;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

public class FeedRepository {
    /** Stands in for "nobody is logged in". No real user has this id, so it matches no likes or follows. */
    private static final UUID NOBODY = new UUID(0, 0);

    private static final RowMapper<FeedItem> MAPPER = (rs, row) -> new FeedItem(
            rs.getObject("id", UUID.class),
            rs.getString("title"),
            rs.getObject("owner_id", UUID.class),
            rs.getString("owner_username"),
            rs.getObject("uploaded_at", OffsetDateTime.class).toInstant(),
            rs.getLong("like_count"),
            rs.getBoolean("liked_by_me"),
            rs.getBoolean("following_owner"),
            List.of(),
            rs.getLong("views"));

    private final JdbcClient jdbc;

    public FeedRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * The next page of READY videos, newest first. "after" is the last video of the previous
     * page: the page continues just below it (keyset paging, which stays fast and never skips
     * or repeats videos when new ones arrive, unlike OFFSET).
     */
    public List<FeedItem> page(UUID viewer, boolean followingOnly, UUID after, int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT v.id, v.title, v.owner_id, u.username AS owner_username, v.uploaded_at,
                       (SELECT count(*) FROM likes l WHERE l.video_id = v.id) AS like_count,
                       EXISTS (SELECT 1 FROM likes l
                               WHERE l.video_id = v.id AND l.user_id = :viewer) AS liked_by_me,
                       EXISTS (SELECT 1 FROM follows f
                               WHERE f.follower_id = :viewer AND f.followee_id = v.owner_id) AS following_owner,
                       COALESCE(vs.views, 0) AS views
                FROM videos v
                JOIN users u ON u.id = v.owner_id
                LEFT JOIN video_stats vs ON vs.video_id = v.id
                WHERE v.status = 'READY'
                """);
        if (followingOnly) {
            sql.append(" AND v.owner_id IN (SELECT followee_id FROM follows WHERE follower_id = :viewer)\n");
        }
        if (after != null) {
            sql.append(" AND (v.uploaded_at, v.id) < (SELECT uploaded_at, id FROM videos WHERE id = :after)\n");
        }
        sql.append(" ORDER BY v.uploaded_at DESC, v.id DESC LIMIT :limit");

        JdbcClient.StatementSpec spec = jdbc.sql(sql.toString())
                .param("viewer", viewer == null ? NOBODY : viewer)
                .param("limit", limit);
        if (after != null) {
            spec = spec.param("after", after);
        }
        return spec.query(MAPPER).list();
    }

    /** How many of the newest videos the ranked feed considers. */
    static final int POOL_SIZE = 200;

    /**
     * The newest READY videos this viewer has not hidden, each with how often they asked for
     * less from its creator. The ranker orders them; ranking in Java keeps the rules testable.
     */
    public List<FeedRanker.Candidate> candidates(UUID viewer) {
        return jdbc.sql("""
                        SELECT v.id, v.title, v.owner_id, u.username AS owner_username, v.uploaded_at,
                               (SELECT count(*) FROM likes l WHERE l.video_id = v.id) AS like_count,
                               EXISTS (SELECT 1 FROM likes l
                                       WHERE l.video_id = v.id AND l.user_id = :viewer) AS liked_by_me,
                               EXISTS (SELECT 1 FROM follows f
                                       WHERE f.follower_id = :viewer AND f.followee_id = v.owner_id) AS following_owner,
                               (SELECT count(*) FROM feed_feedback ff
                                WHERE ff.user_id = :viewer AND ff.owner_id = v.owner_id) AS less_from_owner,
                               COALESCE(vs.views, 0) AS views
                        FROM videos v
                        JOIN users u ON u.id = v.owner_id
                        LEFT JOIN video_stats vs ON vs.video_id = v.id
                        WHERE v.status = 'READY'
                          AND NOT EXISTS (SELECT 1 FROM feed_feedback ff
                                          WHERE ff.user_id = :viewer AND ff.video_id = v.id)
                        ORDER BY v.uploaded_at DESC, v.id DESC
                        LIMIT :pool
                        """)
                .param("viewer", viewer == null ? NOBODY : viewer)
                .param("pool", POOL_SIZE)
                .query((rs, row) -> new FeedRanker.Candidate(MAPPER.mapRow(rs, row), rs.getInt("less_from_owner")))
                .list();
    }
}
