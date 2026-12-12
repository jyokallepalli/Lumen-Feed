package io.jyothirmai.clearfeed;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

public class CommentRepository {
    /** One comment, with whether the person looking wrote it (so the page can offer "Delete"). */
    public record Comment(UUID id, String username, String body, Instant createdAt, boolean mine) { }

    private static final UUID NOBODY = new UUID(0, 0);

    private final JdbcClient jdbc;

    public CommentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static RowMapper<Comment> mapper() {
        return (rs, row) -> new Comment(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("body"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getBoolean("mine"));
    }

    /** Newest first. */
    public List<Comment> list(UUID videoId, UUID viewer, int limit) {
        return jdbc.sql("""
                        SELECT c.id, u.username, c.body, c.created_at, (c.user_id = :viewer) AS mine
                        FROM comments c JOIN users u ON u.id = c.user_id
                        WHERE c.video_id = :video
                        ORDER BY c.created_at DESC, c.id DESC
                        LIMIT :limit""")
                .param("video", videoId)
                .param("viewer", viewer == null ? NOBODY : viewer)
                .param("limit", limit)
                .query(mapper())
                .list();
    }

    public Comment add(UUID videoId, UUID userId, String body) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO comments (id, video_id, user_id, body) VALUES (:id, :video, :user, :body)")
                .param("id", id).param("video", videoId).param("user", userId).param("body", body)
                .update();
        return jdbc.sql("""
                        SELECT c.id, u.username, c.body, c.created_at, true AS mine
                        FROM comments c JOIN users u ON u.id = c.user_id WHERE c.id = :id""")
                .param("id", id)
                .query(mapper())
                .single();
    }

    /** Only the author can delete. Returns false if there is no such comment of theirs. */
    public boolean delete(UUID commentId, UUID userId) {
        return jdbc.sql("DELETE FROM comments WHERE id = :id AND user_id = :user")
                .param("id", commentId).param("user", userId)
                .update() > 0;
    }
}
