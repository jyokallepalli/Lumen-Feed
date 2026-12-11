package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class VideoApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM users").update(); // videos, likes and follows go with them
    }

    @Test
    void uploadingNeedsALogin() throws Exception {
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "a.mp4", "video/mp4", Api.MP4))
                        .param("title", "clip"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anUploadBelongsToItsUploaderAndStartsAsProcessing() throws Exception {
        String token = Api.signUp(mvc, "maya");
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "a.mp4", "video/mp4", Api.MP4))
                        .param("title", "clip")
                        .header("Authorization", Api.bearer(token)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PROCESSING"))
                .andExpect(jsonPath("$.title").value("clip"));
        mvc.perform(get("/api/videos/mine").header("Authorization", Api.bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("clip"));
    }

    @Test
    void mineListsOnlyYourOwnVideos() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        String omar = Api.signUp(mvc, "omar");
        Api.upload(mvc, maya, "mayas");
        Api.upload(mvc, omar, "omars");
        mvc.perform(get("/api/videos/mine").header("Authorization", Api.bearer(omar)))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("omars"));
        mvc.perform(get("/api/videos/mine")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsATextFile() throws Exception {
        String token = Api.signUp(mvc, "maya");
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "a.mp4", "video/mp4", "not a video".getBytes()))
                        .param("title", "clip")
                        .header("Authorization", Api.bearer(token)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/videos/mine").header("Authorization", Api.bearer(token)))
                .andExpect(jsonPath("$.length()").value(0)); // nothing was recorded
    }

    @Test
    void anUploadedVideoCanBeStreamed() throws Exception {
        String id = Api.upload(mvc, Api.signUp(mvc, "maya"), "clip");
        mvc.perform(get("/api/videos/" + id + "/stream"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("video/mp4"))
                .andExpect(content().bytes(Api.MP4));
    }

    @Test
    void unknownVideosAreNotFoundAndMalformedIdsAreBadRequests() throws Exception {
        mvc.perform(get("/api/videos/" + UUID.randomUUID() + "/thumbnail")).andExpect(status().isNotFound());
        mvc.perform(get("/api/videos/" + UUID.randomUUID() + "/stream")).andExpect(status().isNotFound());
        mvc.perform(get("/api/videos/does-not-exist/thumbnail")).andExpect(status().isBadRequest());
    }
}
