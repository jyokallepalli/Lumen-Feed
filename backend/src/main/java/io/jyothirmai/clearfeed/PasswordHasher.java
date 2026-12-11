package io.jyothirmai.clearfeed;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Turns passwords into bcrypt hashes. Each hash carries its own random salt. */
public class PasswordHasher {
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);
    /** Compared against when the username does not exist, so both cases take equally long. */
    private final String dummyHash = encoder.encode("a-password-nobody-has");

    public String hash(String password) {
        return encoder.encode(password);
    }

    public boolean matches(String password, String hash) {
        return encoder.matches(password, hash);
    }

    public String dummyHash() {
        return dummyHash;
    }
}
