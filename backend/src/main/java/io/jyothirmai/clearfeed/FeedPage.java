package io.jyothirmai.clearfeed;

import java.util.List;

/**
 * One page of the feed. nextCursor is null on the last page; send it back as "after" to get the
 * next one. source says where the page came from: "cache" (a Redis snapshot) or "database"
 * (ranked just now), which makes the cache easy to see and to test.
 */
public record FeedPage(List<FeedItem> items, String nextCursor, String source) { }
