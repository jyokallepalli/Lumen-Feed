package io.jyothirmai.clearfeed;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Hands a view to Kafka and returns at once. A view count is nice to have, not worth a failed
 * request, so if Kafka is slow or down the event is dropped and logged, and playing a video
 * still works.
 */
public class ViewTracker {
    public static final String TOPIC = "video-events";
    private static final System.Logger LOG = System.getLogger(ViewTracker.class.getName());

    private final Consumer<ViewEvent> sink;

    public ViewTracker(Consumer<ViewEvent> sink) {
        this.sink = sink;
    }

    /** Returns true if the event was handed over, false if it was dropped. */
    public boolean track(UUID videoId, UUID userId) {
        try {
            sink.accept(ViewEvent.now(videoId, userId));
            return true;
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Dropping a view event; Kafka is unavailable: " + e);
            return false;
        }
    }
}
