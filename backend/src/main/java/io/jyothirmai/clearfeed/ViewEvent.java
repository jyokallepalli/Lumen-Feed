package io.jyothirmai.clearfeed;

import java.time.Instant;
import java.util.UUID;

/**
 * "Someone played a video". The id lets the consumer ignore a repeated delivery; userId is null
 * for visitors. Sent through Kafka as one line of tab-separated text.
 */
public record ViewEvent(UUID id, UUID videoId, UUID userId, Instant at) {

    public static ViewEvent now(UUID videoId, UUID userId) {
        return new ViewEvent(UUID.randomUUID(), videoId, userId, Instant.now());
    }

    public String encode() {
        return id + "\t" + videoId + "\t" + (userId == null ? "-" : userId) + "\t" + at.toEpochMilli();
    }

    /** Throws IllegalArgumentException for anything that is not an event this class wrote. */
    public static ViewEvent decode(String line) {
        try {
            String[] f = line.split("\t", -1);
            if (f.length != 4) {
                throw new IllegalArgumentException("expected 4 fields, found " + f.length);
            }
            return new ViewEvent(UUID.fromString(f[0]), UUID.fromString(f[1]),
                    "-".equals(f[2]) ? null : UUID.fromString(f[2]), Instant.ofEpochMilli(Long.parseLong(f[3])));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Unreadable view event", e);
        }
    }
}
