package io.jyothirmai.clearfeed.workflow;

import java.time.Duration;
import java.util.Collection;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Where runs live. The engine keeps no state of its own: everything it needs after a crash is in here.
 * Every method takes the current time, so tests can control the clock.
 */
public interface RunStore {
    /** Starts a run, or returns the existing one: a workflow runs at most once per subject. */
    Run create(String workflow, String subject, Instant now);

    /**
     * Hands one due run to the caller (never to two callers at once) and counts the try. A run is due when
     * its wait is over and nobody holds an unexpired claim on it; an expired claim means the holder died.
     * Only runs of the named workflows are handed out, so engines that know different workflows can share one store.
     */
    Optional<Claim> claim(Instant now, Duration lease, Collection<String> workflows);

    /** Writes the history row for a try that is starting; any unfinished earlier try becomes ABANDONED. */
    void recordStart(Claim claim, String stepName, Instant now);

    /** Saves the step's result and moves on, or finishes the run. False means the claim was lost: discard. */
    boolean succeedStep(Claim claim, String output, boolean lastStep, Instant now);

    /** Saves a failed try. With a retry time the step runs again then; with null the whole run fails. */
    boolean failStep(Claim claim, String error, Instant retryAt, Instant now);

    Optional<Run> find(UUID id);

    Optional<Run> findBySubject(String workflow, String subject);

    List<Attempt> attempts(UUID runId);

    /** Newest runs first, for the history page. */
    List<Run> recent(int limit);
}
