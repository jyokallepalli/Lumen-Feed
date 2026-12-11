package io.jyothirmai.clearfeed;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/feed")
public class FeedController {
    private static final int DEFAULT_LIMIT = 10;
    private static final int MAX_LIMIT = 50;

    /** nextCursor is null on the last page; send it back as "after" to get the next one. */
    public record FeedPage(List<FeedItem> items, UUID nextCursor) { }

    private final FeedRepository feed;

    public FeedController(FeedRepository feed) {
        this.feed = feed;
    }

    /** Open to everyone; logged-in viewers also get their own like and follow flags. */
    @GetMapping
    public FeedPage page(@RequestAttribute(value = AuthInterceptor.USER_ID, required = false) UUID viewer,
                         @RequestParam(name = "following", defaultValue = "false") boolean followingOnly,
                         @RequestParam(name = "after", required = false) UUID after,
                         @RequestParam(name = "limit", defaultValue = "" + DEFAULT_LIMIT) int limit) {
        if (followingOnly && viewer == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in to see videos from people you follow");
        }
        int size = Math.max(1, Math.min(limit, MAX_LIMIT));
        List<FeedItem> items = feed.page(viewer, followingOnly, after, size + 1); // one extra tells us if more exist
        if (items.size() <= size) {
            return new FeedPage(items, null);
        }
        List<FeedItem> kept = items.subList(0, size);
        return new FeedPage(kept, kept.get(size - 1).id());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
