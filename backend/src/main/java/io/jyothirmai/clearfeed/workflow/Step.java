package io.jyothirmai.clearfeed.workflow;

import java.time.Duration;

public record Step(String name, StepHandler handler, Retry retry, Duration timeout) {
    public Step {
        if (name == null || name.isBlank() || name.length() > 60) {
            throw new IllegalArgumentException("A step needs a name of 1 to 60 characters");
        }
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("A step needs a positive timeout");
        }
    }
}
