package io.jyothirmai.clearfeed;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * What the Spring tests need around them: a throwaway PostgreSQL (Testcontainers starts it in
 * Docker and removes it afterwards) and a do-nothing video processor, so tests need no ffmpeg.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestInfrastructure {
    @Bean
    @ServiceConnection // Spring points the datasource at this container automatically
    JdbcDatabaseContainer<?> postgres() {
        return new PostgreSQLContainer("postgres:16-alpine");
    }

    @Bean
    @Primary
    VideoProcessor fakeProcessor() {
        return (original, thumbnail, small) -> { };
    }
}
