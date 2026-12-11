package io.jyothirmai.clearfeed.workflow;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs workflows durably. All state lives in the {@link RunStore}; the engine only repeats one cycle:
 * claim a due run, run its current step (with a timeout), then record success, a retry, or failure.
 *
 * <p>Guarantees: a step's result is saved at most once per run (a worker that lost its claim is ignored),
 * and a step whose worker died is run again after the claim expires, so steps run <em>at least</em> once.
 */
public final class WorkflowEngine implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(WorkflowEngine.class.getName());
    /** Extra time on top of a step's timeout before its claim may be taken over. */
    private static final Duration LEASE_MARGIN = Duration.ofSeconds(5);
    /** Safety stop: a failure handler that keeps throwing cannot hold a run forever. */
    private static final int EXTRA_GIVE_UP_TRIES = 5;

    private final RunStore store;
    private final Map<String, Workflow> workflows = new HashMap<>();
    private final Duration lease;
    private final Clock clock;
    private final ExecutorService handlers = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "workflow-step");
        thread.setDaemon(true);
        return thread;
    });
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean stopping;

    public WorkflowEngine(RunStore store, List<Workflow> definitions, Duration lease, Clock clock) {
        this.store = store;
        this.lease = lease;
        this.clock = clock;
        for (Workflow workflow : definitions) {
            for (Step step : workflow.steps()) {
                if (step.timeout().plus(LEASE_MARGIN).compareTo(lease) > 0) {
                    throw new IllegalArgumentException("Step " + step.name() + " may take longer than the lease ("
                            + lease + "), so another worker could take it over while it is still running");
                }
            }
            if (workflows.put(workflow.name(), workflow) != null) {
                throw new IllegalArgumentException("Two workflows are called " + workflow.name());
            }
        }
    }

    /** Starts a run (or returns the existing run for this subject). */
    public Run start(String workflow, String subject) {
        if (!workflows.containsKey(workflow)) {
            throw new IllegalArgumentException("Unknown workflow " + workflow);
        }
        return store.create(workflow, subject, clock.instant());
    }

    public Optional<Run> find(UUID id) {
        return store.find(id);
    }

    public Optional<Run> findBySubject(String workflow, String subject) {
        return store.findBySubject(workflow, subject);
    }

    public List<Attempt> attempts(UUID id) {
        return store.attempts(id);
    }

    public List<Run> recent(int limit) {
        return store.recent(limit);
    }

    /** Does one unit of work if any is due. Returns false when there was nothing to do. */
    public boolean runOnce() {
        Instant now = clock.instant();
        Optional<Claim> claimed = store.claim(now, lease, workflows.keySet());
        if (claimed.isEmpty()) {
            return false;
        }
        Claim claim = claimed.get();
        Run run = claim.run();
        Workflow workflow = workflows.get(run.workflow());
        if (workflow == null) {
            store.failStep(claim, "No workflow named " + run.workflow() + " is registered", null, clock.instant());
            return true;
        }
        Step step = workflow.steps().get(run.currentStep());
        if (run.attempt() > step.retry().maxAttempts()) {
            // Earlier workers took every try and then vanished, so there is nothing left to run.
            store.recordStart(claim, step.name(), clock.instant());
            giveUp(claim, workflow, "Gave up after " + step.retry().maxAttempts()
                    + " tries that never finished (the worker stopped before reporting)");
            return true;
        }
        store.recordStart(claim, step.name(), clock.instant());
        execute(claim, workflow, step);
        return true;
    }

    private void execute(Claim claim, Workflow workflow, Step step) {
        Run run = claim.run();
        StepContext context = new StepContext(run.id(), run.subject(), claim.outputs());
        Future<String> future = handlers.submit(() -> step.handler().run(context));
        String error;
        boolean permanent = false;
        try {
            String output = future.get(step.timeout().toMillis(), TimeUnit.MILLISECONDS);
            boolean last = run.currentStep() == workflow.steps().size() - 1;
            if (!store.succeedStep(claim, output == null ? "" : output, last, clock.instant())) {
                LOG.log(System.Logger.Level.WARNING, "Run " + run.id() + " step " + step.name()
                        + " finished after its claim was taken over; result discarded");
            }
            return;
        } catch (TimeoutException e) {
            future.cancel(true);
            error = "Timed out after " + step.timeout().toSeconds() + " s";
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            permanent = cause instanceof PermanentFailure;
            error = describe(cause);
        } catch (InterruptedException e) {
            // Shutting down: report nothing, so the claim expires and another worker repeats this try.
            future.cancel(true);
            Thread.currentThread().interrupt();
            return;
        }
        if (permanent || run.attempt() >= step.retry().maxAttempts()) {
            giveUp(claim, workflow, error);
        } else {
            Instant retryAt = clock.instant().plus(step.retry().delayAfter(run.attempt()));
            store.failStep(claim, error, retryAt, clock.instant());
        }
    }

    private void giveUp(Claim claim, Workflow workflow, String error) {
        try {
            workflow.failed(claim.run().subject(), error);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "Failure handler for run " + claim.run().id() + " threw", e);
            Step step = workflow.steps().get(claim.run().currentStep());
            if (claim.run().attempt() <= step.retry().maxAttempts() + EXTRA_GIVE_UP_TRIES) {
                return; // leave the claim to expire; the handler is tried again, a few times at most
            }
        }
        store.failStep(claim, error, null, clock.instant());
    }

    private static String describe(Throwable cause) {
        String message = cause.getMessage();
        String text = cause.getClass().getSimpleName() + (message == null ? "" : ": " + message);
        return text.length() > 500 ? text.substring(0, 500) : text;
    }

    /** Starts background workers that keep calling {@link #runOnce()}, resting briefly when idle. */
    public synchronized void startWorkers(int count, Duration idleWait) {
        for (int i = 0; i < count; i++) {
            Thread worker = new Thread(() -> workLoop(idleWait), "workflow-worker-" + i);
            worker.setDaemon(true);
            workers.add(worker);
            worker.start();
        }
    }

    private void workLoop(Duration idleWait) {
        while (!stopping) {
            try {
                if (!runOnce()) {
                    Thread.sleep(idleWait.toMillis());
                }
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "Workflow worker error (will keep going)", e);
                try {
                    Thread.sleep(idleWait.toMillis());
                } catch (InterruptedException stop) {
                    return;
                }
            }
        }
    }

    @Override
    public synchronized void close() {
        stopping = true;
        for (Thread worker : workers) {
            worker.interrupt();
        }
        for (Thread worker : workers) {
            try {
                worker.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        handlers.shutdownNow();
    }
}
