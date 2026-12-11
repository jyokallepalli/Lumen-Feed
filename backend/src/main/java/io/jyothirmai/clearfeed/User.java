package io.jyothirmai.clearfeed;

import java.time.Instant;
import java.util.UUID;

/** A row of the users table. Never send this to a client: it holds the password hash. */
public record User(UUID id, String username, String passwordHash, Instant createdAt) {
    public PublicUser toPublic() {
        return new PublicUser(id, username);
    }

    /** What clients are allowed to see about a user. */
    public record PublicUser(UUID id, String username) { }
}
