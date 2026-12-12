package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
class TopicApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate redis;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM users").update();
        Api.clearCache(redis);
    }

    private void choose(String token, String topic, int weight) throws Exception {
        mvc.perform(put("/api/me/topics/" + topic).header("Authorization", Api.bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"weight\":" + weight + "}"))
                .andExpect(status().isOk());
    }

    @Test
    void choicesNeedALogin() throws Exception {
        mvc.perform(get("/api/me/topics")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/me/topics/baking").contentType(MediaType.APPLICATION_JSON).content("{\"weight\":1}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void popularTopicsCountOnlyFinishedVideos() throws Exception {
        Api.signUp(mvc, "zed");
        TestData.tags(jdbc, TestData.readyVideo(jdbc, "zed", "one", 60), "baking,bread");
        TestData.tags(jdbc, TestData.readyVideo(jdbc, "zed", "two", 60), "baking");
        TestData.tags(jdbc, TestData.video(jdbc, "zed", "three", 60, "PROCESSING"), "baking,trees");
        mvc.perform(get("/api/topics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].topic").value("baking"))
                .andExpect(jsonPath("$[0].videos").value(2))
                .andExpect(jsonPath("$[1].topic").value("bread"))
                .andExpect(jsonPath("$[1].videos").value(1))
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void choicesAreSavedAndCanBeCleared() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        choose(maya, "baking", 1);
        choose(maya, "trees", -1);
        choose(maya, "baking", -1); // changing your mind overwrites
        mvc.perform(get("/api/me/topics").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].topic").value("baking"))
                .andExpect(jsonPath("$[0].weight").value(-1))
                .andExpect(jsonPath("$[1].topic").value("trees"));
        mvc.perform(delete("/api/me/topics/baking").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/me/topics").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void badTopicsAndWeightsAreRejected() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        mvc.perform(put("/api/me/topics/BAD").header("Authorization", Api.bearer(maya))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"weight\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/me/topics/baking").header("Authorization", Api.bearer(maya))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"weight\":5}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/me/topics/baking").header("Authorization", Api.bearer(maya))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void askingForMoreOfTopicsMovesTheVideoUpAndSaysWhy() throws Exception {
        Api.signUp(mvc, "zed");
        String maya = Api.signUp(mvc, "maya");
        TestData.readyVideo(jdbc, "zed", "plain and fresh", 60);
        UUID baking = TestData.readyVideo(jdbc, "zed", "bread baking", 3 * 24 * 3600);
        TestData.tags(jdbc, baking, "baking,bread");

        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items[0].title").value("plain and fresh"));

        choose(maya, "baking", 1);
        choose(maya, "bread", 1);
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items[0].title").value("bread baking"))
                .andExpect(jsonPath("$.items[0].why[0].factor").value("topic_more"))
                .andExpect(jsonPath("$.items[0].why[0].text").value("You asked for more: baking, bread"));

        mvc.perform(delete("/api/me/topics/baking").header("Authorization", Api.bearer(maya)));
        mvc.perform(delete("/api/me/topics/bread").header("Authorization", Api.bearer(maya)));
        mvc.perform(get("/api/feed").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.items[0].title").value("plain and fresh"));
    }
}
