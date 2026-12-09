package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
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

    @Bean
    VideoProcessor videoProcessor(@Value("${clearfeed.ffmpeg-path}") String ffmpeg,
                                  @Value("${clearfeed.ffmpeg-timeout-seconds}") long timeoutSeconds) {
        return new FfmpegProcessor(ffmpeg, Duration.ofSeconds(timeoutSeconds));
    }

    @Bean(destroyMethod = "close")
    ProcessingService processingService(VideoStore store, VideoProcessor processor,
                                        @Value("${clearfeed.processing-threads}") int threads) {
        return new ProcessingService(store, processor, threads);
    }

    /** On every start, pick up videos whose processing never finished. */
    @Bean
    ApplicationRunner resumeUnfinishedProcessing(ProcessingService processing) {
        return args -> processing.recover();
    }
}
