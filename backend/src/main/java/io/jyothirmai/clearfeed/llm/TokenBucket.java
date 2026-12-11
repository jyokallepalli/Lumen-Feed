package io.jyothirmai.clearfeed.llm;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** A rate limit: up to {@code capacity} calls at once, refilling {@code perSecond} calls every second. */
public class TokenBucket {
    private final double capacity;
    private final double perSecond;
    private final Clock clock;
    private double tokens;
    private Instant last;

    public TokenBucket(int capacity, double perSecond, Clock clock) {
        this.capacity = capacity;
        this.perSecond = perSecond;
        this.clock = clock;
        this.tokens = capacity;
        this.last = clock.instant();
    }

    public synchronized boolean tryTake() {
        Instant now = clock.instant();
        double seconds = Duration.between(last, now).toNanos() / 1e9;
        tokens = Math.min(capacity, tokens + Math.max(0, seconds) * perSecond);
        last = now;
        if (tokens >= 1) {
            tokens -= 1;
            return true;
        }
        return false;
    }
}
