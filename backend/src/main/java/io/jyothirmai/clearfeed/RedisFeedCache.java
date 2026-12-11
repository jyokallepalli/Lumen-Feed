package io.jyothirmai.clearfeed;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Snapshots as Redis lists: one list per snapshot (RPUSH to write, LRANGE to read a page), and
 * one small string per viewer pointing at the snapshot to reuse. Every key expires by itself.
 */
public class RedisFeedCache implements FeedCache {
    private final StringRedisTemplate redis;
    private final Duration snapshotTtl;

    public RedisFeedCache(StringRedisTemplate redis, Duration snapshotTtl) {
        this.redis = redis;
        this.snapshotTtl = snapshotTtl;
    }

    static String snapshotKey(String viewerKey, String snapshotId) {
        return "lumen:feed:snap:" + viewerKey + ":" + snapshotId;
    }

    static String latestKey(String viewerKey) {
        return "lumen:feed:latest:" + viewerKey;
    }

    @Override
    public Optional<String> latest(String viewerKey) {
        return Optional.ofNullable(redis.opsForValue().get(latestKey(viewerKey)));
    }

    @Override
    public void save(String viewerKey, String snapshotId, List<String> entries) {
        if (entries.isEmpty()) {
            return; // Redis has no empty lists
        }
        String key = snapshotKey(viewerKey, snapshotId);
        redis.opsForList().rightPushAll(key, entries);
        redis.expire(key, snapshotTtl);
    }

    @Override
    public void remember(String viewerKey, String snapshotId, Duration reuseFor) {
        redis.opsForValue().set(latestKey(viewerKey), snapshotId, reuseFor);
    }

    @Override
    public Optional<List<String>> slice(String viewerKey, String snapshotId, int from, int to) {
        String key = snapshotKey(viewerKey, snapshotId);
        Long length = redis.opsForList().size(key);
        if (length == null || length == 0) {
            return Optional.empty();
        }
        List<String> entries = redis.opsForList().range(key, from, to);
        return Optional.of(entries == null ? List.of() : entries);
    }

    @Override
    public void forget(String viewerKey) {
        redis.delete(latestKey(viewerKey));
    }
}
