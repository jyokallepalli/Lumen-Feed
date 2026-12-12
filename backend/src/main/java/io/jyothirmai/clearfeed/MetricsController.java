package io.jyothirmai.clearfeed;

import io.jyothirmai.clearfeed.llm.LlmGateway;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** A health check and a few totals, for an operator or a status page. No personal data. */
@RestController
public class MetricsController {
    public record Metrics(long users, long videos, long views, long comments,
                          Map<String, Long> workflowRuns, Map<String, Long> llm) { }

    private final JdbcClient jdbc;
    private final LlmGateway gateway;

    public MetricsController(JdbcClient jdbc, LlmGateway gateway) {
        this.jdbc = jdbc;
        this.gateway = gateway;
    }

    /** 200 when the database answers, 503 when it does not. */
    @GetMapping("/api/health")
    public Map<String, String> health() {
        try {
            jdbc.sql("SELECT 1").query(Integer.class).single();
            return Map.of("status", "ok");
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Database unavailable");
        }
    }

    @GetMapping("/api/metrics")
    public Metrics metrics() {
        Map<String, Long> runs = new LinkedHashMap<>();
        for (String status : new String[] {"RUNNING", "SUCCEEDED", "FAILED"}) {
            runs.put(status, 0L);
        }
        jdbc.sql("SELECT status, count(*) AS n FROM workflow_runs GROUP BY status")
                .query((rs, row) -> {
                    runs.put(rs.getString("status"), rs.getLong("n"));
                    return null;
                })
                .list();
        return new Metrics(
                count("SELECT count(*) FROM users"),
                count("SELECT count(*) FROM videos WHERE status = 'READY'"),
                count("SELECT COALESCE(sum(views), 0) FROM video_stats"),
                count("SELECT count(*) FROM comments"),
                runs,
                gateway.stats());
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }
}
