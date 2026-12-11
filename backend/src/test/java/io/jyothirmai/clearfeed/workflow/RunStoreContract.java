package io.jyothirmai.clearfeed.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * The rules every {@link RunStore} must follow. The in-memory store and the PostgreSQL store both run
 * these same tests, which is what lets the engine tests (using memory) stand in for the real thing.
 */
abstract class RunStoreContract {
    static final Duration LEASE = Duration.ofSeconds(60);
    static final List<String> WORKFLOWS = List.of("w");

    protected final TestClock clock = new TestClock();

    protected abstract RunStore store();

    /** The PostgreSQL table is shared with the application's own runs, so look only at this test's workflow. */
    private static List<Run> ofThisTest(List<Run> runs) {
        return runs.stream().filter(r -> r.workflow().equals("w")).toList();
    }

    @Test
    void startingTwiceGivesTheSameRun() {
        Run first = store().create("w", "video-1", clock.instant());
        Run again = store().create("w", "video-1", clock.instant());
        assertEquals(first.id(), again.id());
        assertEquals(1, ofThisTest(store().recent(100)).size());
        assertFalse(store().create("w", "video-2", clock.instant()).id().equals(first.id()));
    }

    @Test
    void aRunCanBeFoundBySubject() {
        Run run = store().create("w", "video-9", clock.instant());
        assertEquals(run.id(), store().findBySubject("w", "video-9").orElseThrow().id());
        assertFalse(store().findBySubject("w", "other").isPresent());
        assertFalse(store().findBySubject("other", "video-9").isPresent());
    }

    @Test
    void aRunIsHandedToOnlyOneCallerAtATime() {
        store().create("w", "s", clock.instant());
        assertTrue(store().claim(clock.instant(), LEASE, WORKFLOWS).isPresent());
        assertFalse(store().claim(clock.instant(), LEASE, WORKFLOWS).isPresent());
    }

    @Test
    void onlyRunsOfTheNamedWorkflowsAreHandedOut() {
        store().create("other", "s", clock.instant());
        assertFalse(store().claim(clock.instant(), LEASE, WORKFLOWS).isPresent());
        assertFalse(store().claim(clock.instant(), LEASE, List.of()).isPresent());
        assertTrue(store().claim(clock.instant(), LEASE, List.of("w", "other")).isPresent());
    }

    @Test
    void aClaimThatExpiredCanBeTakenOverAndCountsAsAnotherTry() {
        store().create("w", "s", clock.instant());
        Claim first = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        assertEquals(1, first.run().attempt());

        clock.advance(LEASE.plusSeconds(1));
        Claim second = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        assertEquals(2, second.run().attempt());
        assertFalse(first.token().equals(second.token()));
    }

    @Test
    void theOldHolderCannotReportAfterTheRunWasTakenOver() {
        store().create("w", "s", clock.instant());
        Claim slow = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        store().recordStart(slow, "a", clock.instant());
        clock.advance(LEASE.plusSeconds(1));
        Claim fresh = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        store().recordStart(fresh, "a", clock.instant());

        assertFalse(store().succeedStep(slow, "late", false, clock.instant()));
        assertFalse(store().failStep(slow, "late", null, clock.instant()));
        assertTrue(store().succeedStep(fresh, "on time", false, clock.instant()));

        Run run = store().find(slow.run().id()).orElseThrow();
        assertEquals(1, run.currentStep());
        assertEquals(Run.Status.RUNNING, run.status());
        List<Attempt> history = store().attempts(run.id());
        assertEquals(2, history.size());
        assertEquals(Attempt.Outcome.ABANDONED, history.get(0).outcome());
        assertEquals(Attempt.Outcome.SUCCEEDED, history.get(1).outcome());
        assertEquals("on time", history.get(1).output());
    }

    @Test
    void successMovesOnAndLaterStepsSeeEarlierOutputs() {
        store().create("w", "s", clock.instant());
        Claim one = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        store().recordStart(one, "first", clock.instant());
        assertTrue(store().succeedStep(one, "out-1", false, clock.instant()));

        Claim two = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        assertEquals(1, two.run().currentStep());
        assertEquals(1, two.run().attempt());
        assertEquals(Map.of("first", "out-1"), two.outputs());
        store().recordStart(two, "second", clock.instant());
        assertTrue(store().succeedStep(two, "out-2", true, clock.instant()));

        Run done = store().find(two.run().id()).orElseThrow();
        assertEquals(Run.Status.SUCCEEDED, done.status());
        assertFalse(store().claim(clock.instant(), LEASE, WORKFLOWS).isPresent());
    }

    @Test
    void aFailedTryWaitsUntilTheRetryTime() {
        store().create("w", "s", clock.instant());
        Claim claim = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        store().recordStart(claim, "a", clock.instant());
        assertTrue(store().failStep(claim, "boom", clock.instant().plusSeconds(30), clock.instant()));

        assertFalse(store().claim(clock.instant(), LEASE, WORKFLOWS).isPresent());
        clock.advance(Duration.ofSeconds(30));
        Claim again = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        assertEquals(0, again.run().currentStep());
        assertEquals(2, again.run().attempt());
        assertEquals("boom", store().attempts(claim.run().id()).get(0).error());
    }

    @Test
    void failingWithoutARetryTimeFailsTheRunForGood() {
        store().create("w", "s", clock.instant());
        Claim claim = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        store().recordStart(claim, "a", clock.instant());
        assertTrue(store().failStep(claim, "no more", null, clock.instant()));

        Run run = store().find(claim.run().id()).orElseThrow();
        assertEquals(Run.Status.FAILED, run.status());
        assertEquals("no more", run.error());
        clock.advance(Duration.ofDays(1));
        assertFalse(store().claim(clock.instant(), LEASE, WORKFLOWS).isPresent());
    }

    @Test
    void aNewTryMarksAnUnfinishedEarlierTryAbandoned() {
        store().create("w", "s", clock.instant());
        Claim crashed = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        store().recordStart(crashed, "a", clock.instant());
        clock.advance(LEASE.plusSeconds(1));
        Claim next = store().claim(clock.instant(), LEASE, WORKFLOWS).orElseThrow();
        store().recordStart(next, "a", clock.instant());

        List<Attempt> history = store().attempts(crashed.run().id());
        assertEquals(Attempt.Outcome.ABANDONED, history.get(0).outcome());
        assertNull(history.get(1).outcome());
        assertEquals(2, history.get(1).attempt());
    }

    @Test
    void recentRunsComeNewestFirst() {
        store().create("w", "old", clock.instant());
        clock.advance(Duration.ofSeconds(5));
        store().create("w", "new", clock.instant());
        List<Run> recent = ofThisTest(store().recent(100));
        assertEquals("new", recent.get(0).subject());
        assertEquals("old", recent.get(1).subject());
        assertEquals(1, store().recent(1).size());
    }

    @Test
    void severalWorkersNeverRunTheSameStepTwice() throws Exception {
        Map<String, AtomicInteger> runs = new ConcurrentHashMap<>();
        StepHandler counting = ctx -> {
            runs.computeIfAbsent(ctx.subject(), k -> new AtomicInteger()).incrementAndGet();
            Thread.sleep(2);
            return "ok";
        };
        Workflow workflow = Workflow.named("many")
                .step("one", Retry.none(), Duration.ofSeconds(10), counting)
                .step("two", Retry.none(), Duration.ofSeconds(10), counting)
                .build();
        try (WorkflowEngine engine = new WorkflowEngine(store(), List.of(workflow), LEASE, Clock.systemUTC())) {
            List<UUID> ids = new java.util.ArrayList<>();
            for (int i = 0; i < 30; i++) {
                ids.add(engine.start("many", "video-" + i).id());
            }
            engine.startWorkers(4, Duration.ofMillis(5));
            long deadline = System.currentTimeMillis() + 20_000;
            while (System.currentTimeMillis() < deadline && !ids.stream().allMatch(
                    id -> engine.find(id).orElseThrow().status() == Run.Status.SUCCEEDED)) {
                Thread.sleep(25);
            }
            for (UUID id : ids) {
                assertEquals(Run.Status.SUCCEEDED, engine.find(id).orElseThrow().status());
            }
        }
        assertEquals(30, runs.size());
        for (AtomicInteger count : runs.values()) {
            assertEquals(2, count.get()); // two steps, each exactly once
        }
    }
}
