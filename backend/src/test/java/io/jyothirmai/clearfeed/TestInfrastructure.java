package io.jyothirmai.clearfeed;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * What the Spring tests need around them: a throwaway PostgreSQL and Redis (Testcontainers starts
 * them in Docker and removes them afterwards) and a do-nothing video processor, so tests need no ffmpeg.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestInfrastructure {
    @Bean
    @ServiceConnection // Spring points the datasource at this container automatically
    JdbcDatabaseContainer<?> postgres() {
        return new PostgreSQLContainer("postgres:16-alpine");
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redis() {
        return new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    }

    @Bean
    @Primary
    VideoProcessor fakeProcessor() {
        return (original, thumbnail, small) -> { };
    }
}
