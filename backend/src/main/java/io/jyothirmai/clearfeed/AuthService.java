package io.jyothirmai.clearfeed;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;

public class AuthService {
    public static class UsernameTakenException extends RuntimeException {
        public UsernameTakenException() {
            super("That username is taken");
        }
    }

    /** One message for "no such user" and "wrong password", so the API does not reveal which. */
    public static class InvalidCredentialsException extends RuntimeException {
        public InvalidCredentialsException() {
            super("Invalid username or password");
        }
    }

    public record Session(String token, User.PublicUser user) { }

    private final UserRepository users;
    private final PasswordHasher hasher;
    private final TokenService tokens;

    public AuthService(UserRepository users, PasswordHasher hasher, TokenService tokens) {
        this.users = users;
        this.hasher = hasher;
        this.tokens = tokens;
    }

    public Session register(String rawUsername, String password) {
        String username = AccountRules.normalizeUsername(rawUsername);
        AccountRules.checkPassword(password);
        try {
            User user = users.insert(UUID.randomUUID(), username, hasher.hash(password));
            return new Session(tokens.issue(user.id()), user.toPublic());
        } catch (DuplicateKeyException e) {
            throw new UsernameTakenException();
        }
    }

    public Session login(String rawUsername, String password) {
        String username;
        try {
            username = AccountRules.normalizeUsername(rawUsername);
        } catch (IllegalArgumentException e) {
            throw new InvalidCredentialsException();
        }
        if (password == null || password.getBytes(StandardCharsets.UTF_8).length > AccountRules.MAX_PASSWORD_BYTES) {
            throw new InvalidCredentialsException();
        }
        Optional<User> found = users.findByUsername(username);
        // Always run one bcrypt comparison, even for an unknown user, to keep timing the same.
        boolean passwordOk = hasher.matches(password, found.map(User::passwordHash).orElse(hasher.dummyHash()));
        if (found.isEmpty() || !passwordOk) {
            throw new InvalidCredentialsException();
        }
        return new Session(tokens.issue(found.get().id()), found.get().toPublic());
    }

    public Optional<User.PublicUser> find(UUID id) {
        return users.findById(id).map(User::toPublic);
    }
}
