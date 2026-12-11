package io.jyothirmai.clearfeed;

import io.jyothirmai.clearfeed.llm.Description;
import io.jyothirmai.clearfeed.llm.VideoDescriber;
import io.jyothirmai.clearfeed.workflow.PermanentFailure;
import io.jyothirmai.clearfeed.workflow.Retry;
import io.jyothirmai.clearfeed.workflow.Workflow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * What happens to an uploaded video, as a workflow: check the upload, make the thumbnail and small copy,
 * publish it, then ask a model for a title and tags. Publishing comes before the model step on purpose: a
 * video should not wait for (or be lost to) an optional extra. Every step can safely run twice.
 */
public final class VideoPipeline {
    public static final String NAME = "process-video";

    private VideoPipeline() { }

    public static Workflow create(VideoStore store, VideoCatalog catalog, VideoProcessor processor,
                                  VideoDescriber describer, BiConsumer<UUID, Description> saveDescription,
                                  Duration processTimeout) {
        return Workflow.named(NAME)
                .step("validate", Retry.none(), Duration.ofSeconds(30), ctx -> {
                    UUID id = idOf(ctx.subject());
                    Video video = catalog.find(id).orElseThrow(() -> new PermanentFailure("The video no longer exists"));
                    Path file = store.file(id);
                    if (!Files.isRegularFile(file) || Files.size(file) == 0) {
                        throw new PermanentFailure("The uploaded file is missing or empty");
                    }
                    return video.title();
                })
                .step("process", Retry.of(3, Duration.ofSeconds(5)), processTimeout, ctx -> {
                    UUID id = idOf(ctx.subject());
                    try {
                        processor.process(store.file(id), store.thumbnailFile(id), store.smallFile(id));
                    } catch (IOException e) {
                        throw new IOException("Could not make the thumbnail and small copy: " + e.getMessage(), e);
                    }
                    return "thumbnail and small copy ready";
                })
                .step("publish", Retry.of(5, Duration.ofSeconds(1)), Duration.ofSeconds(30), ctx -> {
                    catalog.setStatus(idOf(ctx.subject()), Video.Status.READY);
                    return "published";
                })
                .step("describe", Retry.of(3, Duration.ofSeconds(10)), Duration.ofSeconds(90), ctx -> {
                    Description description = describer.describe(ctx.outputs().get("validate"));
                    saveDescription.accept(idOf(ctx.subject()), description);
                    return description.tags().size() + " tags from " + description.provider();
                })
                .onFailure((subject, error) -> {
                    UUID id = idOf(subject);
                    // Only a video that never got published is marked failed; a published one stays watchable.
                    catalog.find(id).filter(v -> v.status() == Video.Status.PROCESSING)
                            .ifPresent(v -> catalog.setStatus(id, Video.Status.FAILED));
                })
                .build();
    }

    private static UUID idOf(String subject) {
        try {
            return UUID.fromString(subject);
        } catch (IllegalArgumentException e) {
            throw new PermanentFailure("Not a video id: " + subject);
        }
    }
}
