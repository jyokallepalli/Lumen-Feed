package io.jyothirmai.clearfeed;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Search by title or topic. Open to everyone. Results are newest first and say why they matched. */
@RestController
public class SearchController {
    private static final int LIMIT = 30;
    private static final List<Reason> WHY = List.of(new Reason("search", "Matches your search", 0));

    private final FeedRepository feed;

    public SearchController(FeedRepository feed) {
        this.feed = feed;
    }

    @GetMapping("/api/search")
    public List<FeedItem> search(@RequestParam("q") String q,
            @RequestAttribute(value = AuthInterceptor.USER_ID, required = false) UUID viewer) {
        return feed.search(viewer, q, LIMIT).stream().map(i -> i.withWhy(WHY)).toList();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
