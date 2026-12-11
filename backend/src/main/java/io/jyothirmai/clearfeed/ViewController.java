package io.jyothirmai.clearfeed;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ViewController {
    private final VideoCatalog videos;
    private final ViewTracker tracker;

    public ViewController(VideoCatalog videos, ViewTracker tracker) {
        this.videos = videos;
        this.tracker = tracker;
    }

    /**
     * "I started playing this." Answers 202 Accepted straight away; the count is updated a moment
     * later by the Kafka consumer. Open to visitors. Every call is one view for now, so a person
     * could inflate a count by calling it in a loop; real counting needs rate limits.
     */
    @PostMapping("/api/videos/{id}/view")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void view(@PathVariable("id") UUID videoId,
                     @RequestAttribute(value = AuthInterceptor.USER_ID, required = false) UUID viewer) {
        if (videos.find(videoId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such video");
        }
        tracker.track(videoId, viewer);
    }
}
