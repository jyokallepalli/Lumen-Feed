package io.jyothirmai.clearfeed.workflow;

/** Thrown by a step to say "retrying will not help" (bad input, for example). The run fails at once. */
public class PermanentFailure extends RuntimeException {
    public PermanentFailure(String message) {
        super(message);
    }

    public PermanentFailure(String message, Throwable cause) {
        super(message, cause);
    }
}
