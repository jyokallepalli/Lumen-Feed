package io.jyothirmai.clearfeed;

import java.time.Instant;

public record Video(String id, String title, String contentType, Instant uploadedAt) {
}
