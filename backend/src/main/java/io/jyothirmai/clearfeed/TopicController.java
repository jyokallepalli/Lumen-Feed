package io.jyothirmai.clearfeed;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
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

/** Topics to choose from, and each person's "more of this" / "less of this" choices. */
@RestController
public class TopicController {
    /** The same shape the tag writer allows, so a topic can never be anything else. */
    private static final Pattern TOPIC = Pattern.compile("[a-z0-9][a-z0-9 -]{0,23}");

    public record Choice(String topic, int weight) { }

    public record WeightBody(Integer weight) { }

    private final TopicRepository topics;
    private final FeedService feeds;

    public TopicController(TopicRepository topics, FeedService feeds) {
        this.topics = topics;
        this.feeds = feeds;
    }

    /** Open to everyone. */
    @GetMapping("/api/topics")
    public List<TopicRepository.TopicCount> popular() {
        return topics.popular(20);
    }

    @GetMapping("/api/me/topics")
    public List<Choice> mine(@RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        return topics.weights(userId).entrySet().stream()
                .map(e -> new Choice(e.getKey(), e.getValue()))
                .sorted(java.util.Comparator.comparing(Choice::topic))
                .toList();
    }

    @PutMapping("/api/me/topics/{topic}")
    public Choice set(@PathVariable("topic") String topic, @RequestBody WeightBody body,
                      @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        check(topic);
        if (body.weight() == null || (body.weight() != 1 && body.weight() != -1)) {
            throw new IllegalArgumentException("weight must be 1 (more) or -1 (less)");
        }
        topics.set(userId, topic, body.weight());
        feeds.refresh(userId); // the next feed is ranked with this choice
        return new Choice(topic, body.weight());
    }

    @DeleteMapping("/api/me/topics/{topic}")
    public Choice clear(@PathVariable("topic") String topic, @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        check(topic);
        topics.remove(userId, topic);
        feeds.refresh(userId);
        return new Choice(topic, 0);
    }

    private static void check(String topic) {
        if (!TOPIC.matcher(topic).matches()) {
            throw new IllegalArgumentException("Not a valid topic");
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
