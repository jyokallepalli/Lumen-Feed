package io.jyothirmai.clearfeed;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Puts videos in order for one viewer, and records why. Every video gets four signals between
 * 0 and 1 (new, popular, from someone you follow, from someone new to you). The viewer's sliders
 * say how much each signal counts, and "less like this" takes points away per creator. The score
 * is just the sum, so each reason shown to the viewer is exactly a term in that sum.
 *
 * Pure logic with no database and no clock of its own, so every rule here is unit tested.
 */
public final class FeedRanker {
    /** Each slider goes from 0 (ignore) to 100 (count fully). */
    public record Prefs(int recency, int popularity, int following, int discovery) {
        public static final Prefs DEFAULT = new Prefs(50, 50, 60, 30);

        public Prefs {
            check("recency", recency);
            check("popularity", popularity);
            check("following", following);
            check("discovery", discovery);
        }

        private static void check(String name, int value) {
            if (value < 0 || value > 100) {
                throw new IllegalArgumentException(name + " must be between 0 and 100");
            }
        }
    }

    /**
     * A video plus how many times this viewer said "less like this" about its creator, and the
     * video's topics (its tags).
     */
    public record Candidate(FeedItem item, int lessFromOwner, List<String> tags) {
        public Candidate {
            tags = List.copyOf(tags);
        }

        /** A video with no known topics. */
        public Candidate(FeedItem item, int lessFromOwner) {
            this(item, lessFromOwner, List.of());
        }
    }

    /** Each topic the viewer asked for (or against) moves a video by this much, up to twice either way. */
    static final double TOPIC_STEP = 0.4;
    static final int MAX_TOPICS_COUNTED = 2;

    /** A video loses this much of a score (out of 1 per signal) for each "less like this", up to 3. */
    static final double PENALTY_PER_FEEDBACK = 0.5;
    static final int MAX_FEEDBACK_COUNTED = 3;
    /** A video's newness halves every day. */
    static final double HALF_LIFE_HOURS = 24;
    /** Popularity stops growing at this many likes, so one viral video cannot drown everything. */
    static final double LIKES_FOR_FULL_POPULARITY = 50;

    private FeedRanker() { }

    private record Scored(FeedItem item, double score) { }

    /** Best first, with no topic preferences. */
    public static List<FeedItem> rank(List<Candidate> pool, Prefs prefs, UUID viewer, Instant now) {
        return rank(pool, prefs, Map.of(), viewer, now);
    }

    /**
     * Best first. Equal scores fall back to newest first, then id, so the order is always the same.
     * "topics" maps a topic to 1 (more of this) or -1 (less of this).
     */
    public static List<FeedItem> rank(List<Candidate> pool, Prefs prefs, Map<String, Integer> topics,
                                      UUID viewer, Instant now) {
        Comparator<Scored> order = Comparator.comparingDouble(Scored::score).reversed()
                .thenComparing((Scored s) -> s.item().uploadedAt(), Comparator.reverseOrder())
                .thenComparing((Scored s) -> s.item().id(), Comparator.reverseOrder());
        return pool.stream()
                .map(c -> score(c, prefs, topics, viewer, now))
                .sorted(order)
                .map(Scored::item)
                .toList();
    }

    private static Scored score(Candidate c, Prefs prefs, Map<String, Integer> topics, UUID viewer, Instant now) {
        FeedItem item = c.item();
        boolean own = item.ownerId().equals(viewer);
        Duration age = Duration.between(item.uploadedAt(), now);
        double hours = Math.max(0, age.toSeconds() / 3600.0);

        double fresh = Math.pow(0.5, hours / HALF_LIFE_HOURS);
        double popular = Math.min(1, Math.log1p(item.likeCount()) / Math.log1p(LIKES_FOR_FULL_POPULARITY));
        double followed = item.followingOwner() ? 1 : 0;
        double discovered = (!item.followingOwner() && !own) ? 1 : 0;
        double penalty = -PENALTY_PER_FEEDBACK * Math.min(c.lessFromOwner(), MAX_FEEDBACK_COUNTED);

        double wFresh = prefs.recency() / 100.0 * fresh;
        double wPopular = prefs.popularity() / 100.0 * popular;
        double wFollowed = prefs.following() / 100.0 * followed;
        double wDiscovered = prefs.discovery() / 100.0 * discovered;

        List<String> more = c.tags().stream().filter(t -> topics.getOrDefault(t, 0) > 0).toList();
        List<String> fewer = c.tags().stream().filter(t -> topics.getOrDefault(t, 0) < 0).toList();
        double wMore = TOPIC_STEP * Math.min(more.size(), MAX_TOPICS_COUNTED);
        double wFewer = -TOPIC_STEP * Math.min(fewer.size(), MAX_TOPICS_COUNTED);

        List<Reason> why = new ArrayList<>();
        add(why, "topic_more", "You asked for more: " + String.join(", ", more), wMore);
        add(why, "topic_less", "You asked for less: " + String.join(", ", fewer), wFewer);
        add(why, "recency", "Posted " + ago(age), wFresh);
        add(why, "popularity", item.likeCount() + (item.likeCount() == 1 ? " person likes" : " people like") + " it", wPopular);
        add(why, "following", "You follow @" + item.ownerUsername(), wFollowed);
        add(why, "discovery", "New to you: you don't follow @" + item.ownerUsername() + " yet", wDiscovered);
        add(why, "less_like_this", "You asked for less from @" + item.ownerUsername(), penalty);
        why.sort(Comparator.comparingInt(Reason::points).reversed());
        if (why.isEmpty()) {
            why.add(new Reason("none", "Nothing in your settings favors this video; it is here to fill the feed", 0));
        }
        double total = wFresh + wPopular + wFollowed + wDiscovered + penalty + wMore + wFewer;
        return new Scored(item.withWhy(List.copyOf(why)), total);
    }

    private static void add(List<Reason> reasons, String factor, String text, double contribution) {
        int points = (int) Math.round(contribution * 100);
        if (points != 0) {
            reasons.add(new Reason(factor, text, points));
        }
    }

    /** "just now", "5 minutes ago", "3 hours ago", "2 days ago". */
    static String ago(Duration age) {
        long minutes = Math.max(0, age.toMinutes());
        if (minutes < 1) return "just now";
        if (minutes < 60) return minutes + (minutes == 1 ? " minute ago" : " minutes ago");
        long hours = minutes / 60;
        if (hours < 48) return hours + (hours == 1 ? " hour ago" : " hours ago");
        long days = hours / 24;
        return days + " days ago";
    }
}
