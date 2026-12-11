package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** The feed cache against a real Redis (Testcontainers), through the real HTTP layer. */
@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class FeedCacheApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM users").update();
        Api.clearCache(redis);
    }

    private UUID video(String owner, String title, int ageSeconds) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO videos (id, owner_id, title, content_type, status, uploaded_at)
                VALUES (?, (SELECT id FROM users WHERE username = ?), ?, 'video/mp4', 'READY', ?)
                """)
                .params(id, owner, title, OffsetDateTime.now().minusSeconds(ageSeconds))
                .update();
        return id;
    }

    private static String cursorOf(String json) {
        return json.replaceAll(".*\"nextCursor\":\"([^\"]+)\".*", "$1");
    }

    @Test
    void theSecondFirstPageComesFromRedisAndTheSnapshotExpires() throws Exception {
        Api.signUp(mvc, "maya");
        video("maya", "clip", 10);
        mvc.perform(get("/api/feed")).andExpect(jsonPath("$.source").value("database"));
        mvc.perform(get("/api/feed")).andExpect(jsonPath("$.source").value("cache"))
                .andExpect(jsonPath("$.items[0].title").value("clip"));

        Set<String> snapshots = redis.keys("lumen:feed:snap:*");
        assertEquals(1, snapshots.size());
        Long ttl = redis.getExpire(snapshots.iterator().next());
        assertTrue(ttl != null && ttl > 0 && ttl <= 300, "snapshot must expire by itself, ttl=" + ttl);
    }

    @Test
    void pagingIsStableWhenAVideoIsUploadedBetweenPages() throws Exception {
        Api.signUp(mvc, "maya");
        for (int i = 0; i < 4; i++) {
            video("maya", "v" + i, (i + 1) * 60); // v0 is the newest
        }
        String first = mvc.perform(get("/api/feed?limit=2"))
                .andExpect(jsonPath("$.items[0].title").value("v0"))
                .andExpect(jsonPath("$.items[1].title").value("v1"))
                .andReturn().getResponse().getContentAsString();

        video("maya", "brand new", 1); // arrives while the viewer is on page 1

        mvc.perform(get("/api/feed?limit=2&after=" + cursorOf(first)))
                .andExpect(jsonPath("$.source").value("cache"))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].title").value("v2"))
                .andExpect(jsonPath("$.items[1].title").value("v3"))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void aNewVideoShowsUpOnceTheReuseWindowEndsOrTheViewerActs() throws Exception {
        Api.signUp(mvc, "omar");
        String maya = Api.signUp(mvc, "maya");
        video("omar", "old", 3600);
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items.length()").value(1));
        video("omar", "new", 1);
        // Still inside the reuse window: the snapshot is served as it was.
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.source").value("cache"))
                .andExpect(jsonPath("$.items.length()").value(1));
        // Following someone is an action: the next feed is ranked fresh and includes the new video.
        mvc.perform(put("/api/users/omar/follow").header("Authorization", Api.bearer(maya)));
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.source").value("database"))
                .andExpect(jsonPath("$.items.length()").value(2));
    }

    @Test
    void aLikeShowsOnTheNextReloadInsteadOfAStaleHeart() throws Exception {
        Api.signUp(mvc, "omar");
        String maya = Api.signUp(mvc, "maya");
        UUID id = video("omar", "clip", 10);
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items[0].likedByMe").value(false));
        mvc.perform(put("/api/videos/" + id + "/like").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items[0].likedByMe").value(true))
                .andExpect(jsonPath("$.items[0].likeCount").value(1));
    }

    @Test
    void slidersTakeEffectOnTheNextFeedNotAfterTheCacheExpires() throws Exception {
        Api.signUp(mvc, "omar");
        String maya = Api.signUp(mvc, "maya");
        video("omar", "clip", 10);
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items[0].why[0].factor").value("recency"));
        mvc.perform(put("/api/me/preferences").header("Authorization", Api.bearer(maya))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"recency\":0,\"popularity\":0,\"following\":0,\"discovery\":100}"));
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.source").value("database"))
                .andExpect(jsonPath("$.items[0].why[0].factor").value("discovery"));
    }

    @Test
    void thePagesOfTwoViewersNeverMix() throws Exception {
        Api.signUp(mvc, "omar");
        String maya = Api.signUp(mvc, "maya");
        String zed = Api.signUp(mvc, "zed");
        video("omar", "clip", 10);
        mvc.perform(put("/api/users/omar/follow").header("Authorization", Api.bearer(maya)));
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items[0].followingOwner").value(true));
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(zed)))
                .andExpect(jsonPath("$.items[0].followingOwner").value(false));
        assertEquals(2, redis.keys("lumen:feed:snap:*").size());
        assertFalse(redis.keys("lumen:feed:latest:*").isEmpty());
    }
}
