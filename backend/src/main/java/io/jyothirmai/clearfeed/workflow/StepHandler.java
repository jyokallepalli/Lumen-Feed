package io.jyothirmai.clearfeed.workflow;

/**
 * The work of one step. It may run more than once (after a retry, or after a crash), so it must be safe to
 * repeat: writing the same file again, or setting a status, is fine; sending the same email twice is not.
 * The returned text is saved and handed to later steps. Throw {@link PermanentFailure} to stop retrying.
 */
@FunctionalInterface
public interface StepHandler {
    String run(StepContext context) throws Exception;
}
