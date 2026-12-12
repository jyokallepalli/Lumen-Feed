package io.jyothirmai.clearfeed;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final TokenService tokens;

    public WebConfig(TokenService tokens) {
        this.tokens = tokens;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Needs a login.
        registry.addInterceptor(new AuthInterceptor(tokens, true)).addPathPatterns(
                "/api/auth/me",
                "/api/videos",            // upload
                "/api/videos/mine",
                "/api/videos/*/like",
                "/api/videos/*/less",
                "/api/videos/*/run",
                "/api/llm/stats",
                "/api/me/preferences",
                "/api/me/topics",
                "/api/me/topics/*",
                "/api/comments/*",
                "/api/users/*/follow");
        // Works for visitors too, but knows who you are when you are logged in.
        registry.addInterceptor(new AuthInterceptor(tokens, false)).addPathPatterns(
                "/api/feed",
                "/api/videos/*/view",
                "/api/videos/*/comments",
                "/api/search",
                "/api/users/*");
    }
}
