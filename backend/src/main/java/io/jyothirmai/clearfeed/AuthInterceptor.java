package io.jyothirmai.clearfeed;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Reads "Authorization: Bearer ..." before an endpoint runs and puts the user's id on the request.
 * When login is required, a missing or bad token means 401. When it is optional (the feed), the
 * request simply carries on as a visitor.
 */
public class AuthInterceptor implements HandlerInterceptor {
    public static final String USER_ID = "lumen.userId";
    private static final String PREFIX = "Bearer ";

    private final TokenService tokens;
    private final boolean required;

    public AuthInterceptor(TokenService tokens, boolean required) {
        this.tokens = tokens;
        this.required = required;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String header = request.getHeader("Authorization");
        Optional<UUID> userId = header != null && header.startsWith(PREFIX)
                ? tokens.verify(header.substring(PREFIX.length()).trim())
                : Optional.empty();
        if (userId.isPresent()) {
            request.setAttribute(USER_ID, userId.get());
        } else if (required) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    header == null ? "Log in first" : "Log in again");
        }
        return true;
    }
}
