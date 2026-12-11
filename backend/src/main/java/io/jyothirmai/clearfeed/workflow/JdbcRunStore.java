package io.jyothirmai.clearfeed.workflow;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs in PostgreSQL. {@code FOR UPDATE SKIP LOCKED} lets many workers (or servers) claim at once without
 * ever getting the same run: a worker that finds a row locked simply moves on to the next one.
 */
public class JdbcRunStore implements RunStore {
    private static final String RUN_COLUMNS =
            "id, workflow, subject, status, current_step, attempt, next_run_at, error, created_at, updated_at";

    private static final RowMapper<Run> RUN = (rs, row) -> new Run(
            rs.getObject("id", UUID.class),
            rs.getString("workflow"),
            rs.getString("subject"),
            Run.Status.valueOf(rs.getString("status")),
            rs.getInt("current_step"),
            rs.getInt("attempt"),
            rs.getObject("next_run_at", OffsetDateTime.class).toInstant(),
            rs.getString("error"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant());

    private static final RowMapper<Attempt> ATTEMPT = (rs, row) -> {
        OffsetDateTime finished = rs.getObject("finished_at", OffsetDateTime.class);
        String outcome = rs.getString("outcome");
        return new Attempt(
                rs.getObject("run_id", UUID.class),
                rs.getInt("step_index"),
                rs.getString("step_name"),
                rs.getInt("attempt"),
                rs.getObject("started_at", OffsetDateTime.class).toInstant(),
                finished == null ? null : finished.toInstant(),
                outcome == null ? null : Attempt.Outcome.valueOf(outcome),
                rs.getString("error"),
                rs.getString("output"));
    };

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    public JdbcRunStore(JdbcClient jdbc, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    @Override
    public Run create(String workflow, String subject, Instant now) {
        // The no-op update makes RETURNING work for an existing row too, in one statement.
        return jdbc.sql("""
                        INSERT INTO workflow_runs (id, workflow, subject, next_run_at, created_at, updated_at)
                        VALUES (:id, :workflow, :subject, :now, :now, :now)
                        ON CONFLICT (workflow, subject) DO UPDATE SET workflow = EXCLUDED.workflow
                        RETURNING\s""" + RUN_COLUMNS)
                .param("id", UUID.randomUUID())
                .param("workflow", workflow)
                .param("subject", subject)
                .param("now", at(now))
                .query(RUN)
                .single();
    }

    @Override
    public Optional<Claim> claim(Instant now, Duration lease, Collection<String> workflows) {
        if (workflows.isEmpty()) {
            return Optional.empty();
        }
        UUID token = UUID.randomUUID();
        Optional<Run> run = jdbc.sql("""
                        UPDATE workflow_runs
                           SET attempt = attempt + 1, lease_token = :token, lease_until = :until, updated_at = :now
                         WHERE id = (SELECT id FROM workflow_runs
                                      WHERE status = 'RUNNING' AND workflow IN (:workflows) AND next_run_at <= :now
                                        AND (lease_until IS NULL OR lease_until < :now)
                                      ORDER BY next_run_at
                                      LIMIT 1
                                        FOR UPDATE SKIP LOCKED)
                        RETURNING\s""" + RUN_COLUMNS)
                .param("token", token)
                .param("workflows", List.copyOf(workflows))
                .param("until", at(now.plus(lease)))
                .param("now", at(now))
                .query(RUN)
                .optional();
        return run.map(r -> new Claim(r, token, outputsOf(r.id())));
    }

    private Map<String, String> outputsOf(UUID runId) {
        Map<String, String> outputs = new HashMap<>();
        jdbc.sql("SELECT step_name, output FROM workflow_attempts WHERE run_id = :id AND outcome = 'SUCCEEDED'")
                .param("id", runId)
                .query((rs, row) -> {
                    outputs.put(rs.getString("step_name"), rs.getString("output"));
                    return 0;
                })
                .list();
        return outputs;
    }

    @Override
    public void recordStart(Claim claim, String stepName, Instant now) {
        transaction.executeWithoutResult(status -> {
            jdbc.sql("""
                            UPDATE workflow_attempts SET finished_at = :now, outcome = 'ABANDONED'
                             WHERE run_id = :id AND finished_at IS NULL""")
                    .param("now", at(now)).param("id", claim.run().id()).update();
            jdbc.sql("""
                            INSERT INTO workflow_attempts (run_id, step_index, step_name, attempt, started_at)
                            VALUES (:id, :step, :name, :attempt, :now)""")
                    .param("id", claim.run().id())
                    .param("step", claim.run().currentStep())
                    .param("name", stepName)
                    .param("attempt", claim.run().attempt())
                    .param("now", at(now))
                    .update();
        });
    }

    @Override
    public boolean succeedStep(Claim claim, String output, boolean lastStep, Instant now) {
        Boolean accepted = transaction.execute(status -> {
            int updated = jdbc.sql("""
                            UPDATE workflow_runs
                               SET status = CASE WHEN :last THEN 'SUCCEEDED' ELSE 'RUNNING' END,
                                   current_step = CASE WHEN :last THEN current_step ELSE current_step + 1 END,
                                   attempt = 0, next_run_at = :now, lease_token = NULL, lease_until = NULL,
                                   updated_at = :now
                             WHERE id = :id AND lease_token = :token AND status = 'RUNNING'""")
                    .param("last", lastStep).param("now", at(now))
                    .param("id", claim.run().id()).param("token", claim.token())
                    .update();
            if (updated == 0) {
                return false;
            }
            finishAttempt(claim.run().id(), "SUCCEEDED", null, output, now);
            return true;
        });
        return Boolean.TRUE.equals(accepted);
    }

    @Override
    public boolean failStep(Claim claim, String error, Instant retryAt, Instant now) {
        Boolean accepted = transaction.execute(status -> {
            int updated = jdbc.sql("""
                            UPDATE workflow_runs
                               SET status = CASE WHEN CAST(:retry AS TIMESTAMPTZ) IS NULL THEN 'FAILED' ELSE 'RUNNING' END,
                                   error = CASE WHEN CAST(:retry AS TIMESTAMPTZ) IS NULL THEN :error ELSE error END,
                                   next_run_at = COALESCE(CAST(:retry AS TIMESTAMPTZ), next_run_at),
                                   lease_token = NULL, lease_until = NULL, updated_at = :now
                             WHERE id = :id AND lease_token = :token AND status = 'RUNNING'""")
                    .param("retry", retryAt == null ? null : at(retryAt))
                    .param("error", error).param("now", at(now))
                    .param("id", claim.run().id()).param("token", claim.token())
                    .update();
            if (updated == 0) {
                return false;
            }
            finishAttempt(claim.run().id(), "FAILED", error, null, now);
            return true;
        });
        return Boolean.TRUE.equals(accepted);
    }

    private void finishAttempt(UUID runId, String outcome, String error, String output, Instant now) {
        jdbc.sql("""
                        UPDATE workflow_attempts SET finished_at = :now, outcome = :outcome, error = :error, output = :output
                         WHERE run_id = :id AND finished_at IS NULL""")
                .param("now", at(now)).param("outcome", outcome).param("error", error).param("output", output)
                .param("id", runId)
                .update();
    }

    @Override
    public Optional<Run> find(UUID id) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM workflow_runs WHERE id = :id")
                .param("id", id).query(RUN).optional();
    }

    @Override
    public Optional<Run> findBySubject(String workflow, String subject) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM workflow_runs WHERE workflow = :workflow AND subject = :subject")
                .param("workflow", workflow).param("subject", subject).query(RUN).optional();
    }

    @Override
    public List<Attempt> attempts(UUID runId) {
        return jdbc.sql("""
                        SELECT run_id, step_index, step_name, attempt, started_at, finished_at, outcome, error, output
                          FROM workflow_attempts WHERE run_id = :id ORDER BY id""")
                .param("id", runId).query(ATTEMPT).list();
    }

    @Override
    public List<Run> recent(int limit) {
        return jdbc.sql("SELECT " + RUN_COLUMNS + " FROM workflow_runs ORDER BY created_at DESC, id DESC LIMIT :limit")
                .param("limit", limit).query(RUN).list();
    }
}
