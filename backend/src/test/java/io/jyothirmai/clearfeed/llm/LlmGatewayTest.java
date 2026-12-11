package io.jyothirmai.clearfeed.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.jyothirmai.clearfeed.workflow.TestClock;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LlmGatewayTest {
    private static final Duration TIMEOUT = Duration.ofMillis(500);

    private final TestClock clock = new TestClock();

    /** A provider whose behaviour the test controls, counting calls. */
    private static final class Fake implements LlmProvider {
        final String name;
        final AtomicInteger calls = new AtomicInteger();
        volatile String answer = "ok";
        volatile boolean fail;
        volatile long sleepMillis;

        Fake(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String complete(String system, String user) throws IOException {
            calls.incrementAndGet();
            if (sleepMillis > 0) {
                try {
                    Thread.sleep(sleepMillis);
                } catch (InterruptedException e) {
                    throw new IOException("interrupted");
                }
            }
            if (fail) {
                throw new IOException("down");
            }
            return answer;
        }
    }

    private LlmGateway gateway(Fake... providers) {
        return LlmGateway.of(List.of(providers), new InMemoryLlmCache(100, Duration.ofHours(1), clock), TIMEOUT, clock);
    }

    @Test
    void usesTheFirstProviderThatAnswers() throws Exception {
        Fake first = new Fake("first");
        Fake second = new Fake("second");
        Completion c = gateway(first, second).complete("sys", "hello", a -> true);
        assertEquals("first", c.provider());
        assertEquals("ok", c.text());
        assertEquals(0, second.calls.get());
    }

    @Test
    void movesToTheNextProviderWhenOneFails() throws Exception {
        Fake first = new Fake("first");
        first.fail = true;
        Fake second = new Fake("second");
        assertEquals("second", gateway(first, second).complete("sys", "hello", a -> true).provider());
    }

    @Test
    void theSameQuestionIsAnsweredFromTheCache() throws Exception {
        Fake only = new Fake("only");
        LlmGateway gateway = gateway(only);
        Completion first = gateway.complete("sys", "hello", a -> true);
        Completion second = gateway.complete("sys", "hello", a -> true);
        assertFalse(first.cached());
        assertTrue(second.cached());
        assertEquals(1, only.calls.get());
        gateway.complete("sys", "a different question", a -> true);
        assertEquals(2, only.calls.get());
    }

    @Test
    void cacheEntriesExpire() throws Exception {
        Fake only = new Fake("only");
        LlmGateway gateway = gateway(only);
        gateway.complete("sys", "hello", a -> true);
        clock.advance(Duration.ofHours(2));
        assertFalse(gateway.complete("sys", "hello", a -> true).cached());
        assertEquals(2, only.calls.get());
    }

    @Test
    void anAnswerThatFailsTheCheckGoesToTheNextProviderAndIsNotCached() throws Exception {
        Fake rambling = new Fake("rambling");
        rambling.answer = "I am not JSON";
        Fake good = new Fake("good");
        good.answer = "{}";
        LlmGateway gateway = gateway(rambling, good);
        Completion c = gateway.complete("sys", "hello", a -> a.startsWith("{"));
        assertEquals("good", c.provider());
        assertEquals("{}", c.text());
        assertEquals(1L, (long) gateway.stats().get("rambling.rejected_answers"));
    }

    @Test
    void aSlowProviderIsGivenUpOn() throws Exception {
        Fake slow = new Fake("slow");
        slow.sleepMillis = 5_000;
        Fake quick = new Fake("quick");
        long start = System.currentTimeMillis();
        assertEquals("quick", gateway(slow, quick).complete("sys", "hello", a -> true).provider());
        assertTrue(System.currentTimeMillis() - start < 3_000);
    }

    @Test
    void aProviderThatKeepsFailingIsLeftAloneUntilTheCooldownEnds() throws Exception {
        Fake flaky = new Fake("flaky");
        flaky.fail = true;
        Fake backup = new Fake("backup");
        LlmGateway gateway = gateway(flaky, backup);
        for (int i = 0; i < 6; i++) {
            gateway.complete("sys", "question " + i, a -> true);
        }
        assertEquals(3, flaky.calls.get());          // tried 3 times, then the breaker opened
        assertEquals(6, backup.calls.get());

        clock.advance(Duration.ofSeconds(31));
        flaky.fail = false;
        assertEquals("flaky", gateway.complete("sys", "after cooldown", a -> true).provider()); // one trial call
        assertEquals(4, flaky.calls.get());
        assertEquals("flaky", gateway.complete("sys", "and again", a -> true).provider());      // closed again
    }

    @Test
    void theRateLimitSpillsOverToTheNextProvider() throws Exception {
        Fake limited = new Fake("limited");
        Fake backup = new Fake("backup");
        LlmGateway gateway = new LlmGateway(List.of(
                new LlmGateway.Guarded(limited, new CircuitBreaker(3, Duration.ofSeconds(30), clock),
                        new TokenBucket(2, 1, clock)),
                new LlmGateway.Guarded(backup, new CircuitBreaker(3, Duration.ofSeconds(30), clock),
                        new TokenBucket(100, 100, clock))),
                new InMemoryLlmCache(100, Duration.ofHours(1), clock), TIMEOUT);
        for (int i = 0; i < 5; i++) {
            gateway.complete("sys", "q" + i, a -> true);
        }
        assertEquals(2, limited.calls.get());
        assertEquals(3, backup.calls.get());
        clock.advance(Duration.ofSeconds(1));
        assertEquals("limited", gateway.complete("sys", "later", a -> true).provider());
    }

    @Test
    void whenNobodyCanAnswerItSaysSo() {
        Fake down = new Fake("down");
        down.fail = true;
        assertThrows(LlmUnavailableException.class, () -> gateway(down).complete("sys", "hello", a -> true));
        assertThrows(LlmUnavailableException.class, () -> gateway().complete("sys", "hello", a -> true));
    }

    @Test
    void tokenBucketRefillsOverTime() {
        TokenBucket bucket = new TokenBucket(2, 1, clock);
        assertTrue(bucket.tryTake());
        assertTrue(bucket.tryTake());
        assertFalse(bucket.tryTake());
        clock.advance(Duration.ofMillis(1500));
        assertTrue(bucket.tryTake());
        assertFalse(bucket.tryTake());
    }

    @Test
    void cacheKeysDependOnBothPartsOfThePrompt() {
        assertFalse(LlmGateway.cacheKey("ab", "c").equals(LlmGateway.cacheKey("a", "bc")));
        assertEquals(LlmGateway.cacheKey("a", "b"), LlmGateway.cacheKey("a", "b"));
    }
}
