package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ClearFeedApplication {
    public static void main(String[] args) {
        SpringApplication.run(ClearFeedApplication.class, args);
    }

    @Bean
    VideoStore videoStore(@Value("${clearfeed.storage-dir}") Path dir) throws IOException {
        return new VideoStore(dir);
    }
}
