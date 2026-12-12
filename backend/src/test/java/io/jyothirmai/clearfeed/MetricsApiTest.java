package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
class MetricsApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM users").update();
    }

    @Test
    void healthIsOkWhenTheDatabaseAnswers() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void metricsCountWhatIsThere() throws Exception {
        Api.signUp(mvc, "zed");
        TestData.readyVideo(jdbc, "zed", "finished", 60);
        TestData.video(jdbc, "zed", "still processing", 60, "PROCESSING");
        mvc.perform(get("/api/metrics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users").value(1))
                .andExpect(jsonPath("$.videos").value(1)) // only finished videos count
                .andExpect(jsonPath("$.comments").value(0))
                .andExpect(jsonPath("$.workflowRuns.RUNNING").isNumber())
                .andExpect(jsonPath("$.workflowRuns.FAILED").isNumber())
                .andExpect(jsonPath("$.llm").exists());
    }
}
