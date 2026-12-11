package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Runs the real app against a real PostgreSQL (see TestInfrastructure). Needs Docker running. */
@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class AuthApiTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void emptyUsersTable() {
        jdbc.sql("DELETE FROM users").update();
    }

    private MvcResult register(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}")).andReturn();
    }

    private static String tokenOf(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        return body.replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    void registeringCreatesAnAccountAndLogsIn() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"Maya_1\",\"password\":\"correct horse\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.username").value("maya_1"))
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
    }

    @Test
    void thePasswordIsStoredAsABcryptHash() throws Exception {
        register("maya", "correct horse");
        String stored = jdbc.sql("SELECT password_hash FROM users WHERE username = 'maya'")
                .query(String.class).single();
        assertTrue(stored.startsWith("$2"), stored);
        assertTrue(!stored.contains("correct horse"));
    }

    @Test
    void aTakenUsernameIsRefusedEvenWithDifferentCapitals() throws Exception {
        assertEquals(201, register("maya", "correct horse").getResponse().getStatus());
        assertEquals(409, register("MAYA", "another password").getResponse().getStatus());
        assertEquals(1, jdbc.sql("SELECT count(*) FROM users").query(Integer.class).single());
    }

    @Test
    void badInputIsA400() throws Exception {
        assertEquals(400, register("ab", "correct horse").getResponse().getStatus());
        assertEquals(400, register("maya", "short").getResponse().getStatus());
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void loginWorksWithAnyCapitalsInTheUsername() throws Exception {
        register("maya", "correct horse");
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"MAYA\",\"password\":\"correct horse\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void wrongPasswordAndUnknownUserGetTheSame401() throws Exception {
        register("maya", "correct horse");
        String wrongPassword = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"maya\",\"password\":\"wrong password\"}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        String unknownUser = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"nobody\",\"password\":\"wrong password\"}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        assertEquals(wrongPassword, unknownUser);
    }

    @Test
    void meNeedsAValidToken() throws Exception {
        String token = tokenOf(register("maya", "correct horse"));
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("maya"));
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer not.a.token"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token + "x"))
                .andExpect(status().isUnauthorized());
    }
}
