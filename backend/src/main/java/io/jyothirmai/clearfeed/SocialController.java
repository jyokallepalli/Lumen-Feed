package io.jyothirmai.clearfeed;

import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Likes, follows and profiles. PUT and DELETE can be repeated safely: the result is the same. */
@RestController
public class SocialController {
    private final SocialRepository social;
    private final VideoCatalog videos;

    public SocialController(SocialRepository social, VideoCatalog videos) {
        this.social = social;
        this.videos = videos;
    }

    @PutMapping("/api/videos/{id}/like")
    public SocialRepository.LikeState like(@PathVariable("id") UUID videoId,
                                           @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        requireVideo(videoId);
        return social.like(userId, videoId);
    }

    @DeleteMapping("/api/videos/{id}/like")
    public SocialRepository.LikeState unlike(@PathVariable("id") UUID videoId,
                                             @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        requireVideo(videoId);
        return social.unlike(userId, videoId);
    }

    @PutMapping("/api/users/{username}/follow")
    public SocialRepository.Profile follow(@PathVariable("username") String username,
                                           @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        SocialRepository.Profile target = requireUser(username, userId);
        if (target.id().equals(userId)) {
            throw new IllegalArgumentException("You cannot follow yourself");
        }
        social.follow(userId, target.id());
        return requireUser(username, userId);
    }

    @DeleteMapping("/api/users/{username}/follow")
    public SocialRepository.Profile unfollow(@PathVariable("username") String username,
                                              @RequestAttribute(AuthInterceptor.USER_ID) UUID userId) {
        SocialRepository.Profile target = requireUser(username, userId);
        social.unfollow(userId, target.id());
        return requireUser(username, userId);
    }

    @GetMapping("/api/users/{username}")
    public SocialRepository.Profile profile(@PathVariable("username") String username,
                                            @RequestAttribute(value = AuthInterceptor.USER_ID, required = false) UUID viewer) {
        return requireUser(username, viewer);
    }

    private void requireVideo(UUID id) {
        if (videos.find(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such video");
        }
    }

    private SocialRepository.Profile requireUser(String username, UUID viewer) {
        return social.profile(username.trim().toLowerCase(Locale.ROOT), viewer)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such user"));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
