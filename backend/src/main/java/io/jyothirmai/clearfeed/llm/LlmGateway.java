package io.jyothirmai.clearfeed.llm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * The one door to language models. Callers ask a question; the gateway answers from its cache, or tries the
 * providers in order, skipping any that is rate limited or whose circuit breaker is open, giving each a
 * time limit, and accepting an answer only if the caller's check passes (so a rambling or malformed answer
 * moves on to the next provider instead of reaching the caller).
 */
public class LlmGateway implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(LlmGateway.class.getName());

    /** A provider plus the protections around it. */
    public record Guarded(LlmProvider provider, CircuitBreaker breaker, TokenBucket limit) { }

    private final List<Guarded> providers;
    private final LlmCache cache;
    private final Duration timeout;
    private final ExecutorService calls = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "llm-call");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, AtomicLong> counters = new ConcurrentHashMap<>();

    public LlmGateway(List<Guarded> providers, LlmCache cache, Duration timeout) {
        this.providers = List.copyOf(providers);
        this.cache = cache;
        this.timeout = timeout;
    }

    /** Convenience: wraps each provider with a default breaker (3 failures, 30 s) and limit (20 calls/s burst 40). */
    public static LlmGateway of(List<LlmProvider> providers, LlmCache cache, Duration timeout, Clock clock) {
        List<Guarded> guarded = providers.stream()
                .map(p -> new Guarded(p, new CircuitBreaker(3, Duration.ofSeconds(30), clock),
                        new TokenBucket(40, 20, clock)))
                .toList();
        return new LlmGateway(guarded, cache, timeout);
    }

    public Completion complete(String system, String user, Predicate<String> acceptable) throws IOException {
        String key = cacheKey(system, user);
        Optional<String> hit = cache.get(key);
        if (hit.isPresent() && acceptable.test(hit.get())) {
            count("cache_hits");
            return new Completion(hit.get(), "cache", true);
        }
        for (Guarded guarded : providers) {
            String name = guarded.provider().name();
            if (!guarded.breaker().allow()) {
                count(name + ".skipped_breaker");
                continue;
            }
            if (!guarded.limit().tryTake()) {
                guarded.breaker().release(); // the call never happened, so neither a success nor a failure
                count(name + ".skipped_rate_limit");
                continue;
            }
            count(name + ".calls");
            try {
                String answer = callWithTimeout(guarded.provider(), system, user);
                if (answer == null || !acceptable.test(answer)) {
                    // A provider that answers badly is not "down", so the breaker is left alone.
                    guarded.breaker().success();
                    count(name + ".rejected_answers");
                    continue;
                }
                guarded.breaker().success();
                cache.put(key, answer);
                return new Completion(answer, name, false);
            } catch (IOException | RuntimeException e) {
                guarded.breaker().failure();
                count(name + ".failures");
                LOG.log(System.Logger.Level.WARNING, "LLM provider " + name + " failed: " + e.getMessage());
            }
        }
        throw new LlmUnavailableException("No provider could answer");
    }

    private String callWithTimeout(LlmProvider provider, String system, String user) throws IOException {
        Future<String> future = calls.submit(() -> provider.complete(system, user));
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new IOException("timed out after " + timeout.toMillis() + " ms");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw cause instanceof IOException io ? io : new IOException(String.valueOf(cause), cause);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    private void count(String name) {
        counters.computeIfAbsent(name, k -> new AtomicLong()).incrementAndGet();
    }

    /** How often each thing happened since the server started, for the stats endpoint. */
    public Map<String, Long> stats() {
        Map<String, Long> sorted = new TreeMap<>();
        counters.forEach((name, value) -> sorted.put(name, value.get()));
        return new LinkedHashMap<>(sorted);
    }

    static String cacheKey(String system, String user) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(system.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(user.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        calls.shutdownNow();
    }
}
