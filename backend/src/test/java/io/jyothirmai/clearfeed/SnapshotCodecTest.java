package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SnapshotCodecTest {
    private static FeedItem item(String title, List<Reason> why) {
        return new FeedItem(UUID.randomUUID(), title, UUID.randomUUID(), "maya",
                Instant.parse("2026-01-10T12:00:00.123Z"), 42, true, false, why);
    }

    @Test
    void anItemSurvivesTheRoundTrip() {
        FeedItem original = item("Sunset: \"best\" of 2026, café ☀",
                List.of(new Reason("following", "You follow @maya", 60),
                        new Reason("less_like_this", "You asked for less from @maya", -50)));
        assertEquals(original, SnapshotCodec.decode(SnapshotCodec.encode(original)));
    }

    @Test
    void theViewCountSurvivesToo() {
        FeedItem base = item("watched", List.of());
        FeedItem original = new FeedItem(base.id(), base.title(), base.ownerId(), base.ownerUsername(),
                base.uploadedAt(), base.likeCount(), base.likedByMe(), base.followingOwner(), base.why(), 1234);
        assertEquals(1234, SnapshotCodec.decode(SnapshotCodec.encode(original)).views());
        assertEquals(0, SnapshotCodec.decode(SnapshotCodec.encode(base)).views());
    }

    @Test
    void anItemWithNoReasonsSurvivesToo() {
        FeedItem original = item("plain", List.of());
        assertEquals(original, SnapshotCodec.decode(SnapshotCodec.encode(original)));
    }

    @Test
    void controlCharactersInATitleCannotBreakTheFormat() {
        FeedItem nasty = item("a\u001fb\u001ec\u001dd\ne", List.of(new Reason("x", "t", 1)));
        FeedItem back = SnapshotCodec.decode(SnapshotCodec.encode(nasty));
        assertEquals("a b c d e", back.title());
        assertEquals(nasty.why(), back.why());
        assertEquals(nasty.id(), back.id());
    }

    @Test
    void garbageIsRejectedNotHalfRead() {
        assertThrows(IllegalArgumentException.class, () -> SnapshotCodec.decode("not a snapshot line"));
        assertThrows(IllegalArgumentException.class, () -> SnapshotCodec.decode(""));
        String good = SnapshotCodec.encode(item("t", List.of()));
        assertThrows(IllegalArgumentException.class, () -> SnapshotCodec.decode(good.replace("42", "forty-two")));
        assertTrue(SnapshotCodec.decode(good).likedByMe());
    }
}
