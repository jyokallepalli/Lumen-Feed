package io.jyothirmai.clearfeed;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The feed sliders and "less like this". All of it needs a login. */
@RestController
public class PreferenceController {
    /** Every slider is required, so a typo in a field name is an error instead of a silent 0. */
    public record PrefsBody(Integer recency, Integer popularity, Integer following, Integer discovery) { }

    public record Hidden(boolean hidden) { }

    private final PreferenceRepository prefs;
    private final VideoCatalog videos;
    private final FeedService feeds;

    public PreferenceController(PreferenceRepository prefs, VideoCatalog videos, FeedService feeds) {
        this.prefs = prefs;
        this.videos = videos;
        this.feeds = feeds;
    }

    @GetMapping("/api/me/preferences")
    public FeedRanker.Prefs get(@RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        return prefs.get(userId);
    }

    @PutMapping("/api/me/preferences")
    public FeedRanker.Prefs save(@RequestAttribute(AuthInterceptor.USER_ID) UUID userId,
                                 @RequestBody PrefsBody body) {
        if (body.recency() == null || body.popularity() == null || body.following() == null
                || body.discovery() == null) {
            throw new IllegalArgumentException("Send all four: recency, popularity, following, discovery");
        }
        FeedRanker.Prefs saved = prefs.save(userId, new FeedRanker.Prefs(
                body.recency(), body.popularity(), body.following(), body.discovery()));
        feeds.refresh(userId); // the next feed is ranked with the new sliders
        return saved;
    }

    @PutMapping("/api/videos/{id}/less")
    public Hidden less(@PathVariable("id") UUID videoId, @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        Video video = videos.find(videoId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such video"));
        if (video.ownerId().equals(userId)) {
            throw new IllegalArgumentException("That is your own video");
        }
        prefs.lessLikeThis(userId, videoId, video.ownerId());
        feeds.refresh(userId);
        return new Hidden(true);
    }

    @DeleteMapping("/api/videos/{id}/less")
    public Hidden undoLess(@PathVariable("id") UUID videoId, @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        prefs.undoLessLikeThis(userId, videoId);
        feeds.refresh(userId);
        return new Hidden(false);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
