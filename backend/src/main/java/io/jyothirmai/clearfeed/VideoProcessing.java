package io.jyothirmai.clearfeed;

import java.util.UUID;

/** Starts the work that turns an uploaded video into a watchable one. It must return quickly. */
@FunctionalInterface
public interface VideoProcessing {
    void start(UUID videoId);
}
