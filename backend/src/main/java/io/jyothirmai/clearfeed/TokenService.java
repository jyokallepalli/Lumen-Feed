package io.jyothirmai.clearfeed;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Issues and checks login tokens in the JWT format (HS256): header.payload.signature.
 *
 * The signature is an HMAC of the first two parts with a secret only the server knows, so a
 * client cannot change the user id or the expiry without the check failing. Written by hand
 * once so the format is no mystery; a real product could use a library such as jjwt.
 */
public class TokenService {
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    /** The only header we accept. Anything else (for example "alg":"none") is rejected. */
    private static final String HEADER =
            B64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    private static final Pattern PAYLOAD = Pattern.compile(
            "\\{\"sub\":\"([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\","
                    + "\"iat\":(\\d{1,12}),\"exp\":(\\d{1,12})\\}");

    private final byte[] secret;
    private final Duration lifetime;
    private final Clock clock;

    public TokenService(byte[] secret, Duration lifetime, Clock clock) {
        if (secret.length < 32) {
            throw new IllegalArgumentException("The token secret must be at least 32 bytes");
        }
        this.secret = secret.clone();
        this.lifetime = lifetime;
        this.clock = clock;
    }

    public String issue(UUID userId) {
        long now = clock.instant().getEpochSecond();
        String payload = "{\"sub\":\"" + userId + "\",\"iat\":" + now
                + ",\"exp\":" + (now + lifetime.toSeconds()) + "}";
        String unsigned = HEADER + "." + B64.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return unsigned + "." + B64.encodeToString(sign(unsigned));
    }

    /** The user id if the token is genuine and not expired, otherwise empty. */
    public Optional<UUID> verify(String token) {
        if (token == null) {
            return Optional.empty();
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || !HEADER.equals(parts[0])) {
            return Optional.empty();
        }
        try {
            byte[] given = B64D.decode(parts[2]);
            byte[] expected = sign(parts[0] + "." + parts[1]);
            // Constant-time comparison, so response timing reveals nothing about the signature.
            if (!MessageDigest.isEqual(given, expected)) {
                return Optional.empty();
            }
            String payload = new String(B64D.decode(parts[1]), StandardCharsets.UTF_8);
            // The signature matched, so this payload is one we wrote ourselves.
            Matcher m = PAYLOAD.matcher(payload);
            if (!m.matches() || Long.parseLong(m.group(3)) <= clock.instant().getEpochSecond()) {
                return Optional.empty();
            }
            return Optional.of(UUID.fromString(m.group(1)));
        } catch (IllegalArgumentException e) { // bad base64 or bad uuid
            return Optional.empty();
        }
    }

    private byte[] sign(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256"); // Mac objects are not thread-safe: one per call
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
