package io.jyothirmai.clearfeed.workflow;

import java.time.Duration;

/** How often a step may be tried and how long to wait between tries (the wait doubles each time). */
public record Retry(int maxAttempts, Duration initialDelay, double multiplier, Duration maxDelay) {
    public Retry {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (initialDelay.isNegative() || maxDelay.isNegative() || multiplier < 1) {
            throw new IllegalArgumentException("delays must not be negative and the multiplier at least 1");
        }
    }

    /** Up to {@code maxAttempts} tries, waiting {@code initialDelay}, then twice that, and so on (at most 5 minutes). */
    public static Retry of(int maxAttempts, Duration initialDelay) {
        return new Retry(maxAttempts, initialDelay, 2.0, Duration.ofMinutes(5));
    }

    public static Retry none() {
        return new Retry(1, Duration.ZERO, 1.0, Duration.ZERO);
    }

    /** The wait after the given (1-based) attempt failed. */
    public Duration delayAfter(int attempt) {
        double millis = initialDelay.toMillis() * Math.pow(multiplier, Math.max(0, attempt - 1));
        return Duration.ofMillis((long) Math.min(millis, maxDelay.toMillis()));
    }
}
