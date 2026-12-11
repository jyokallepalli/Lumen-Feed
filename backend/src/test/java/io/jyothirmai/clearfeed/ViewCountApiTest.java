package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Views travel through a real Kafka (Testcontainers) and are counted by the real consumer. */
@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class ViewCountApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired VideoStatsRepository stats;

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM users").update();
        jdbc.sql("DELETE FROM processed_events").update();
        Api.clearCache(redis);
    }

    private UUID video(String owner, String title) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO videos (id, owner_id, title, content_type, status, uploaded_at)
                VALUES (?, (SELECT id FROM users WHERE username = ?), ?, 'video/mp4', 'READY', ?)
                """)
                .params(id, owner, title, OffsetDateTime.now().minusSeconds(10))
                .update();
        return id;
    }

    private long views(UUID video) {
        return jdbc.sql("SELECT COALESCE((SELECT views FROM video_stats WHERE video_id = ?), 0)")
                .param(video).query(Long.class).single();
    }

    /** Kafka is asynchronous, so wait (up to 20 seconds) for the consumer instead of sleeping a guess. */
    private static void eventually(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 20_000;
        while (!condition.getAsBoolean()) {
            assertTrue(System.currentTimeMillis() < deadline, "timed out waiting for the consumer");
            Thread.sleep(100);
        }
    }

    @Test
    void aPlayIsAcceptedAtOnceAndCountedLaterByTheConsumer() throws Exception {
        Api.signUp(mvc, "omar");
        String maya = Api.signUp(mvc, "maya");
        UUID id = video("omar", "clip");

        mvc.perform(post("/api/videos/" + id + "/view").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isAccepted());
        mvc.perform(post("/api/videos/" + id + "/view")).andExpect(status().isAccepted()); // a visitor

        eventually(() -> views(id) == 2);
        Api.clearCache(redis); // the feed may hold a snapshot from before the count changed
        mvc.perform(get("/api/feed"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.items[0].views").value(2));
    }

    @Test
    void aVideoThatDoesNotExistIsA404() throws Exception {
        mvc.perform(post("/api/videos/" + UUID.randomUUID() + "/view")).andExpect(status().isNotFound());
    }

    @Test
    void theSameEventDeliveredTwiceCountsOnce() throws Exception {
        Api.signUp(mvc, "omar");
        UUID id = video("omar", "clip");
        ViewEvent event = new ViewEvent(UUID.randomUUID(), id, null, Instant.now());

        assertTrue(stats.record(event));
        assertFalse(stats.record(event)); // a repeat delivery
        assertEquals(1, views(id));

        // And through Kafka itself: the same message sent twice is still one view.
        ViewEvent sentTwice = new ViewEvent(UUID.randomUUID(), id, null, Instant.now());
        kafka.send(ViewTracker.TOPIC, id.toString(), sentTwice.encode());
        kafka.send(ViewTracker.TOPIC, id.toString(), sentTwice.encode());
        eventually(() -> views(id) == 2);
        Thread.sleep(1500); // give a wrongly counted duplicate time to show up
        assertEquals(2, views(id));
    }

    @Test
    void anUnreadableMessageIsSkippedAndTheConsumerKeepsWorking() throws Exception {
        Api.signUp(mvc, "omar");
        UUID id = video("omar", "clip");
        kafka.send(ViewTracker.TOPIC, id.toString(), "this is not an event");
        kafka.send(ViewTracker.TOPIC, id.toString(), ViewEvent.now(id, null).encode());
        eventually(() -> views(id) == 1);
    }

    @Test
    void aViewOfADeletedVideoIsIgnoredWithoutAnError() throws Exception {
        UUID gone = UUID.randomUUID();
        assertFalse(stats.record(new ViewEvent(UUID.randomUUID(), gone, null, Instant.now())));
    }
}
