package io.jyothirmai.clearfeed;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The "For you" feed. The first page ranks the viewer's candidates and saves the whole ranked
 * list as a snapshot; later pages read from that snapshot, so paging never shifts when a video
 * is uploaded or a like arrives mid-way. A new first page within the reuse window reuses the
 * snapshot too, which is what makes a busy feed cheap. If the cache breaks, the feed is simply
 * ranked fresh: a cache must never be the reason the feed is down.
 */
public class FeedService {
    private static final System.Logger LOG = System.getLogger(FeedService.class.getName());
    private static final String VISITOR = "anon";

    private final Function<UUID, List<FeedRanker.Candidate>> candidates;
    private final Function<UUID, FeedRanker.Prefs> prefs;
    private final Function<UUID, Map<String, Integer>> topics;
    private final FeedCache cache;
    private final Duration reuseFor;
    private final Clock clock;

    /** A feed without topic preferences. */
    public FeedService(Function<UUID, List<FeedRanker.Candidate>> candidates,
                       Function<UUID, FeedRanker.Prefs> prefs,
                       FeedCache cache, Duration reuseFor, Clock clock) {
        this(candidates, prefs, viewer -> Map.of(), cache, reuseFor, clock);
    }

    public FeedService(Function<UUID, List<FeedRanker.Candidate>> candidates,
                       Function<UUID, FeedRanker.Prefs> prefs,
                       Function<UUID, Map<String, Integer>> topics,
                       FeedCache cache, Duration reuseFor, Clock clock) {
        this.candidates = candidates;
        this.prefs = prefs;
        this.topics = topics;
        this.cache = cache;
        this.reuseFor = reuseFor;
        this.clock = clock;
    }

    /** "snapshotId:position". Anything else is a bad request. */
    record Cursor(String snapshotId, int offset) {
        static Cursor parse(String text) {
            int colon = text.indexOf(':');
            if (colon < 0) {
                throw new IllegalArgumentException("Bad cursor");
            }
            String id = text.substring(0, colon);
            UUID.fromString(id); // also guarantees the id is safe to put in a Redis key
            int offset = Integer.parseInt(text.substring(colon + 1));
            if (offset < 0) {
                throw new IllegalArgumentException("Bad cursor");
            }
            return new Cursor(id, offset);
        }

        @Override
        public String toString() {
            return snapshotId + ":" + offset;
        }
    }

    public FeedPage page(UUID viewer, String cursorText, int size) {
        String key = viewer == null ? VISITOR : viewer.toString();
        Cursor cursor = cursorText == null ? null : Cursor.parse(cursorText);
        int offset = cursor == null ? 0 : cursor.offset();
        String snapshotId = cursor != null ? cursor.snapshotId() : attempt(() -> cache.latest(key)).flatMap(o -> o).orElse(null);

        if (snapshotId != null) {
            Optional<FeedPage> hit = fromSnapshot(key, snapshotId, offset, size);
            if (hit.isPresent()) {
                return hit.get();
            }
        }
        return rankFresh(viewer, key, offset, size);
    }

    /** Call after anything that changes what this viewer should see: likes, follows, sliders, hides. */
    public void refresh(UUID viewer) {
        String key = viewer == null ? VISITOR : viewer.toString();
        attempt(() -> {
            cache.forget(key);
            return Boolean.TRUE;
        });
    }

    private Optional<FeedPage> fromSnapshot(String key, String snapshotId, int offset, int size) {
        Optional<Optional<List<String>>> slice = attempt(() -> cache.slice(key, snapshotId, offset, offset + size));
        if (slice.isEmpty() || slice.get().isEmpty()) {
            return Optional.empty(); // expired, never existed, or the cache is down
        }
        List<String> lines = slice.get().get();
        try {
            List<FeedItem> items = lines.stream().limit(size).map(SnapshotCodec::decode).toList();
            String next = lines.size() > size ? new Cursor(snapshotId, offset + size).toString() : null;
            return Optional.of(new FeedPage(items, next, "cache"));
        } catch (IllegalArgumentException e) {
            LOG.log(System.Logger.Level.WARNING, "Ignoring an unreadable feed snapshot", e);
            return Optional.empty();
        }
    }

    private FeedPage rankFresh(UUID viewer, String key, int offset, int size) {
        FeedRanker.Prefs p = viewer == null ? FeedRanker.Prefs.DEFAULT : prefs.apply(viewer);
        Map<String, Integer> topicWeights = viewer == null ? Map.of() : topics.apply(viewer);
        List<FeedItem> all = FeedRanker.rank(candidates.apply(viewer), p, topicWeights, viewer, clock.instant());

        String snapshotId = all.isEmpty() ? null : UUID.randomUUID().toString();
        if (snapshotId != null) {
            attempt(() -> {
                cache.save(key, snapshotId, all.stream().map(SnapshotCodec::encode).toList());
                if (!reuseFor.isZero()) {
                    cache.remember(key, snapshotId, reuseFor);
                }
                return Boolean.TRUE;
            });
        }
        int end = Math.min(all.size(), offset + size);
        List<FeedItem> items = offset >= all.size() ? List.of() : all.subList(offset, end);
        String next = end < all.size() ? new Cursor(snapshotId, end).toString() : null;
        return new FeedPage(items, next, "database");
    }

    /** Runs a cache call; a broken cache is logged and treated as "nothing cached". */
    private static <T> Optional<T> attempt(Supplier<T> call) {
        try {
            return Optional.ofNullable(call.get());
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Feed cache unavailable; ranking without it: " + e);
            return Optional.empty();
        }
    }
}
