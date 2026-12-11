package io.jyothirmai.clearfeed;

import java.time.Instant;
import java.util.UUID;

public record Video(UUID id, UUID ownerId, String title, String contentType, Instant uploadedAt, Status status) {

    /** PROCESSING until thumbnail and small version exist, then READY, or FAILED. */
    public enum Status { PROCESSING, READY, FAILED }
}
