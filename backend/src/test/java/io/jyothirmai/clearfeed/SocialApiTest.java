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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class SocialApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM users").update();
    }

    @Test
    void likingTwiceCountsOnceAndUnlikingUndoesIt() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        String id = Api.upload(mvc, maya, "clip");
        mvc.perform(put("/api/videos/" + id + "/like").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.liked").value(true))
                .andExpect(jsonPath("$.likeCount").value(1));
        mvc.perform(put("/api/videos/" + id + "/like").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.likeCount").value(1));
        mvc.perform(delete("/api/videos/" + id + "/like").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.liked").value(false))
                .andExpect(jsonPath("$.likeCount").value(0));
        mvc.perform(delete("/api/videos/" + id + "/like").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isOk()); // removing a like that is not there is harmless
    }

    @Test
    void likesNeedALoginAndARealVideo() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        String id = Api.upload(mvc, maya, "clip");
        mvc.perform(put("/api/videos/" + id + "/like")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/videos/" + UUID.randomUUID() + "/like").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isNotFound());
    }

    @Test
    void followingAndUnfollowingChangeTheCounts() throws Exception {
        Api.signUp(mvc, "omar");
        String maya = Api.signUp(mvc, "maya");
        mvc.perform(put("/api/users/omar/follow").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("omar"))
                .andExpect(jsonPath("$.followers").value(1))
                .andExpect(jsonPath("$.followedByMe").value(true));
        mvc.perform(put("/api/users/omar/follow").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.followers").value(1)); // repeating changes nothing
        mvc.perform(get("/api/users/maya").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.following").value(1));
        mvc.perform(delete("/api/users/omar/follow").header("Authorization", Api.bearer(maya)))
                .andExpect(jsonPath("$.followers").value(0))
                .andExpect(jsonPath("$.followedByMe").value(false));
    }

    @Test
    void youCannotFollowYourselfOrANobody() throws Exception {
        String maya = Api.signUp(mvc, "maya");
        mvc.perform(put("/api/users/maya/follow").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/users/nobody/follow").header("Authorization", Api.bearer(maya)))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/users/maya/follow")).andExpect(status().isUnauthorized());
    }

    @Test
    void profilesArePublic() throws Exception {
        Api.signUp(mvc, "maya");
        mvc.perform(get("/api/users/MAYA"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("maya"))
                .andExpect(jsonPath("$.followedByMe").value(false));
        mvc.perform(get("/api/users/nobody")).andExpect(status().isNotFound());
    }
}
