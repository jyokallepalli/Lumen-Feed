package io.jyothirmai.clearfeed;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** The rules for usernames and passwords, in one place. */
final class AccountRules {
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9_]{3,30}");
    static final int MIN_PASSWORD_CHARS = 8;
    /** bcrypt only looks at the first 72 bytes, so longer passwords would be silently cut. */
    static final int MAX_PASSWORD_BYTES = 72;

    private AccountRules() { }

    /** Trims and lowercases, so "Maya " and "maya" are the same account. */
    static String normalizeUsername(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("Username is required");
        }
        String username = raw.trim().toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(username).matches()) {
            throw new IllegalArgumentException(
                    "Username must be 3 to 30 characters: letters, digits or underscore");
        }
        return username;
    }

    static void checkPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_CHARS) {
            throw new IllegalArgumentException(
                    "Password must be at least " + MIN_PASSWORD_CHARS + " characters");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new IllegalArgumentException(
                    "Password is too long (at most " + MAX_PASSWORD_BYTES + " bytes)");
        }
    }
}
