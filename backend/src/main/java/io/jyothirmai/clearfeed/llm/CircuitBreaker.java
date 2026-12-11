package io.jyothirmai.clearfeed.llm;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Stops calling a provider that keeps failing. After {@code threshold} failures in a row the breaker is
 * open and refuses calls for {@code cooldown}; then it lets one call through, and a success closes it.
 */
public class CircuitBreaker {
    private final int threshold;
    private final Duration cooldown;
    private final Clock clock;
    private int failures;
    private Instant openUntil;
    private boolean trialRunning;

    public CircuitBreaker(int threshold, Duration cooldown, Clock clock) {
        this.threshold = threshold;
        this.cooldown = cooldown;
        this.clock = clock;
    }

    /** True if a call may go ahead. While open, only one trial call is let through once the cooldown ends. */
    public synchronized boolean allow() {
        if (openUntil == null) {
            return true;
        }
        if (clock.instant().isBefore(openUntil) || trialRunning) {
            return false;
        }
        trialRunning = true;
        return true;
    }

    public synchronized void success() {
        failures = 0;
        openUntil = null;
        trialRunning = false;
    }

    public synchronized void failure() {
        trialRunning = false;
        failures++;
        if (failures >= threshold) {
            openUntil = clock.instant().plus(cooldown);
        }
    }

    /** Gives back a trial slot without counting a success or a failure (the call never happened). */
    public synchronized void release() {
        trialRunning = false;
    }

    public synchronized boolean isOpen() {
        return openUntil != null;
    }
}
