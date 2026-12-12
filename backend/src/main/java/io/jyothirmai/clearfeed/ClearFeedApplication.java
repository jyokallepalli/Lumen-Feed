package io.jyothirmai.clearfeed;

import io.jyothirmai.clearfeed.llm.AnthropicProvider;
import io.jyothirmai.clearfeed.llm.LlmCache;
import io.jyothirmai.clearfeed.llm.LlmGateway;
import io.jyothirmai.clearfeed.llm.LlmProvider;
import io.jyothirmai.clearfeed.llm.RedisLlmCache;
import io.jyothirmai.clearfeed.llm.VideoAiRepository;
import io.jyothirmai.clearfeed.llm.VideoDescriber;
import io.jyothirmai.clearfeed.workflow.JdbcRunStore;
import io.jyothirmai.clearfeed.workflow.RunStore;
import io.jyothirmai.clearfeed.workflow.Workflow;
import io.jyothirmai.clearfeed.workflow.WorkflowEngine;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootApplication
public class ClearFeedApplication {
    public static void main(String[] args) {
        SpringApplication.run(ClearFeedApplication.class, args);
    }

    @Bean
    VideoStore videoStore(@Value("${clearfeed.storage-dir}") Path dir) throws IOException {
        return new VideoStore(dir);
    }

    /**
     * With clearfeed.sandbox.url set, ffmpeg runs inside the sandbox service (sandbox/ in this repository).
     * Without it, ffmpeg runs directly on this computer, as before.
     */
    @Bean
    VideoProcessor videoProcessor(@Value("${clearfeed.ffmpeg-path}") String ffmpeg,
                                  @Value("${clearfeed.ffmpeg-timeout-seconds}") long timeoutSeconds,
                                  @Value("${clearfeed.sandbox.url:}") String sandboxUrl,
                                  @Value("${clearfeed.sandbox.token:}") String sandboxToken) {
        if (sandboxUrl.isBlank()) {
            return new FfmpegProcessor(ffmpeg, Duration.ofSeconds(timeoutSeconds));
        }
        if (sandboxToken.isBlank()) {
            throw new IllegalStateException("Set LUMENBOX_TOKEN: the sandbox service needs it from every caller");
        }
        return new SandboxedFfmpegProcessor(sandboxUrl, sandboxToken, Duration.ofSeconds(timeoutSeconds + 30));
    }

    @Bean
    VideoCatalog videoCatalog(JdbcClient jdbc) {
        return new VideoRepository(jdbc);
    }

    // ---- Language-model gateway ----

    @Bean
    LlmCache llmCache(StringRedisTemplate redis) {
        return new RedisLlmCache(redis, Duration.ofHours(24));
    }

    /**
     * With no ANTHROPIC_API_KEY there is no provider at all, so titles and tags come from the built-in rules
     * and nothing leaves this computer. With a key, only the video's title is sent to the model.
     */
    @Bean(destroyMethod = "close")
    LlmGateway llmGateway(LlmCache cache,
                          @Value("${lumen.llm.anthropic.api-key:}") String apiKey,
                          @Value("${lumen.llm.anthropic.model:claude-haiku-5-5}") String model,
                          @Value("${lumen.llm.anthropic.base-url:https://api.anthropic.com}") String baseUrl,
                          @Value("${lumen.llm.timeout-seconds:15}") long timeoutSeconds) {
        Duration timeout = Duration.ofSeconds(timeoutSeconds);
        List<LlmProvider> providers = new ArrayList<>();
        if (!apiKey.isBlank()) {
            providers.add(new AnthropicProvider(baseUrl, apiKey, model, timeout));
        }
        return LlmGateway.of(providers, cache, timeout, Clock.systemUTC());
    }

    @Bean
    VideoDescriber videoDescriber(LlmGateway gateway) {
        return new VideoDescriber(gateway);
    }

    @Bean
    VideoAiRepository videoAiRepository(JdbcClient jdbc) {
        return new VideoAiRepository(jdbc);
    }

    // ---- Workflow engine and the upload pipeline ----

    @Bean
    RunStore runStore(JdbcClient jdbc, PlatformTransactionManager transactions) {
        return new JdbcRunStore(jdbc, new TransactionTemplate(transactions));
    }

    @Bean
    Workflow videoPipeline(VideoStore store, VideoCatalog catalog, VideoProcessor processor,
                           VideoDescriber describer, VideoAiRepository ai,
                           @Value("${clearfeed.ffmpeg-timeout-seconds}") long ffmpegSeconds) {
        // The processor runs ffmpeg twice (thumbnail, small copy), each limited to ffmpegSeconds.
        return VideoPipeline.create(store, catalog, processor, describer, ai::save,
                Duration.ofSeconds(2 * ffmpegSeconds + 30));
    }

    @Bean(destroyMethod = "close")
    WorkflowEngine workflowEngine(RunStore runs, Workflow videoPipeline,
                                  @Value("${clearfeed.ffmpeg-timeout-seconds}") long ffmpegSeconds,
                                  @Value("${clearfeed.workflow.workers}") int workers) {
        // A step's claim lasts a bit longer than the longest step, so a dead server's work is taken over soon.
        WorkflowEngine engine = new WorkflowEngine(runs, List.of(videoPipeline),
                Duration.ofSeconds(2 * ffmpegSeconds + 120), Clock.systemUTC());
        engine.startWorkers(workers, Duration.ofMillis(250));
        return engine;
    }

    @Bean
    VideoProcessing videoProcessing(WorkflowEngine engine) {
        // Starting is idempotent per video, so a double click or a retry cannot process a video twice.
        return id -> engine.start(VideoPipeline.NAME, id.toString());
    }

    @Bean
    VideoService videoService(VideoStore store, VideoCatalog catalog, VideoProcessing processing) {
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
    TopicRepository topicRepository(JdbcClient jdbc) {
        return new TopicRepository(jdbc);
    }

    @Bean
    CommentRepository commentRepository(JdbcClient jdbc) {
        return new CommentRepository(jdbc);
    }

    @Bean
    FeedCache feedCache(@Value("${lumen.feed.cache-enabled}") boolean enabled, StringRedisTemplate redis,
                        @Value("${lumen.feed.snapshot-ttl-seconds}") long snapshotTtlSeconds) {
        return enabled ? new RedisFeedCache(redis, Duration.ofSeconds(snapshotTtlSeconds)) : new NoopFeedCache();
    }

    @Bean
    FeedService feedService(FeedRepository feed, PreferenceRepository preferences, TopicRepository topics,
                            FeedCache cache, @Value("${lumen.feed.reuse-seconds}") long reuseSeconds) {
        return new FeedService(feed::candidates, preferences::get, topics::weights, cache,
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

    /**
     * Runs that are in the database resume by themselves. This only covers videos uploaded before the
     * workflow engine existed: starting is idempotent, so it never starts a second run for the same video.
     */
    @Bean
    ApplicationRunner startRunsForUnfinishedVideos(VideoCatalog catalog, VideoProcessing processing) {
        return args -> catalog.findProcessing().forEach(video -> processing.start(video.id()));
    }
}
