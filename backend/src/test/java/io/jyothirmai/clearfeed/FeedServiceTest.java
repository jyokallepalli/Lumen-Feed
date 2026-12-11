package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class FeedServiceTest {
    private static final Instant NOW = Instant.parse("2026-01-10T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID VIEWER = UUID.randomUUID();

    /** Videos "v0" (newest) to "v{n-1}" (oldest); the database stand-in counts how often it is asked. */
    private final List<FeedRanker.Candidate> db = new ArrayList<>();
    private final AtomicInteger rankings = new AtomicInteger();
    private final InMemoryFeedCache cache = new InMemoryFeedCache();

    private FeedService service(FeedCache cache) {
        return new FeedService(viewer -> {
            rankings.incrementAndGet();
            return List.copyOf(db);
        }, viewer -> new FeedRanker.Prefs(100, 0, 0, 0), cache, Duration.ofSeconds(30), CLOCK);
    }

    private void addVideo(String title, int ageMinutes) {
        FeedItem item = new FeedItem(UUID.nameUUIDFromBytes(title.getBytes()), title, UUID.randomUUID(), "maya",
                NOW.minusSeconds(ageMinutes * 60L), 0, false, false, List.of());
        db.add(new FeedRanker.Candidate(item, 0));
    }

    private void fiveVideos() {
        for (int i = 0; i < 5; i++) {
            addVideo("v" + i, i + 1); // v0 is the newest
        }
    }

    private static List<String> titles(FeedPage page) {
        return page.items().stream().map(FeedItem::title).toList();
    }

    @Test
    void theFirstPageIsRankedThenTheNextFirstPageComesFromTheCache() {
        fiveVideos();
        FeedService feeds = service(cache);
        FeedPage first = feeds.page(VIEWER, null, 2);
        FeedPage again = feeds.page(VIEWER, null, 2);
        assertEquals("database", first.source());
        assertEquals("cache", again.source());
        assertEquals(List.of("v0", "v1"), titles(again));
        assertEquals(1, rankings.get());
    }

    @Test
    void pagingStaysOnOneRankingEvenWhenANewVideoArrivesMidWay() {
        fiveVideos();
        FeedService feeds = service(cache);
        FeedPage p1 = feeds.page(VIEWER, null, 2);
        addVideo("brand new", 0); // would have been first, and would have shifted every position
        FeedPage p2 = feeds.page(VIEWER, p1.nextCursor(), 2);
        FeedPage p3 = feeds.page(VIEWER, p2.nextCursor(), 2);
        assertEquals(List.of("v0", "v1"), titles(p1));
        assertEquals(List.of("v2", "v3"), titles(p2));
        assertEquals(List.of("v4"), titles(p3));
        assertEquals("cache", p2.source());
        assertEquals(null, p3.nextCursor());
        assertEquals(1, rankings.get());
    }

    @Test
    void refreshMakesTheNextFirstPageRankAgain() {
        fiveVideos();
        FeedService feeds = service(cache);
        feeds.page(VIEWER, null, 2);
        addVideo("brand new", 0);
        feeds.refresh(VIEWER);
        FeedPage fresh = feeds.page(VIEWER, null, 2);
        assertEquals("database", fresh.source());
        assertEquals("brand new", fresh.items().get(0).title());
    }

    @Test
    void visitorsShareOneSnapshotButEachViewerHasTheirOwn() {
        fiveVideos();
        FeedService feeds = service(cache);
        feeds.page(null, null, 2);
        assertEquals("cache", feeds.page(null, null, 2).source());
        assertEquals("database", feeds.page(VIEWER, null, 2).source());
    }

    @Test
    void aSnapshotThatExpiredMidWayFallsBackToAFreshRanking() {
        fiveVideos();
        FeedService feeds = service(cache);
        FeedPage p1 = feeds.page(VIEWER, null, 2);
        cache.expireAll();
        FeedPage p2 = feeds.page(VIEWER, p1.nextCursor(), 2);
        assertEquals("database", p2.source());
        assertEquals(List.of("v2", "v3"), titles(p2));
    }

    @Test
    void aBrokenCacheNeverBreaksTheFeed() {
        fiveVideos();
        FeedCache broken = new FeedCache() {
            private <T> T down() { throw new IllegalStateException("redis is down"); }
            @Override public Optional<String> latest(String k) { return down(); }
            @Override public void save(String k, String s, List<String> e) { down(); }
            @Override public void remember(String k, String s, Duration d) { down(); }
            @Override public Optional<List<String>> slice(String k, String s, int f, int t) { return down(); }
            @Override public void forget(String k) { down(); }
        };
        FeedService feeds = service(broken);
        FeedPage p1 = feeds.page(VIEWER, null, 2);
        FeedPage p2 = feeds.page(VIEWER, p1.nextCursor(), 2);
        feeds.refresh(VIEWER); // must not throw either
        assertEquals(List.of("v0", "v1"), titles(p1));
        assertEquals(List.of("v2", "v3"), titles(p2));
        assertEquals("database", p2.source());
    }

    @Test
    void anUnreadableSnapshotIsIgnoredAndRankedAgain() {
        fiveVideos();
        FeedService feeds = service(cache);
        feeds.page(VIEWER, null, 2);
        cache.snapshots.replaceAll((k, v) -> List.of("garbage", "garbage"));
        FeedPage page = feeds.page(VIEWER, null, 2);
        assertEquals("database", page.source());
        assertEquals(List.of("v0", "v1"), titles(page));
    }

    @Test
    void anEmptyFeedIsFineAndSavesNothing() {
        FeedPage page = service(cache).page(VIEWER, null, 10);
        assertTrue(page.items().isEmpty());
        assertEquals(null, page.nextCursor());
        assertTrue(cache.snapshots.isEmpty());
    }

    @Test
    void badCursorsAreRejected() {
        FeedService feeds = service(cache);
        assertThrows(IllegalArgumentException.class, () -> feeds.page(VIEWER, "nonsense", 2));
        assertThrows(IllegalArgumentException.class, () -> feeds.page(VIEWER, "not-a-uuid:3", 2));
        assertThrows(IllegalArgumentException.class, () -> feeds.page(VIEWER, UUID.randomUUID() + ":-1", 2));
        assertThrows(IllegalArgumentException.class, () -> feeds.page(VIEWER, UUID.randomUUID() + ":abc", 2));
    }

    @Test
    void withReuseTurnedOffEveryFirstPageIsRankedFresh() {
        fiveVideos();
        FeedService feeds = new FeedService(viewer -> { rankings.incrementAndGet(); return List.copyOf(db); },
                viewer -> FeedRanker.Prefs.DEFAULT, cache, Duration.ZERO, CLOCK);
        feeds.page(VIEWER, null, 2);
        assertEquals("database", feeds.page(VIEWER, null, 2).source());
        assertEquals(2, rankings.get());
    }
}
