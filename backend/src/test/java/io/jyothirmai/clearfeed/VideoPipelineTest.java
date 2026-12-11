package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.jyothirmai.clearfeed.llm.Description;
import io.jyothirmai.clearfeed.llm.InMemoryLlmCache;
import io.jyothirmai.clearfeed.llm.LlmGateway;
import io.jyothirmai.clearfeed.llm.VideoDescriber;
import io.jyothirmai.clearfeed.workflow.Attempt;
import io.jyothirmai.clearfeed.workflow.InMemoryRunStore;
import io.jyothirmai.clearfeed.workflow.Run;
import io.jyothirmai.clearfeed.workflow.TestClock;
import io.jyothirmai.clearfeed.workflow.Workflow;
import io.jyothirmai.clearfeed.workflow.WorkflowEngine;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The upload pipeline run by the real engine (in-memory store, hand-moved clock, no model, no ffmpeg). */
class VideoPipelineTest {
    private static final UUID OWNER = UUID.randomUUID();
    private static final Duration LEASE = Duration.ofMinutes(10);

    private final TestClock clock = new TestClock();
    private final InMemoryCatalog catalog = new InMemoryCatalog();
    private final Map<UUID, Description> descriptions = new HashMap<>();
    private VideoStore store;

    private Video upload(String title) throws IOException {
        if (store == null) {
            store = new VideoStore(Files.createTempDirectory("clearfeed"));
        }
        UUID id = UUID.randomUUID();
        String type = store.save(id, new ByteArrayInputStream(
                new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'}));
        return catalog.insert(id, OWNER, title, type);
    }

    private WorkflowEngine engine(VideoProcessor processor) throws IOException {
        if (store == null) {
            store = new VideoStore(Files.createTempDirectory("clearfeed"));
        }
        LlmGateway noModels = new LlmGateway(List.of(), new InMemoryLlmCache(10, Duration.ofMinutes(1), clock),
                Duration.ofSeconds(1));
        Workflow pipeline = VideoPipeline.create(store, catalog, processor, new VideoDescriber(noModels),
                descriptions::put, Duration.ofSeconds(60));
        return new WorkflowEngine(new InMemoryRunStore(), List.of(pipeline), LEASE, clock);
    }

    private static void drain(WorkflowEngine engine) {
        while (engine.runOnce()) { /* keep going until nothing is due */ }
    }

    @Test
    void anUploadBecomesReadyAndGetsATitleAndTags() throws Exception {
        Video video = upload("Sourdough bread baking tips");
        try (WorkflowEngine engine = engine((in, thumb, small) -> { })) {
            Run run = engine.start(VideoPipeline.NAME, video.id().toString());
            drain(engine);

            assertEquals(Run.Status.SUCCEEDED, engine.find(run.id()).orElseThrow().status());
            assertEquals(Video.Status.READY, catalog.find(video.id()).orElseThrow().status());
            Description description = descriptions.get(video.id());
            assertEquals("local", description.provider()); // no model was configured, so the built-in rules wrote it
            assertTrue(description.tags().contains("sourdough"));
            assertEquals(List.of("validate", "process", "publish", "describe"),
                    engine.attempts(run.id()).stream().map(Attempt::stepName).toList());
        }
    }

    @Test
    void aFlakyProcessorIsRetriedAndTheVideoStillGetsPublished() throws Exception {
        Video video = upload("Flaky");
        AtomicInteger calls = new AtomicInteger();
        try (WorkflowEngine engine = engine((in, thumb, small) -> {
            if (calls.incrementAndGet() < 3) {
                throw new IOException("ffmpeg crashed");
            }
        })) {
            Run run = engine.start(VideoPipeline.NAME, video.id().toString());
            drain(engine);
            assertEquals(Video.Status.PROCESSING, catalog.find(video.id()).orElseThrow().status());
            clock.advance(Duration.ofSeconds(5));
            drain(engine);
            clock.advance(Duration.ofSeconds(10));
            drain(engine);

            assertEquals(3, calls.get());
            assertEquals(Video.Status.READY, catalog.find(video.id()).orElseThrow().status());
            assertEquals(Run.Status.SUCCEEDED, engine.find(run.id()).orElseThrow().status());
        }
    }

    @Test
    void aVideoThatCannotBeProcessedEndsUpFailedAndOthersAreUnaffected() throws Exception {
        Video bad = upload("bad");
        Video good = upload("good");
        try (WorkflowEngine engine = engine((in, thumb, small) -> {
            if (in.equals(store.file(bad.id()))) {
                throw new IOException("boom");
            }
        })) {
            engine.start(VideoPipeline.NAME, bad.id().toString());
            engine.start(VideoPipeline.NAME, good.id().toString());
            for (int i = 0; i < 5; i++) {
                drain(engine);
                clock.advance(Duration.ofSeconds(30));
            }
            assertEquals(Video.Status.FAILED, catalog.find(bad.id()).orElseThrow().status());
            assertEquals(Video.Status.READY, catalog.find(good.id()).orElseThrow().status());
        }
    }

    @Test
    void aMissingFileFailsAtOnceWithoutRetries() throws Exception {
        Video video = upload("gone");
        Files.delete(store.file(video.id()));
        try (WorkflowEngine engine = engine((in, thumb, small) -> { })) {
            Run run = engine.start(VideoPipeline.NAME, video.id().toString());
            drain(engine);
            assertEquals(Run.Status.FAILED, engine.find(run.id()).orElseThrow().status());
            assertEquals(1, engine.attempts(run.id()).size());
            assertEquals(Video.Status.FAILED, catalog.find(video.id()).orElseThrow().status());
        }
    }

    @Test
    void aPublishedVideoStaysWatchableEvenIfTheLastStepFails() throws Exception {
        Video video = upload("keeps working");
        LlmGateway noModels = new LlmGateway(List.of(), new InMemoryLlmCache(1, Duration.ofMinutes(1), clock),
                Duration.ofSeconds(1));
        Workflow pipeline = VideoPipeline.create(store, catalog, (in, thumb, small) -> { }, new VideoDescriber(noModels),
                (id, d) -> {
                    throw new IllegalStateException("database down");
                }, Duration.ofSeconds(60));
        try (WorkflowEngine engine = new WorkflowEngine(new InMemoryRunStore(), List.of(pipeline), LEASE, clock)) {
            Run run = engine.start(VideoPipeline.NAME, video.id().toString());
            for (int i = 0; i < 6; i++) {
                drain(engine);
                clock.advance(Duration.ofSeconds(30));
            }
            assertEquals(Run.Status.FAILED, engine.find(run.id()).orElseThrow().status());
            assertEquals(Video.Status.READY, catalog.find(video.id()).orElseThrow().status());
        }
    }

    @Test
    void startingTheSameVideoTwiceProcessesItOnce() throws Exception {
        Video video = upload("once");
        AtomicInteger calls = new AtomicInteger();
        try (WorkflowEngine engine = engine((in, thumb, small) -> calls.incrementAndGet())) {
            engine.start(VideoPipeline.NAME, video.id().toString());
            engine.start(VideoPipeline.NAME, video.id().toString());
            drain(engine);
            assertEquals(1, calls.get());
        }
    }
}
