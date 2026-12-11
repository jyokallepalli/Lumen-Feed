package io.jyothirmai.clearfeed;

import org.springframework.kafka.annotation.KafkaListener;

/** Reads view events from Kafka and counts them. */
public class ViewEventListener {
    private static final System.Logger LOG = System.getLogger(ViewEventListener.class.getName());

    private final VideoStatsRepository stats;

    public ViewEventListener(VideoStatsRepository stats) {
        this.stats = stats;
    }

    @KafkaListener(topics = ViewTracker.TOPIC, groupId = "lumen-stats")
    public void onMessage(String value) {
        ViewEvent event;
        try {
            event = ViewEvent.decode(value);
        } catch (IllegalArgumentException e) {
            // A message nobody can read will never become readable, so retrying would only block the queue.
            LOG.log(System.Logger.Level.WARNING, "Skipping an unreadable view event", e);
            return;
        }
        // A database error is not caught here: Kafka redelivers the message and the id check keeps it from counting twice.
        stats.record(event);
    }
}
