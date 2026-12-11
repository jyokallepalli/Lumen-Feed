package io.jyothirmai.clearfeed;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** Used when the cache is switched off (lumen.feed.cache-enabled=false): every page is ranked fresh. */
public class NoopFeedCache implements FeedCache {
    @Override public Optional<String> latest(String viewerKey) { return Optional.empty(); }
    @Override public void save(String viewerKey, String snapshotId, List<String> entries) { }
    @Override public void remember(String viewerKey, String snapshotId, Duration reuseFor) { }
    @Override public Optional<List<String>> slice(String viewerKey, String snapshotId, int from, int to) {
        return Optional.empty();
    }
    @Override public void forget(String viewerKey) { }
}
