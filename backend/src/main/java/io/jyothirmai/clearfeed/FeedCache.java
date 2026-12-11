package io.jyothirmai.clearfeed;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Where ranked feeds are kept for a short time. A snapshot is the whole ranked list for one
 * viewer, saved once and read page by page, so every page comes from the same ranking.
 * A "latest" pointer says which snapshot to reuse for a viewer's first page.
 */
public interface FeedCache {
    /** The id of the snapshot to reuse for this viewer's first page, if one is still fresh. */
    Optional<String> latest(String viewerKey);

    /** Saves the snapshot. Entries are already encoded lines. */
    void save(String viewerKey, String snapshotId, List<String> entries);

    /** Marks a snapshot as the one to reuse, for this long. */
    void remember(String viewerKey, String snapshotId, Duration reuseFor);

    /** Entries from "from" up to and including "to". Empty Optional means the snapshot is gone. */
    Optional<List<String>> slice(String viewerKey, String snapshotId, int from, int to);

    /** Stop reusing the current snapshot. Pages already handed out keep working until they expire. */
    void forget(String viewerKey);
}
