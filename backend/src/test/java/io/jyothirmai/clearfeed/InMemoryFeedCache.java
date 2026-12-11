package io.jyothirmai.clearfeed;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** A feed cache that lives in a map, so FeedService can be tested without Redis. */
class InMemoryFeedCache implements FeedCache {
    final Map<String, List<String>> snapshots = new HashMap<>();
    final Map<String, String> latest = new HashMap<>();

    @Override
    public Optional<String> latest(String viewerKey) {
        return Optional.ofNullable(latest.get(viewerKey));
    }

    @Override
    public void save(String viewerKey, String snapshotId, List<String> entries) {
        snapshots.put(viewerKey + ":" + snapshotId, List.copyOf(entries));
    }

    @Override
    public void remember(String viewerKey, String snapshotId, Duration reuseFor) {
        latest.put(viewerKey, snapshotId);
    }

    @Override
    public Optional<List<String>> slice(String viewerKey, String snapshotId, int from, int to) {
        List<String> all = snapshots.get(viewerKey + ":" + snapshotId);
        if (all == null) {
            return Optional.empty();
        }
        return Optional.of(from >= all.size() ? List.of() : all.subList(from, Math.min(all.size(), to + 1)));
    }

    @Override
    public void forget(String viewerKey) {
        latest.remove(viewerKey);
    }

    /** Simulates Redis dropping a snapshot (expiry or restart). */
    void expireAll() {
        snapshots.clear();
        latest.clear();
    }
}
