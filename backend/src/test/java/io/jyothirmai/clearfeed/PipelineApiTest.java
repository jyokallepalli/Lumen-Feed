package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** An upload goes through the real engine, workers and database: it ends up READY with history and tags. */
@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class PipelineApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM users").update();
    }

    private static void eventually(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 20_000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Gave up waiting");
            }
            Thread.sleep(100);
        }
    }

    private String statusOf(String id) {
        return jdbc.sql("SELECT status FROM videos WHERE id = ?::uuid").param(id).query(String.class).single();
    }

    @Test
    void anUploadIsProcessedPublishedAndDescribed() throws Exception {
        String token = Api.signUp(mvc, "maya");
        String id = Api.upload(mvc, token, "Sourdough bread baking tips");

        eventually(() -> statusOf(id).equals("READY"));
        eventually(() -> jdbc.sql("SELECT count(*) FROM video_ai WHERE video_id = ?::uuid").param(id)
                .query(Long.class).single() == 1);

        mvc.perform(get("/api/videos/" + id + "/run").header("Authorization", Api.bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.steps.length()").value(4))
                .andExpect(jsonPath("$.steps[0].step").value("validate"))
                .andExpect(jsonPath("$.steps[3].step").value("describe"))
                .andExpect(jsonPath("$.steps[3].outcome").value("SUCCEEDED"));

        mvc.perform(get("/api/videos/" + id + "/ai"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").exists())      // "local" unless ANTHROPIC_API_KEY is set
                .andExpect(jsonPath("$.tags").isNotEmpty())
                .andExpect(jsonPath("$.title").isNotEmpty());
    }

    @Test
    void onlyTheOwnerSeesTheRunHistory() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        String omar = Api.signUp(mvc, "omar");
        String id = Api.upload(mvc, maya, "mine");
        eventually(() -> statusOf(id).equals("READY"));

        mvc.perform(get("/api/videos/" + id + "/run").header("Authorization", Api.bearer(omar)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/videos/" + id + "/run")).andExpect(status().isUnauthorized());
    }

    @Test
    void thereIsNoDescriptionForAnUnknownVideo() throws Exception {
        mvc.perform(get("/api/videos/" + java.util.UUID.randomUUID() + "/ai")).andExpect(status().isNotFound());
    }

    @Test
    void gatewayCountersNeedALogin() throws Exception {
        String token = Api.signUp(mvc, "maya");
        mvc.perform(get("/api/llm/stats")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/llm/stats").header("Authorization", Api.bearer(token))).andExpect(status().isOk());
    }
}
