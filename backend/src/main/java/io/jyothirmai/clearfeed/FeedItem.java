package io.jyothirmai.clearfeed;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One video as the feed shows it, with the numbers and flags for the person looking. */
public record FeedItem(UUID id, String title, UUID ownerId, String ownerUsername, Instant uploadedAt,
                       long likeCount, boolean likedByMe, boolean followingOwner, List<Reason> why) {

    public FeedItem withWhy(List<Reason> reasons) {
        return new FeedItem(id, title, ownerId, ownerUsername, uploadedAt, likeCount, likedByMe,
                followingOwner, reasons);
    }
}
