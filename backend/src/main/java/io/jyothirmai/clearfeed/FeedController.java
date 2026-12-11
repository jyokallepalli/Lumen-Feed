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

    private final FeedRepository feed;
    private final FeedService feeds;

    public FeedController(FeedRepository feed, FeedService feeds) {
        this.feed = feed;
        this.feeds = feeds;
    }

    /**
     * Open to everyone; logged-in viewers also get their own flags, sliders and hidden videos.
     * "For you" is ranked by the viewer's sliders and every video says why it is there.
     * "Following" is plain newest-first, and says so.
     */
    @GetMapping
    public FeedPage page(@RequestAttribute(value = AuthInterceptor.USER_ID, required = false) UUID viewer,
                         @RequestParam(name = "following", defaultValue = "false") boolean followingOnly,
                         @RequestParam(name = "after", required = false) String after,
                         @RequestParam(name = "limit", defaultValue = "" + DEFAULT_LIMIT) int limit) {
        int size = Math.max(1, Math.min(limit, MAX_LIMIT));
        if (followingOnly) {
            if (viewer == null) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in to see videos from people you follow");
            }
            return newestFirst(viewer, after == null ? null : UUID.fromString(after), size);
        }
        return feeds.page(viewer, after, size);
    }

    private FeedPage newestFirst(UUID viewer, UUID after, int size) {
        List<FeedItem> items = feed.page(viewer, true, after, size + 1); // one extra tells us if more exist
        List<Reason> why = List.of(new Reason("newest", "Newest first from people you follow", 0));
        List<FeedItem> kept = items.stream().limit(size).map(i -> i.withWhy(why)).toList();
        return new FeedPage(kept, items.size() > size ? kept.get(size - 1).id().toString() : null, "database");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
