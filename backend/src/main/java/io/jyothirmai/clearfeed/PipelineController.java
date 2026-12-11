package io.jyothirmai.clearfeed;

import io.jyothirmai.clearfeed.llm.Description;
import io.jyothirmai.clearfeed.llm.LlmGateway;
import io.jyothirmai.clearfeed.llm.VideoAiRepository;
import io.jyothirmai.clearfeed.workflow.Attempt;
import io.jyothirmai.clearfeed.workflow.Run;
import io.jyothirmai.clearfeed.workflow.WorkflowEngine;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** What happened to an upload (for its owner), the suggested title and tags, and the gateway's counters. */
@RestController
public class PipelineController {
    /** One try of one step. The step's saved output is internal and is not shown. */
    public record Step(String step, int attempt, String outcome, Instant startedAt, Instant finishedAt, String error) { }

    public record RunView(String status, String error, List<Step> steps) { }

    private final WorkflowEngine engine;
    private final VideoCatalog catalog;
    private final VideoAiRepository ai;
    private final LlmGateway gateway;

    public PipelineController(WorkflowEngine engine, VideoCatalog catalog, VideoAiRepository ai, LlmGateway gateway) {
        this.engine = engine;
        this.catalog = catalog;
        this.ai = ai;
        this.gateway = gateway;
    }

    /** Needs a login (see WebConfig). Someone else's video looks the same as one that does not exist. */
    @GetMapping("/api/videos/{id}/run")
    public RunView run(@PathVariable("id") UUID id, @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        Video video = catalog.find(id).filter(v -> v.ownerId().equals(userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Run run = engine.findBySubject(VideoPipeline.NAME, video.id().toString())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        List<Step> steps = engine.attempts(run.id()).stream().map(PipelineController::view).toList();
        return new RunView(run.status().name(), run.error(), steps);
    }

    private static Step view(Attempt a) {
        return new Step(a.stepName(), a.attempt(), a.outcome() == null ? "RUNNING" : a.outcome().name(),
                a.startedAt(), a.finishedAt(), a.error());
    }

    @GetMapping("/api/videos/{id}/ai")
    public Description description(@PathVariable("id") UUID id) {
        return ai.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/api/llm/stats")
    public Map<String, Long> stats() {
        return gateway.stats();
    }
}
