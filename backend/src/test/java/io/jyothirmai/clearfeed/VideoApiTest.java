package io.jyothirmai.clearfeed;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "clearfeed.storage-dir=target/test-data")
@AutoConfigureMockMvc
class VideoApiTest {
    @Autowired MockMvc mvc;

    @Test
    void acceptsAnMp4() throws Exception {
        byte[] mp4 = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "a.mp4", "video/mp4", mp4))
                        .param("title", "clip"))
                .andExpect(status().isCreated());
    }

    @Test
    void rejectsATextFile() throws Exception {
        mvc.perform(multipart("/api/videos")
                        .file(new MockMultipartFile("file", "a.mp4", "video/mp4", "not a video".getBytes()))
                        .param("title", "clip"))
                .andExpect(status().isBadRequest());
    }
}
