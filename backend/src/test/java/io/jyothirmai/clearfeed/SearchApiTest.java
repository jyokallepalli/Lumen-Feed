package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
class SearchApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM users").update();
    }

    @Test
    void findsByTitleOrTopicIgnoringCaseAndNewestFirst() throws Exception {
        Api.signUp(mvc, "zed");
        TestData.readyVideo(jdbc, "zed", "Sourdough Bread", 300);
        UUID tagged = TestData.readyVideo(jdbc, "zed", "morning light", 100);
        TestData.tags(jdbc, tagged, "bread,trees");
        TestData.readyVideo(jdbc, "zed", "something else", 50);
        mvc.perform(get("/api/search").param("q", "BREAD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].title").value("morning light"))
                .andExpect(jsonPath("$[1].title").value("Sourdough Bread"))
                .andExpect(jsonPath("$[0].why[0].factor").value("search"));
    }

    @Test
    void unfinishedVideosAreNotFound() throws Exception {
        Api.signUp(mvc, "zed");
        TestData.video(jdbc, "zed", "bread in progress", 60, "PROCESSING");
        mvc.perform(get("/api/search").param("q", "bread")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void wildcardCharactersAreMatchedLiterally() throws Exception {
        Api.signUp(mvc, "zed");
        TestData.readyVideo(jdbc, "zed", "plain title", 60);
        TestData.readyVideo(jdbc, "zed", "100% real", 50);
        mvc.perform(get("/api/search").param("q", "%")).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/search").param("q", "_")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void emptyMissingAndTooLongTextIsRejected() throws Exception {
        mvc.perform(get("/api/search").param("q", "  ")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/search")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/search").param("q", "x".repeat(51))).andExpect(status().isBadRequest());
    }
}
