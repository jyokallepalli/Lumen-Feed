package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TokenServiceTest {
    private static final byte[] SECRET = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private static TokenService at(Instant time, byte[] secret) {
        return new TokenService(secret, Duration.ofHours(24), Clock.fixed(time, ZoneOffset.UTC));
    }

    @Test
    void aFreshTokenGivesBackTheSameUser() {
        UUID id = UUID.randomUUID();
        TokenService tokens = at(NOW, SECRET);
        assertEquals(Optional.of(id), tokens.verify(tokens.issue(id)));
    }

    @Test
    void anExpiredTokenIsRejected() {
        UUID id = UUID.randomUUID();
        String token = at(NOW, SECRET).issue(id);
        assertEquals(Optional.of(id), at(NOW.plus(Duration.ofHours(23)), SECRET).verify(token));
        assertEquals(Optional.empty(), at(NOW.plus(Duration.ofHours(24)), SECRET).verify(token));
    }

    @Test
    void aTokenFromAnotherSecretIsRejected() {
        byte[] other = "ffffffffffffffffffffffffffffffff".getBytes(StandardCharsets.UTF_8);
        String token = at(NOW, other).issue(UUID.randomUUID());
        assertEquals(Optional.empty(), at(NOW, SECRET).verify(token));
    }

    @Test
    void swappingTheUserInsideATokenBreaksTheSignature() {
        TokenService tokens = at(NOW, SECRET);
        String[] parts = tokens.issue(UUID.randomUUID()).split("\\.");
        long now = NOW.getEpochSecond();
        String forged = "{\"sub\":\"" + UUID.randomUUID() + "\",\"iat\":" + now + ",\"exp\":" + (now + 86400) + "}";
        String token = parts[0] + "." + B64.encodeToString(forged.getBytes(StandardCharsets.UTF_8)) + "." + parts[2];
        assertEquals(Optional.empty(), tokens.verify(token));
    }

    @Test
    void aTokenWithAlgNoneIsRejected() {
        TokenService tokens = at(NOW, SECRET);
        long now = NOW.getEpochSecond();
        String header = B64.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = "{\"sub\":\"" + UUID.randomUUID() + "\",\"iat\":" + now + ",\"exp\":" + (now + 86400) + "}";
        String token = header + "." + B64.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + ".";
        assertEquals(Optional.empty(), tokens.verify(token));
    }

    @Test
    void garbageIsRejectedWithoutErrors() {
        TokenService tokens = at(NOW, SECRET);
        for (String junk : new String[] {null, "", "abc", "a.b", "a.b.c", "a.b.c.d", "....", "***.***.***"}) {
            assertEquals(Optional.empty(), tokens.verify(junk));
        }
    }

    @Test
    void aShortSecretIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> at(NOW, "too-short".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void tokensAreUrlSafeAndHaveThreeParts() {
        String token = at(NOW, SECRET).issue(UUID.randomUUID());
        assertEquals(3, token.split("\\.").length);
        assertTrue(token.matches("[A-Za-z0-9_.-]+"));
    }
}
