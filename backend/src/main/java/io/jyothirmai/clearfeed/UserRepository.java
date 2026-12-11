package io.jyothirmai.clearfeed;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

/** All SQL that touches the users table. Plain SQL, so you can see exactly what runs. */
public class UserRepository {
    private static final RowMapper<User> MAPPER = (rs, row) -> new User(
            rs.getObject("id", UUID.class),
            rs.getString("username"),
            rs.getString("password_hash"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant());

    private static final String COLUMNS = "id, username, password_hash, created_at";

    private final JdbcClient jdbc;

    public UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Throws DuplicateKeyException when the username is taken (the database decides, not us). */
    public User insert(UUID id, String username, String passwordHash) {
        return jdbc.sql("INSERT INTO users (id, username, password_hash) VALUES (?, ?, ?) RETURNING " + COLUMNS)
                .params(id, username, passwordHash)
                .query(MAPPER)
                .single();
    }

    public Optional<User> findByUsername(String username) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE username = ?")
                .param(username)
                .query(MAPPER)
                .optional();
    }

    public Optional<User> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE id = ?")
                .param(id)
                .query(MAPPER)
                .optional();
    }
}
