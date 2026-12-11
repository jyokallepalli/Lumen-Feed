package io.jyothirmai.clearfeed.workflow;

import java.time.Instant;
import java.util.UUID;

/**
 * One execution of a workflow for one subject. {@code currentStep} is the step to run next (or, once the
 * run is over, the one it ended on); {@code attempt} counts the tries of that step so far.
 */
public record Run(UUID id, String workflow, String subject, Status status, int currentStep, int attempt,
                  Instant nextRunAt, String error, Instant createdAt, Instant updatedAt) {
    public enum Status { RUNNING, SUCCEEDED, FAILED }
}
