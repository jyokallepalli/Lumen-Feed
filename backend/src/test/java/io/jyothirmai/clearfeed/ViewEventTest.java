package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ViewEventTest {
    @Test
    void anEventSurvivesTheRoundTrip() {
        ViewEvent event = new ViewEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Instant.ofEpochMilli(1_768_000_000_123L));
        assertEquals(event, ViewEvent.decode(event.encode()));
    }

    @Test
    void aVisitorHasNoUserId() {
        ViewEvent event = ViewEvent.now(UUID.randomUUID(), null);
        ViewEvent back = ViewEvent.decode(event.encode());
        assertEquals(null, back.userId());
        assertEquals(event.id(), back.id());
    }

    @Test
    void everyEventGetsItsOwnId() {
        UUID video = UUID.randomUUID();
        assertTrue(!ViewEvent.now(video, null).id().equals(ViewEvent.now(video, null).id()));
    }

    @Test
    void garbageIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ViewEvent.decode(""));
        assertThrows(IllegalArgumentException.class, () -> ViewEvent.decode("a\tb\tc\td"));
        assertThrows(IllegalArgumentException.class, () -> ViewEvent.decode("only\tthree\tfields"));
    }

    @Test
    void theTrackerHandsOverTheEvent() {
        List<ViewEvent> sent = new ArrayList<>();
        UUID video = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        assertTrue(new ViewTracker(sent::add).track(video, user));
        assertEquals(1, sent.size());
        assertEquals(video, sent.get(0).videoId());
        assertEquals(user, sent.get(0).userId());
    }

    @Test
    void aDeadKafkaDropsTheEventInsteadOfFailingThePlay() {
        ViewTracker tracker = new ViewTracker(event -> { throw new IllegalStateException("broker down"); });
        assertEquals(false, tracker.track(UUID.randomUUID(), null));
    }
}
