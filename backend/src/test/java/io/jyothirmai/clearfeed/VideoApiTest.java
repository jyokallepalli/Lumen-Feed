package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
class VideoApiTest {
    @Autowired MockMvc mvc;

    /** The tests do not need ffmpeg, so processing is replaced by a do-nothing version. */
    @TestConfiguration
    static class NoFfmpeg {
        @Bean
        @Primary
        VideoProcessor fakeProcessor() {
            return (original, thumbnail, small) -> { };
        }
    }

    @Test
    void acceptsAnMp4AndReportsItAsProcessing() throws Exception {
        byte[] mp4 = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "a.mp4", "video/mp4", mp4))
                        .param("title", "clip"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PROCESSING"));
    }

    @Test
    void rejectsATextFile() throws Exception {
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "a.mp4", "video/mp4", "not a video".getBytes()))
                        .param("title", "clip"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownVideoHasNoThumbnail() throws Exception {
        mvc.perform(get("/api/videos/does-not-exist/thumbnail")).andExpect(status().isNotFound());
    }
}
