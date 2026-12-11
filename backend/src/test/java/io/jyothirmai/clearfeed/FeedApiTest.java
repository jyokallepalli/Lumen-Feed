package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class FeedApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate redis;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM users").update();
        Api.clearCache(redis);
    }

    /**
     * Inserts a video straight into the database with a chosen status and age, so the test does
     * not depend on background processing. A larger "ageSeconds" means an older video.
     */
    private UUID video(String ownerUsername, String title, String status, int ageSeconds) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO videos (id, owner_id, title, content_type, status, uploaded_at)
                VALUES (?, (SELECT id FROM users WHERE username = ?), ?, 'video/mp4', ?, ?)
                """)
                .params(id, ownerUsername, title, status, OffsetDateTime.now().minusSeconds(ageSeconds))
                .update();
        return id;
    }

    @Test
    void visitorsSeeOnlyFinishedVideosNewestFirst() throws Exception {
        Api.signUp(mvc, "maya");
        video("maya", "oldest", "READY", 30);
        video("maya", "newest", "READY", 10);
        video("maya", "still processing", "PROCESSING", 5);
        video("maya", "broken", "FAILED", 1);
        mvc.perform(get("/api/feed"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].title").value("newest"))
                .andExpect(jsonPath("$.items[1].title").value("oldest"))
                .andExpect(jsonPath("$.items[0].likedByMe").value(false))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void pagesFollowTheCursorWithoutRepeatsOrGaps() throws Exception {
        Api.signUp(mvc, "maya");
        for (int i = 0; i < 5; i++) {
            video("maya", "v" + i, "READY", (5 - i) * 10); // v4 is the newest
        }
        String first = mvc.perform(get("/api/feed?limit=2"))
                .andExpect(jsonPath("$.items[0].title").value("v4"))
                .andExpect(jsonPath("$.items[1].title").value("v3"))
                .andExpect(jsonPath("$.nextCursor").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String cursor = first.replaceAll(".*\"nextCursor\":\"([^\"]+)\".*", "$1");
        String second = mvc.perform(get("/api/feed?limit=2&after=" + cursor))
                .andExpect(jsonPath("$.items[0].title").value("v2"))
                .andExpect(jsonPath("$.items[1].title").value("v1"))
                .andReturn().getResponse().getContentAsString();
        String cursor2 = second.replaceAll(".*\"nextCursor\":\"([^\"]+)\".*", "$1");
        mvc.perform(get("/api/feed?limit=2&after=" + cursor2))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].title").value("v0"))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void aBadCursorOrLimitIsA400NotACrash() throws Exception {
        mvc.perform(get("/api/feed?after=nonsense")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/feed?limit=lots")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/feed?limit=0")).andExpect(status().isOk()); // clamped to 1
    }

    @Test
    void followingTabNeedsLoginAndShowsOnlyPeopleYouFollow() throws Exception {
        Api.signUp(mvc, "omar");
        Api.signUp(mvc, "zed");
        String maya = Api.signUp(mvc, "maya");
        video("omar", "from omar", "READY", 20);
        video("zed", "from zed", "READY", 10);
        mvc.perform(put("/api/users/omar/follow").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isOk());

        mvc.perform(get("/api/feed?following=true")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/feed?following=true").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].title").value("from omar"))
                .andExpect(jsonPath("$.items[0].followingOwner").value(true));
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items.length()").value(2))
                // Someone you follow outranks a newer stranger under the default sliders.
                .andExpect(jsonPath("$.items[0].title").value("from omar"))
                .andExpect(jsonPath("$.items[0].followingOwner").value(true))
                .andExpect(jsonPath("$.items[0].why[0].factor").value("following"))
                .andExpect(jsonPath("$.items[1].title").value("from zed"))
                .andExpect(jsonPath("$.items[1].followingOwner").value(false));
    }

    @Test
    void theFeedShowsLikeCountsAndWhetherYouLikedEachVideo() throws Exception {
        Api.signUp(mvc, "omar");
        String maya = Api.signUp(mvc, "maya");
        String zed = Api.signUp(mvc, "zed");
        UUID id = video("omar", "clip", "READY", 10);
        mvc.perform(put("/api/videos/" + id + "/like").header("Authorization", Api.bearer(maya)));
        mvc.perform(put("/api/videos/" + id + "/like").header("Authorization", Api.bearer(zed)));

        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items[0].likeCount").value(2))
                .andExpect(jsonPath("$.items[0].likedByMe").value(true));
        mvc.perform(get("/api/feed"))
                .andExpect(jsonPath("$.items[0].likeCount").value(2))
                .andExpect(jsonPath("$.items[0].likedByMe").value(false));
    }
}
