package io.jyothirmai.clearfeed;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.output.Slf4jLogConsumer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * What the Spring tests need around them: a throwaway PostgreSQL, Redis and Kafka (Testcontainers starts
 * them in Docker and removes them afterwards) and a do-nothing video processor, so tests need no ffmpeg.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestInfrastructure {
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

    /**
     * The same single-node Kafka the docker-compose file starts, on its own fixed port (19093, so it never
     * clashes with the development broker on 19092). A fixed port is needed because the broker tells clients
     * its own address, and that address has to be the one the tests can reach.
     */
    @Bean
    GenericContainer<?> kafka() {
        return new GenericContainer<>(DockerImageName.parse("apache/kafka:3.9.0"))
                .withExposedPorts(19093)
                .withEnv("KAFKA_NODE_ID", "1")
                .withEnv("KAFKA_PROCESS_ROLES", "broker,controller")
                .withEnv("KAFKA_LISTENERS", "PLAINTEXT://:19093,CONTROLLER://:9093")
                .withEnv("KAFKA_ADVERTISED_LISTENERS", "PLAINTEXT://localhost:19093")
                .withEnv("KAFKA_CONTROLLER_LISTENER_NAMES", "CONTROLLER")
                .withEnv("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", "CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT")
                .withEnv("KAFKA_INTER_BROKER_LISTENER_NAME", "PLAINTEXT")
                .withEnv("KAFKA_CONTROLLER_QUORUM_VOTERS", "1@localhost:9093")
                .withEnv("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", "1")
                .withEnv("KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR", "1")
                .withEnv("KAFKA_TRANSACTION_STATE_LOG_MIN_ISR", "1")
                .withEnv("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0")
                .withEnv("KAFKA_HEAP_OPTS", "-Xmx512m -Xms256m")
                .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindPort(19093), new ExposedPort(19093))))
                .withLogConsumer(new Slf4jLogConsumer(org.slf4j.LoggerFactory.getLogger("kafka-container")))
                .waitingFor(Wait.forLogMessage(".*Kafka Server started.*", 1));
    }

    /** Points Spring at that broker; asking for the container here makes it start first. */
    @Bean
    DynamicPropertyRegistrar kafkaAddress(@Qualifier("kafka") GenericContainer<?> kafka) {
        return registry -> registry.add("spring.kafka.bootstrap-servers", () -> "localhost:19093");
    }

    @Bean
    @Primary
    VideoProcessor fakeProcessor() {
        return (original, thumbnail, small) -> { };
    }
}
