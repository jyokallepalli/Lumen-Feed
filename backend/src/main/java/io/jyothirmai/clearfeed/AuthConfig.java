package io.jyothirmai.clearfeed;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration
public class AuthConfig {
    @Bean
    PasswordHasher passwordHasher() {
        return new PasswordHasher();
    }

    @Bean
    TokenService tokenService(@Value("${lumen.jwt.secret}") String secret,
                              @Value("${lumen.jwt.ttl-hours}") long ttlHours) {
        return new TokenService(secret.getBytes(StandardCharsets.UTF_8),
                Duration.ofHours(ttlHours), Clock.systemUTC());
    }

    @Bean
    UserRepository userRepository(JdbcClient jdbc) {
        return new UserRepository(jdbc);
    }

    @Bean
    AuthService authService(UserRepository users, PasswordHasher hasher, TokenService tokens) {
        return new AuthService(users, hasher, tokens);
    }
}
