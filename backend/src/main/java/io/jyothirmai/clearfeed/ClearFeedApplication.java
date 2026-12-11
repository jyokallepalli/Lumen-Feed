package io.jyothirmai.clearfeed;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;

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

    @Bean
    VideoCatalog videoCatalog(JdbcClient jdbc) {
        return new VideoRepository(jdbc);
    }

    @Bean(destroyMethod = "close")
    ProcessingService processingService(VideoStore store, VideoCatalog catalog, VideoProcessor processor,
                                        @Value("${clearfeed.processing-threads}") int threads) {
        return new ProcessingService(store, catalog, processor, threads);
    }

    @Bean
    VideoService videoService(VideoStore store, VideoCatalog catalog, ProcessingService processing) {
        return new VideoService(store, catalog, processing);
    }

    @Bean
    FeedRepository feedRepository(JdbcClient jdbc) {
        return new FeedRepository(jdbc);
    }

    @Bean
    PreferenceRepository preferenceRepository(JdbcClient jdbc) {
        return new PreferenceRepository(jdbc);
    }

    @Bean
    FeedCache feedCache(@Value("${lumen.feed.cache-enabled}") boolean enabled, StringRedisTemplate redis,
                        @Value("${lumen.feed.snapshot-ttl-seconds}") long snapshotTtlSeconds) {
        return enabled ? new RedisFeedCache(redis, Duration.ofSeconds(snapshotTtlSeconds)) : new NoopFeedCache();
    }

    @Bean
    FeedService feedService(FeedRepository feed, PreferenceRepository preferences, FeedCache cache,
                            @Value("${lumen.feed.reuse-seconds}") long reuseSeconds) {
        return new FeedService(feed::candidates, preferences::get, cache,
                Duration.ofSeconds(reuseSeconds), Clock.systemUTC());
    }

    @Bean
    NewTopic videoEventsTopic() {
        return TopicBuilder.name(ViewTracker.TOPIC).partitions(3).replicas(1).build();
    }

    @Bean
    ViewTracker viewTracker(KafkaTemplate<String, String> kafka) {
        // Keyed by video, so all views of one video go to one partition and stay in order.
        return new ViewTracker(event -> kafka.send(ViewTracker.TOPIC, event.videoId().toString(), event.encode()));
    }

    @Bean
    VideoStatsRepository videoStatsRepository(JdbcClient jdbc) {
        return new VideoStatsRepository(jdbc);
    }

    @Bean
    ViewEventListener viewEventListener(VideoStatsRepository stats) {
        return new ViewEventListener(stats);
    }

    @Bean
    SocialRepository socialRepository(JdbcClient jdbc) {
        return new SocialRepository(jdbc);
    }

    /** On every start, pick up videos whose processing never finished. */
    @Bean
    ApplicationRunner resumeUnfinishedProcessing(ProcessingService processing) {
        return args -> processing.recover();
    }
}
