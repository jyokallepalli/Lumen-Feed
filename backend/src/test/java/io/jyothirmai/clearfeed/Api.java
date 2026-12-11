package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

/** Small helpers so API tests read as a story: sign up, upload, check. */
final class Api {
    static final byte[] MP4 = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};

    private Api() { }

    /** Creates an account and returns its login token. */
    static String signUp(MockMvc mvc, String username) throws Exception {
        String body = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"correct horse\"}"))
                .andReturn().getResponse().getContentAsString();
        return field(body, "token");
    }

    /** Forget every saved feed, so a test never sees another test's snapshot. */
    static void clearCache(org.springframework.data.redis.core.StringRedisTemplate redis) {
        java.util.Set<String> keys = redis.keys("lumen:*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    static String bearer(String token) {
        return "Bearer " + token;
    }

    /** Uploads a tiny MP4 as this user and returns the new video's id. */
    static String upload(MockMvc mvc, String token, String title) throws Exception {
        String body = mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "a.mp4", "video/mp4", MP4))
                        .param("title", title)
                        .header("Authorization", bearer(token)))
                .andReturn().getResponse().getContentAsString();
        return field(body, "id");
    }

    /** Pulls one string value out of a JSON body (first match is enough for these tests). */
    static String field(String json, String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"" + name + "\":\"([^\"]+)\"").matcher(json);
        if (!m.find()) {
            throw new AssertionError("no \"" + name + "\" in " + json);
        }
        return m.group(1);
    }
}
