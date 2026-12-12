package io.jyothirmai.clearfeed;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Reading comments is open to everyone; writing and deleting need a login. */
@RestController
public class CommentController {
    static final int MAX_LENGTH = 300;
    private static final int PAGE = 50;

    public record NewComment(String body) { }

    private final CommentRepository comments;
    private final VideoCatalog videos;

    public CommentController(CommentRepository comments, VideoCatalog videos) {
        this.comments = comments;
        this.videos = videos;
    }

    @GetMapping("/api/videos/{id}/comments")
    public List<CommentRepository.Comment> list(@PathVariable("id") UUID videoId,
            @RequestAttribute(value = AuthInterceptor.USER_ID, required = false) UUID viewer) {
        requireVideo(videoId);
        return comments.list(videoId, viewer, PAGE);
    }

    @PostMapping("/api/videos/{id}/comments")
    public CommentRepository.Comment add(@PathVariable("id") UUID videoId, @RequestBody NewComment body,
            @RequestAttribute(value = AuthInterceptor.USER_ID, required = false) UUID userId) {
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in to comment");
        }
        requireVideo(videoId);
        String text = clean(body.body());
        if (text.isEmpty() || text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("A comment is 1 to " + MAX_LENGTH + " characters");
        }
        return comments.add(videoId, userId, text);
    }

    /** Needs a login (see WebConfig). Someone else's comment looks the same as one that does not exist. */
    @DeleteMapping("/api/comments/{id}")
    public void delete(@PathVariable("id") UUID commentId, @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        if (!comments.delete(commentId, userId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    /** Line breaks, tabs and other control characters become spaces; the text is trimmed. */
    static String clean(String text) {
        return text == null ? "" : text.replaceAll("\\p{Cntrl}", " ").trim();
    }

    private void requireVideo(UUID id) {
        if (videos.find(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such video");
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
