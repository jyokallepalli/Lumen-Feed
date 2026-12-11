package io.jyothirmai.clearfeed;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

public class VideoRepository implements VideoCatalog {
    private static final RowMapper<Video> MAPPER = (rs, row) -> new Video(
            rs.getObject("id", UUID.class),
            rs.getObject("owner_id", UUID.class),
            rs.getString("title"),
            rs.getString("content_type"),
            rs.getObject("uploaded_at", OffsetDateTime.class).toInstant(),
            Video.Status.valueOf(rs.getString("status")));

    private static final String COLUMNS = "id, owner_id, title, content_type, uploaded_at, status";

    private final JdbcClient jdbc;

    public VideoRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Video insert(UUID id, UUID ownerId, String title, String contentType) {
        return jdbc.sql("INSERT INTO videos (id, owner_id, title, content_type) VALUES (?, ?, ?, ?) RETURNING " + COLUMNS)
                .params(id, ownerId, title, contentType)
                .query(MAPPER)
                .single();
    }

    @Override
    public Optional<Video> find(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM videos WHERE id = ?").param(id).query(MAPPER).optional();
    }

    @Override
    public List<Video> findByOwner(UUID ownerId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM videos WHERE owner_id = ? ORDER BY uploaded_at DESC, id DESC")
                .param(ownerId).query(MAPPER).list();
    }

    @Override
    public List<Video> findProcessing() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM videos WHERE status = 'PROCESSING' ORDER BY uploaded_at")
                .query(MAPPER).list();
    }

    @Override
    public void setStatus(UUID id, Video.Status status) {
        jdbc.sql("UPDATE videos SET status = ? WHERE id = ?").params(status.name(), id).update();
    }
}
