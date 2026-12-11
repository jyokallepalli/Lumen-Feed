package io.jyothirmai.clearfeed.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** The engine's behaviour, with an in-memory store and a clock the test moves by hand. */
class WorkflowEngineTest {
    private static final Duration LEASE = Duration.ofSeconds(60);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final TestClock clock = new TestClock();
    private final InMemoryRunStore store = new InMemoryRunStore();

    private WorkflowEngine engine(Workflow... workflows) {
        return new WorkflowEngine(store, List.of(workflows), LEASE, clock);
    }

    private static List<Attempt.Outcome> outcomes(WorkflowEngine engine, Run run) {
        return engine.attempts(run.id()).stream().map(Attempt::outcome).toList();
    }

    @Test
    void stepsRunInOrderAndPassTheirOutputsOn() {
        List<String> seen = new ArrayList<>();
        Workflow workflow = Workflow.named("w")
                .step("one", Retry.none(), TIMEOUT, ctx -> "result-one")
                .step("two", Retry.none(), TIMEOUT, ctx -> {
                    seen.add(ctx.outputs().get("one") + " for " + ctx.subject());
                    return "result-two";
                })
                .build();
        try (WorkflowEngine engine = engine(workflow)) {
            Run run = engine.start("w", "video-1");
            assertTrue(engine.runOnce());
            assertTrue(engine.runOnce());
            assertFalse(engine.runOnce());

            assertEquals(Run.Status.SUCCEEDED, engine.find(run.id()).orElseThrow().status());
            assertEquals(List.of("result-one for video-1"), seen);
            assertEquals(List.of(Attempt.Outcome.SUCCEEDED, Attempt.Outcome.SUCCEEDED), outcomes(engine, run));
        }
    }

    @Test
    void aFailingStepIsRetriedWithGrowingWaits() {
        AtomicInteger calls = new AtomicInteger();
        Workflow workflow = Workflow.named("w")
                .step("flaky", Retry.of(3, Duration.ofSeconds(10)), TIMEOUT, ctx -> {
                    if (calls.incrementAndGet() < 3) {
                        throw new IllegalStateException("boom " + calls.get());
                    }
                    return "finally";
                })
                .build();
        try (WorkflowEngine engine = engine(workflow)) {
            Run run = engine.start("w", "v");
            assertTrue(engine.runOnce());           // try 1 fails, wait 10 s
            assertFalse(engine.runOnce());
            clock.advance(Duration.ofSeconds(10));
            assertTrue(engine.runOnce());           // try 2 fails, wait 20 s
            clock.advance(Duration.ofSeconds(19));
            assertFalse(engine.runOnce());
            clock.advance(Duration.ofSeconds(1));
            assertTrue(engine.runOnce());           // try 3 succeeds

            assertEquals(Run.Status.SUCCEEDED, engine.find(run.id()).orElseThrow().status());
            assertEquals(List.of(Attempt.Outcome.FAILED, Attempt.Outcome.FAILED, Attempt.Outcome.SUCCEEDED),
                    outcomes(engine, run));
            assertTrue(engine.attempts(run.id()).get(0).error().contains("boom 1"));
        }
    }

    @Test
    void whenTriesRunOutTheRunFailsAndLaterStepsNeverRun() {
        AtomicInteger later = new AtomicInteger();
        List<String> reported = new ArrayList<>();
        Workflow workflow = Workflow.named("w")
                .step("bad", Retry.of(2, Duration.ofSeconds(1)), TIMEOUT, ctx -> {
                    throw new IllegalStateException("always");
                })
                .step("never", Retry.none(), TIMEOUT, ctx -> {
                    later.incrementAndGet();
                    return "";
                })
                .onFailure((subject, error) -> reported.add(subject + ": " + error))
                .build();
        try (WorkflowEngine engine = engine(workflow)) {
            Run run = engine.start("w", "v1");
            engine.runOnce();
            clock.advance(Duration.ofSeconds(1));
            engine.runOnce();

            Run done = engine.find(run.id()).orElseThrow();
            assertEquals(Run.Status.FAILED, done.status());
            assertTrue(done.error().contains("always"));
            assertEquals(0, later.get());
            assertEquals(1, reported.size());
            assertTrue(reported.get(0).startsWith("v1: "));
        }
    }

    @Test
    void aPermanentFailureIsNotRetried() {
        AtomicInteger calls = new AtomicInteger();
        List<String> reported = new ArrayList<>();
        Workflow workflow = Workflow.named("w")
                .step("bad-input", Retry.of(5, Duration.ofSeconds(1)), TIMEOUT, ctx -> {
                    calls.incrementAndGet();
                    throw new PermanentFailure("not a video");
                })
                .onFailure((subject, error) -> reported.add(error))
                .build();
        try (WorkflowEngine engine = engine(workflow)) {
            Run run = engine.start("w", "v");
            engine.runOnce();
            assertEquals(Run.Status.FAILED, engine.find(run.id()).orElseThrow().status());
            assertEquals(1, calls.get());
            assertEquals(1, reported.size());
            assertTrue(reported.get(0).contains("not a video"));
        }
    }

    @Test
    void aStepThatRunsTooLongIsStoppedAndRetried() {
        AtomicInteger calls = new AtomicInteger();
        Workflow workflow = Workflow.named("w")
                .step("slow", Retry.of(2, Duration.ofSeconds(1)), Duration.ofMillis(200), ctx -> {
                    if (calls.incrementAndGet() == 1) {
                        Thread.sleep(5_000);
                    }
                    return "fast now";
                })
                .build();
        try (WorkflowEngine engine = engine(workflow)) {
            Run run = engine.start("w", "v");
            engine.runOnce();
            assertTrue(engine.attempts(run.id()).get(0).error().startsWith("Timed out"));
            clock.advance(Duration.ofSeconds(1));
            engine.runOnce();
            assertEquals(Run.Status.SUCCEEDED, engine.find(run.id()).orElseThrow().status());
        }
    }

    @Test
    void aStepWhoseWorkerDiedIsRunAgainAfterTheClaimExpires() {
        AtomicInteger calls = new AtomicInteger();
        Workflow workflow = Workflow.named("w")
                .step("work", Retry.of(3, Duration.ofSeconds(1)), TIMEOUT, ctx -> {
                    calls.incrementAndGet();
                    return "done";
                })
                .build();
        try (WorkflowEngine engine = engine(workflow)) {
            Run run = engine.start("w", "v");
            // A worker takes the run, starts the step, and its server dies: nothing is ever reported.
            Claim lost = store.claim(clock.instant(), LEASE, List.of("w")).orElseThrow();
            store.recordStart(lost, "work", clock.instant());

            assertFalse(engine.runOnce());           // still held, so not available yet
            clock.advance(LEASE.plusSeconds(1));
            assertTrue(engine.runOnce());            // the claim expired: another worker takes over

            assertEquals(Run.Status.SUCCEEDED, engine.find(run.id()).orElseThrow().status());
            assertEquals(1, calls.get());
            assertEquals(List.of(Attempt.Outcome.ABANDONED, Attempt.Outcome.SUCCEEDED), outcomes(engine, run));
        }
    }

    @Test
    void tooManyLostTriesFailTheRunWithoutRunningTheStepAgain() {
        AtomicInteger calls = new AtomicInteger();
        List<String> reported = new ArrayList<>();
        Workflow workflow = Workflow.named("w")
                .step("crashy", Retry.of(2, Duration.ofSeconds(1)), TIMEOUT, ctx -> {
                    calls.incrementAndGet();
                    return "x";
                })
                .onFailure((subject, error) -> reported.add(error))
                .build();
        try (WorkflowEngine engine = engine(workflow)) {
            Run run = engine.start("w", "v");
            for (int i = 0; i < 2; i++) {
                Claim lost = store.claim(clock.instant(), LEASE, List.of("w")).orElseThrow();
                store.recordStart(lost, "crashy", clock.instant());
                clock.advance(LEASE.plusSeconds(1));
            }
            assertTrue(engine.runOnce());

            assertEquals(Run.Status.FAILED, engine.find(run.id()).orElseThrow().status());
            assertEquals(0, calls.get());
            assertEquals(1, reported.size());
            assertEquals(List.of(Attempt.Outcome.ABANDONED, Attempt.Outcome.ABANDONED, Attempt.Outcome.FAILED),
                    outcomes(engine, run));
        }
    }

    @Test
    void aWorkerThatLostItsClaimCannotOverwriteTheNewOwnersResult() {
        AtomicInteger firstStepCalls = new AtomicInteger();
        AtomicInteger secondStepCalls = new AtomicInteger();
        List<String> secondSaw = new ArrayList<>();
        AtomicReference<WorkflowEngine> other = new AtomicReference<>();
        Workflow workflow = Workflow.named("w")
                .step("a", Retry.of(3, Duration.ofSeconds(1)), TIMEOUT, ctx -> {
                    if (firstStepCalls.incrementAndGet() == 1) {
                        // This worker stalls. Meanwhile its claim expires and another worker finishes the step.
                        clock.advance(LEASE.plusSeconds(1));
                        other.get().runOnce();
                        return "stale result";
                    }
                    return "fresh result";
                })
                .step("b", Retry.none(), TIMEOUT, ctx -> {
                    secondStepCalls.incrementAndGet();
                    secondSaw.add(ctx.outputs().get("a"));
                    return "end";
                })
                .build();
        try (WorkflowEngine slow = engine(workflow); WorkflowEngine quick = engine(workflow)) {
            other.set(quick);
            Run run = slow.start("w", "v");
            slow.runOnce(); // the stalled worker's own result arrives last and must be thrown away

            assertEquals(1, slow.find(run.id()).orElseThrow().currentStep()); // moved on exactly once
            slow.runOnce();
            assertEquals(Run.Status.SUCCEEDED, slow.find(run.id()).orElseThrow().status());
            assertEquals(2, firstStepCalls.get());   // at least once: the step did run twice
            assertEquals(1, secondStepCalls.get());  // but the next step ran once, on the winner's output
            assertEquals(List.of("fresh result"), secondSaw);
        }
    }

    @Test
    void aFailureHandlerThatThrowsIsTriedAgainLater() {
        AtomicInteger handlerCalls = new AtomicInteger();
        Workflow workflow = Workflow.named("w")
                .step("bad", Retry.none(), TIMEOUT, ctx -> {
                    throw new PermanentFailure("nope");
                })
                .onFailure((subject, error) -> {
                    if (handlerCalls.incrementAndGet() == 1) {
                        throw new IllegalStateException("database down");
                    }
                })
                .build();
        try (WorkflowEngine engine = engine(workflow)) {
            Run run = engine.start("w", "v");
            engine.runOnce();
            assertEquals(Run.Status.RUNNING, engine.find(run.id()).orElseThrow().status());
            clock.advance(LEASE.plusSeconds(1));
            engine.runOnce();
            assertEquals(Run.Status.FAILED, engine.find(run.id()).orElseThrow().status());
            assertEquals(2, handlerCalls.get());
        }
    }

    @Test
    void startingTheSameSubjectTwiceIsOneRun() {
        Workflow workflow = Workflow.named("w").step("a", Retry.none(), TIMEOUT, ctx -> "").build();
        try (WorkflowEngine engine = engine(workflow)) {
            assertEquals(engine.start("w", "v").id(), engine.start("w", "v").id());
        }
    }

    @Test
    void unknownWorkflowsAndTooLongStepsAreRejectedEarly() {
        Workflow workflow = Workflow.named("w").step("a", Retry.none(), TIMEOUT, ctx -> "").build();
        try (WorkflowEngine engine = engine(workflow)) {
            assertThrows(IllegalArgumentException.class, () -> engine.start("other", "v"));
        }
        Workflow slow = Workflow.named("slow")
                .step("a", Retry.none(), Duration.ofSeconds(58), ctx -> "").build();
        assertThrows(IllegalArgumentException.class, () -> engine(slow));
    }
}
