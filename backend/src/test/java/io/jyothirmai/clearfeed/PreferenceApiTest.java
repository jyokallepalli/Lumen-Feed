package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class PreferenceApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate redis;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM users").update();
        Api.clearCache(redis);
    }

    private UUID video(String ownerUsername, String title, int ageSeconds) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO videos (id, owner_id, title, content_type, status, uploaded_at)
                VALUES (?, (SELECT id FROM users WHERE username = ?), ?, 'video/mp4', 'READY', ?)
                """)
                .params(id, ownerUsername, title, OffsetDateTime.now().minusSeconds(ageSeconds))
                .update();
        return id;
    }

    private static String auth(String token) {
        return Api.bearer(token);
    }

    @Test
    void slidersNeedLoginAndStartAtTheDefaults() throws Exception {
        mvc.perform(get("/api/me/preferences")).andExpect(status().isUnauthorized());
        String maya = Api.signUp(mvc, "maya");
        mvc.perform(get("/api/me/preferences").header("Authorization", auth(maya)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recency").value(50))
                .andExpect(jsonPath("$.popularity").value(50))
                .andExpect(jsonPath("$.following").value(60))
                .andExpect(jsonPath("$.discovery").value(30));
    }

    @Test
    void savedSlidersComeBackAndChangeTheOrder() throws Exception {
        Api.signUp(mvc, "omar");
        Api.signUp(mvc, "zed");
        String maya = Api.signUp(mvc, "maya");
        UUID popular = video("omar", "popular but old", 3 * 24 * 3600);
        video("zed", "fresh but unloved", 60);
        for (String fan : new String[] {"fan1", "fan2", "fan3"}) {
            String token = Api.signUp(mvc, fan);
            mvc.perform(put("/api/videos/" + popular + "/like").header("Authorization", auth(token)));
        }

        // Recency only: the fresh video leads.
        mvc.perform(put("/api/me/preferences").header("Authorization", auth(maya))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recency\":100,\"popularity\":0,\"following\":0,\"discovery\":0}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/feed").header("Authorization", auth(maya)))
                .andExpect(jsonPath("$.items[0].title").value("fresh but unloved"));

        // Popularity only: the loved video leads and says why.
        mvc.perform(put("/api/me/preferences").header("Authorization", auth(maya))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recency\":0,\"popularity\":100,\"following\":0,\"discovery\":0}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/feed").header("Authorization", auth(maya)))
                .andExpect(jsonPath("$.items[0].title").value("popular but old"))
                .andExpect(jsonPath("$.items[0].why[0].factor").value("popularity"))
                .andExpect(jsonPath("$.items[0].why[0].text").value("3 people like it"));
        mvc.perform(get("/api/me/preferences").header("Authorization", auth(maya)))
                .andExpect(jsonPath("$.popularity").value(100));
    }

    @Test
    void badSlidersAreRejectedAndNothingIsSaved() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        mvc.perform(put("/api/me/preferences").header("Authorization", auth(maya))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recency\":101,\"popularity\":0,\"following\":0,\"discovery\":0}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/me/preferences").header("Authorization", auth(maya))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recency\":10}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/me/preferences").header("Authorization", auth(maya)))
                .andExpect(jsonPath("$.recency").value(50));
    }

    @Test
    void lessLikeThisHidesTheVideoAndLowersItsCreatorUntilUndone() throws Exception {
        Api.signUp(mvc, "omar");
        Api.signUp(mvc, "zed");
        String maya = Api.signUp(mvc, "maya");
        UUID first = video("omar", "omar one", 30);
        video("omar", "omar two", 20);
        video("zed", "zed one", 3 * 3600); // older than both of omar's

        mvc.perform(put("/api/videos/" + first + "/less").header("Authorization", auth(maya)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hidden").value(true));
        mvc.perform(put("/api/videos/" + first + "/less").header("Authorization", auth(maya)))
                .andExpect(status().isOk()); // twice is fine

        // The hidden video is gone, and zed now beats omar's other video.
        mvc.perform(get("/api/feed").header("Authorization", auth(maya)))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].title").value("zed one"))
                .andExpect(jsonPath("$.items[1].title").value("omar two"))
                .andExpect(jsonPath("$.items[1].why[?(@.factor=='less_like_this')].points").value(-50));
        // Other people are not affected.
        mvc.perform(get("/api/feed"))
                .andExpect(jsonPath("$.items.length()").value(3));

        mvc.perform(delete("/api/videos/" + first + "/less").header("Authorization", auth(maya)))
                .andExpect(jsonPath("$.hidden").value(false));
        mvc.perform(get("/api/feed").header("Authorization", auth(maya)))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].title").value("omar two"));
    }

    @Test
    void lessLikeThisNeedsLoginAnExistingVideoAndSomeoneElsesVideo() throws Exception {
        String omar = Api.signUp(mvc, "omar");
        UUID mine = video("omar", "mine", 10);
        mvc.perform(put("/api/videos/" + mine + "/less")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/videos/" + UUID.randomUUID() + "/less").header("Authorization", auth(omar)))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/videos/" + mine + "/less").header("Authorization", auth(omar)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void theFollowingTabExplainsItsOrderToo() throws Exception {
        Api.signUp(mvc, "omar");
        String maya = Api.signUp(mvc, "maya");
        video("omar", "clip", 10);
        mvc.perform(put("/api/users/omar/follow").header("Authorization", auth(maya)));
        mvc.perform(get("/api/feed?following=true").header("Authorization", auth(maya)))
                .andExpect(jsonPath("$.items[0].why[0].factor").value("newest"));
    }
}
