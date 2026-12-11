package io.jyothirmai.clearfeed.workflow;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** A {@link RunStore} that keeps everything in memory, following the same rules as the PostgreSQL one. */
public final class InMemoryRunStore implements RunStore {
    private static final class Row {
        UUID id;
        String workflow;
        String subject;
        Run.Status status = Run.Status.RUNNING;
        int currentStep;
        int attempt;
        Instant nextRunAt;
        UUID leaseToken;
        Instant leaseUntil;
        String error;
        Instant createdAt;
        Instant updatedAt;

        Run toRun() {
            return new Run(id, workflow, subject, status, currentStep, attempt, nextRunAt, error, createdAt, updatedAt);
        }
    }

    private final Map<UUID, Row> rows = new LinkedHashMap<>();
    private final Map<UUID, List<Attempt>> attempts = new HashMap<>();

    @Override
    public synchronized Run create(String workflow, String subject, Instant now) {
        for (Row row : rows.values()) {
            if (row.workflow.equals(workflow) && row.subject.equals(subject)) {
                return row.toRun();
            }
        }
        Row row = new Row();
        row.id = UUID.randomUUID();
        row.workflow = workflow;
        row.subject = subject;
        row.nextRunAt = now;
        row.createdAt = now;
        row.updatedAt = now;
        rows.put(row.id, row);
        attempts.put(row.id, new ArrayList<>());
        return row.toRun();
    }

    @Override
    public synchronized Optional<Claim> claim(Instant now, Duration lease, Collection<String> workflows) {
        Optional<Row> due = rows.values().stream()
                .filter(r -> r.status == Run.Status.RUNNING && workflows.contains(r.workflow) && !r.nextRunAt.isAfter(now)
                        && (r.leaseUntil == null || r.leaseUntil.isBefore(now)))
                .min(Comparator.comparing((Row r) -> r.nextRunAt));
        if (due.isEmpty()) {
            return Optional.empty();
        }
        Row row = due.get();
        row.attempt++;
        row.leaseToken = UUID.randomUUID();
        row.leaseUntil = now.plus(lease);
        row.updatedAt = now;
        Map<String, String> outputs = new HashMap<>();
        for (Attempt a : attempts.get(row.id)) {
            if (a.outcome() == Attempt.Outcome.SUCCEEDED) {
                outputs.put(a.stepName(), a.output());
            }
        }
        return Optional.of(new Claim(row.toRun(), row.leaseToken, outputs));
    }

    @Override
    public synchronized void recordStart(Claim claim, String stepName, Instant now) {
        List<Attempt> list = attempts.get(claim.run().id());
        closeOpen(list, Attempt.Outcome.ABANDONED, null, null, now);
        list.add(new Attempt(claim.run().id(), claim.run().currentStep(), stepName, claim.run().attempt(),
                now, null, null, null, null));
    }

    private static void closeOpen(List<Attempt> list, Attempt.Outcome outcome, String error, String output, Instant now) {
        for (int i = 0; i < list.size(); i++) {
            Attempt a = list.get(i);
            if (a.finishedAt() == null) {
                list.set(i, new Attempt(a.runId(), a.stepIndex(), a.stepName(), a.attempt(), a.startedAt(),
                        now, outcome, error, output));
            }
        }
    }

    private Row held(Claim claim) {
        Row row = rows.get(claim.run().id());
        boolean mine = row != null && row.status == Run.Status.RUNNING && claim.token().equals(row.leaseToken);
        return mine ? row : null;
    }

    @Override
    public synchronized boolean succeedStep(Claim claim, String output, boolean lastStep, Instant now) {
        Row row = held(claim);
        if (row == null) {
            return false;
        }
        if (lastStep) {
            row.status = Run.Status.SUCCEEDED;
        } else {
            row.currentStep++;
        }
        row.attempt = 0;
        row.nextRunAt = now;
        row.leaseToken = null;
        row.leaseUntil = null;
        row.updatedAt = now;
        closeOpen(attempts.get(row.id), Attempt.Outcome.SUCCEEDED, null, output, now);
        return true;
    }

    @Override
    public synchronized boolean failStep(Claim claim, String error, Instant retryAt, Instant now) {
        Row row = held(claim);
        if (row == null) {
            return false;
        }
        if (retryAt == null) {
            row.status = Run.Status.FAILED;
            row.error = error;
        } else {
            row.nextRunAt = retryAt;
        }
        row.leaseToken = null;
        row.leaseUntil = null;
        row.updatedAt = now;
        closeOpen(attempts.get(row.id), Attempt.Outcome.FAILED, error, null, now);
        return true;
    }

    @Override
    public synchronized Optional<Run> find(UUID id) {
        return Optional.ofNullable(rows.get(id)).map(Row::toRun);
    }

    @Override
    public synchronized Optional<Run> findBySubject(String workflow, String subject) {
        return rows.values().stream()
                .filter(r -> r.workflow.equals(workflow) && r.subject.equals(subject)).findFirst().map(Row::toRun);
    }

    @Override
    public synchronized List<Attempt> attempts(UUID runId) {
        return List.copyOf(attempts.getOrDefault(runId, List.of()));
    }

    @Override
    public synchronized List<Run> recent(int limit) {
        List<Run> all = new ArrayList<>();
        for (Row row : rows.values()) {
            all.add(row.toRun());
        }
        all.sort(Comparator.comparing(Run::createdAt).reversed());
        return all.subList(0, Math.min(limit, all.size()));
    }
}
