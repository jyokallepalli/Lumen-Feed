package io.jyothirmai.clearfeed.llm;

import java.time.Duration;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Shares answers between servers through Redis. If Redis is down it behaves as an empty cache. */
public class RedisLlmCache implements LlmCache {
    private static final System.Logger LOG = System.getLogger(RedisLlmCache.class.getName());
    private static final String PREFIX = "lumen:llm:";

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public RedisLlmCache(StringRedisTemplate redis, Duration ttl) {
        this.redis = redis;
        this.ttl = ttl;
    }

    @Override
    public Optional<String> get(String key) {
        try {
            return Optional.ofNullable(redis.opsForValue().get(PREFIX + key));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "LLM cache read failed: " + e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void put(String key, String value) {
        try {
            redis.opsForValue().set(PREFIX + key, value, ttl);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "LLM cache write failed: " + e.getMessage());
        }
    }
}
