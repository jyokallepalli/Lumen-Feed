package io.jyothirmai.clearfeed.workflow;

import java.time.Instant;
import java.util.UUID;

/**
 * One try of one step: the run history. {@code outcome} is null while the try is in progress, and
 * ABANDONED when the worker vanished (crashed or lost its lease) without reporting.
 */
public record Attempt(UUID runId, int stepIndex, String stepName, int attempt, Instant startedAt,
                      Instant finishedAt, Outcome outcome, String error, String output) {
    public enum Outcome { SUCCEEDED, FAILED, ABANDONED }
}
