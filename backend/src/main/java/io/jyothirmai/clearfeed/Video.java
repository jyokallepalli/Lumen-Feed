package io.jyothirmai.clearfeed;

import java.time.Instant;

public record Video(String id, String title, String contentType, Instant uploadedAt, Status status) {

    /** PROCESSING until thumbnail and small version exist, then READY, or FAILED. */
    public enum Status { PROCESSING, READY, FAILED }
}
