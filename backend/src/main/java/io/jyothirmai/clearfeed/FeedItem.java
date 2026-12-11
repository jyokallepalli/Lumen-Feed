package io.jyothirmai.clearfeed;

import java.time.Instant;
import java.util.UUID;

/** One video as the feed shows it, with the numbers and flags for the person looking. */
public record FeedItem(UUID id, String title, UUID ownerId, String ownerUsername, Instant uploadedAt,
                       long likeCount, boolean likedByMe, boolean followingOwner) { }
