package io.jyothirmai.clearfeed.llm;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** A small cache with a size limit (oldest-used entries go first) and an expiry time. */
public class InMemoryLlmCache implements LlmCache {
    private record Entry(String value, Instant expires) { }

    private final Map<String, Entry> entries;
    private final Duration ttl;
    private final Clock clock;

    public InMemoryLlmCache(int maxEntries, Duration ttl, Clock clock) {
        this.ttl = ttl;
        this.clock = clock;
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > maxEntries;
            }
        };
    }

    @Override
    public synchronized Optional<String> get(String key) {
        Entry entry = entries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.expires().isBefore(clock.instant())) {
            entries.remove(key);
            return Optional.empty();
        }
        return Optional.of(entry.value());
    }

    @Override
    public synchronized void put(String key, String value) {
        entries.put(key, new Entry(value, clock.instant().plus(ttl)));
    }
}
