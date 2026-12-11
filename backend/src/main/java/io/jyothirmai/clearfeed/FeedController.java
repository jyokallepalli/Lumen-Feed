package io.jyothirmai.clearfeed;

import java.time.Instant;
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
    public record FeedPage(List<FeedItem> items, String nextCursor) { }

    private final FeedRepository feed;
    private final PreferenceRepository preferences;

    public FeedController(FeedRepository feed, PreferenceRepository preferences) {
        this.feed = feed;
        this.preferences = preferences;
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
        return ranked(viewer, after == null ? 0 : parseOffset(after), size);
    }

    private FeedPage newestFirst(UUID viewer, UUID after, int size) {
        List<FeedItem> items = feed.page(viewer, true, after, size + 1); // one extra tells us if more exist
        List<Reason> why = List.of(new Reason("newest", "Newest first from people you follow", 0));
        List<FeedItem> kept = items.stream().limit(size).map(i -> i.withWhy(why)).toList();
        return new FeedPage(kept, items.size() > size ? kept.get(size - 1).id().toString() : null);
    }

    /**
     * The ranked list is rebuilt on each request and the cursor is a position in it, so a new
     * upload or a changed slider between two page loads can shift things a little. Fine for a
     * feed; step 5 stores a snapshot in Redis to make paging stable.
     */
    private FeedPage ranked(UUID viewer, int offset, int size) {
        FeedRanker.Prefs prefs = viewer == null ? FeedRanker.Prefs.DEFAULT : preferences.get(viewer);
        List<FeedItem> all = FeedRanker.rank(feed.candidates(viewer), prefs, viewer, Instant.now());
        int end = Math.min(all.size(), offset + size);
        List<FeedItem> items = offset >= all.size() ? List.of() : all.subList(offset, end);
        return new FeedPage(items, end < all.size() ? String.valueOf(end) : null);
    }

    private static int parseOffset(String cursor) {
        int offset = Integer.parseInt(cursor); // not a number: NumberFormatException, which becomes a 400
        if (offset < 0) {
            throw new IllegalArgumentException("Bad cursor");
        }
        return offset;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
