package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
class CommentApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM users").update();
    }

    private String comment(String token, UUID video, String body) throws Exception {
        return mvc.perform(post("/api/videos/" + video + "/comments").header("Authorization", Api.bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"" + body + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void anyoneCanReadButWritingNeedsALogin() throws Exception {
        Api.signUp(mvc, "zed");
        UUID video = TestData.readyVideo(jdbc, "zed", "clip", 60);
        mvc.perform(get("/api/videos/" + video + "/comments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post("/api/videos/" + video + "/comments")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"hi\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void commentsComeNewestFirstAndKnowWhoWroteThem() throws Exception {
        String zed = Api.signUp(mvc, "zed");
        String maya = Api.signUp(mvc, "maya");
        UUID video = TestData.readyVideo(jdbc, "zed", "clip", 60);
        comment(zed, video, "first");
        comment(maya, video, "second");
        mvc.perform(get("/api/videos/" + video + "/comments").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$[0].body").value("second"))
                .andExpect(jsonPath("$[0].username").value("maya"))
                .andExpect(jsonPath("$[0].mine").value(true))
                .andExpect(jsonPath("$[1].body").value("first"))
                .andExpect(jsonPath("$[1].mine").value(false));
        mvc.perform(get("/api/videos/" + video + "/comments"))
                .andExpect(jsonPath("$[0].mine").value(false));
    }

    @Test
    void onlyTheAuthorCanDelete() throws Exception {
        String zed = Api.signUp(mvc, "zed");
        String maya = Api.signUp(mvc, "maya");
        UUID video = TestData.readyVideo(jdbc, "zed", "clip", 60);
        String id = Api.field(comment(maya, video, "mine"), "id");
        mvc.perform(delete("/api/comments/" + id).header("Authorization", Api.bearer(zed)))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/comments/" + id).header("Authorization", Api.bearer(maya)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/videos/" + video + "/comments")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void emptyLongAndUnknownVideoAreRejected() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        UUID video = TestData.readyVideo(jdbc, "maya", "clip", 60);
        mvc.perform(post("/api/videos/" + video + "/comments").header("Authorization", Api.bearer(maya))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"   \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/videos/" + video + "/comments").header("Authorization", Api.bearer(maya))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"" + "x".repeat(301) + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/videos/" + UUID.randomUUID() + "/comments").header("Authorization", Api.bearer(maya))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"hi\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void lineBreaksBecomeSpaces() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        UUID video = TestData.readyVideo(jdbc, "maya", "clip", 60);
        comment(maya, video, "one\\ntwo");
        mvc.perform(get("/api/videos/" + video + "/comments")).andExpect(jsonPath("$[0].body").value("one two"));
    }
}
