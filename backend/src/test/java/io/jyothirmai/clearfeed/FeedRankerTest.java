package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FeedRankerTest {
    private static final Instant NOW = Instant.parse("2026-01-10T12:00:00Z");
    private static final UUID VIEWER = UUID.randomUUID();

    private static FeedRanker.Candidate video(String title, String owner, Duration age, long likes,
                                              boolean followed, int lessFromOwner) {
        UUID ownerId = UUID.nameUUIDFromBytes(owner.getBytes());
        FeedItem item = new FeedItem(UUID.nameUUIDFromBytes(title.getBytes()), title, ownerId, owner,
                NOW.minus(age), likes, false, followed, List.of());
        return new FeedRanker.Candidate(item, lessFromOwner);
    }

    private static List<String> titles(List<FeedItem> ranked) {
        return ranked.stream().map(FeedItem::title).toList();
    }

    private static List<FeedItem> rank(FeedRanker.Prefs prefs, FeedRanker.Candidate... pool) {
        return FeedRanker.rank(List.of(pool), prefs, VIEWER, NOW);
    }

    @Test
    void withOnlyRecencyTheNewestVideoWins() {
        var prefs = new FeedRanker.Prefs(100, 0, 0, 0);
        var ranked = rank(prefs,
                video("old", "a", Duration.ofDays(3), 40, false, 0),
                video("new", "b", Duration.ofMinutes(5), 0, false, 0));
        assertEquals(List.of("new", "old"), titles(ranked));
    }

    @Test
    void withOnlyPopularityTheMostLikedVideoWins() {
        var prefs = new FeedRanker.Prefs(0, 100, 0, 0);
        var ranked = rank(prefs,
                video("new", "a", Duration.ofMinutes(5), 1, false, 0),
                video("loved", "b", Duration.ofDays(3), 30, false, 0));
        assertEquals(List.of("loved", "new"), titles(ranked));
    }

    @Test
    void followingSliderLiftsPeopleYouFollow() {
        var pool = new FeedRanker.Candidate[] {
                video("stranger", "a", Duration.ofMinutes(5), 0, false, 0),
                video("friend", "b", Duration.ofHours(10), 0, true, 0)};
        assertEquals(List.of("stranger", "friend"), titles(rank(new FeedRanker.Prefs(100, 0, 0, 0), pool)));
        assertEquals(List.of("friend", "stranger"), titles(rank(new FeedRanker.Prefs(100, 0, 100, 0), pool)));
    }

    @Test
    void discoverySliderLiftsCreatorsYouDoNotFollow() {
        var pool = new FeedRanker.Candidate[] {
                video("friend", "b", Duration.ofMinutes(5), 0, true, 0),
                video("stranger", "a", Duration.ofHours(10), 0, false, 0)};
        assertEquals(List.of("friend", "stranger"), titles(rank(new FeedRanker.Prefs(100, 0, 0, 0), pool)));
        assertEquals(List.of("stranger", "friend"), titles(rank(new FeedRanker.Prefs(100, 0, 0, 100), pool)));
    }

    @Test
    void yourOwnVideosAreNotDiscovery() {
        FeedItem mine = new FeedItem(UUID.randomUUID(), "mine", VIEWER, "me", NOW.minusSeconds(60), 0, false, false, List.of());
        var ranked = FeedRanker.rank(List.of(new FeedRanker.Candidate(mine, 0)),
                new FeedRanker.Prefs(0, 0, 0, 100), VIEWER, NOW);
        assertEquals("none", ranked.get(0).why().get(0).factor());
    }

    @Test
    void lessLikeThisPushesTheCreatorDownAndSaysSo() {
        var prefs = FeedRanker.Prefs.DEFAULT;
        var ranked = rank(prefs,
                video("a1", "annoying", Duration.ofMinutes(1), 0, false, 1),
                video("b1", "other", Duration.ofHours(6), 0, false, 0));
        assertEquals(List.of("b1", "a1"), titles(ranked));
        var why = ranked.get(1).why();
        assertEquals("less_like_this", why.get(why.size() - 1).factor());
        assertEquals(-50, why.get(why.size() - 1).points());
        assertEquals("You asked for less from @annoying", why.get(why.size() - 1).text());
    }

    @Test
    void thePenaltyStopsGrowingAfterThreeRequests() {
        var prefs = new FeedRanker.Prefs(0, 0, 0, 0);
        var three = rank(prefs, video("x", "a", Duration.ofMinutes(1), 0, false, 3)).get(0).why().get(0);
        var ten = rank(prefs, video("x", "a", Duration.ofMinutes(1), 0, false, 10)).get(0).why().get(0);
        assertEquals(-150, three.points());
        assertEquals(-150, ten.points());
    }

    @Test
    void reasonsAddUpToTheScoreAndComeStrongestFirst() {
        var ranked = rank(FeedRanker.Prefs.DEFAULT, video("v", "maya", Duration.ofHours(24), 50, true, 0));
        var why = ranked.get(0).why();
        // 24 h old: 0.5 * 50 = 25; 50 likes: 1.0 * 50 = 50; followed: 60; discovery: 0 (followed)
        assertEquals(List.of("following", "popularity", "recency"), why.stream().map(Reason::factor).toList());
        assertEquals(List.of(60, 50, 25), why.stream().map(Reason::points).toList());
        assertEquals("Posted 24 hours ago", why.get(2).text());
        assertEquals("You follow @maya", why.get(0).text());
    }

    @Test
    void aVideoWithNothingGoingForItStillGetsAnHonestReason() {
        var ranked = rank(new FeedRanker.Prefs(0, 0, 0, 0), video("v", "a", Duration.ofDays(9), 0, false, 0));
        assertEquals(1, ranked.get(0).why().size());
        assertEquals("none", ranked.get(0).why().get(0).factor());
    }

    @Test
    void tiesFallBackToNewestThenIdSoTheOrderNeverShuffles() {
        var prefs = new FeedRanker.Prefs(0, 0, 0, 0);
        var a = video("a", "x", Duration.ofMinutes(10), 0, false, 0);
        var b = video("b", "x", Duration.ofMinutes(5), 0, false, 0);
        assertEquals(List.of("b", "a"), titles(rank(prefs, a, b)));
        assertEquals(List.of("b", "a"), titles(rank(prefs, b, a)));
    }

    @Test
    void slidersOutsideZeroToHundredAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new FeedRanker.Prefs(101, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new FeedRanker.Prefs(0, -1, 0, 0));
    }

    @Test
    void agesReadNaturally() {
        assertEquals("just now", FeedRanker.ago(Duration.ofSeconds(20)));
        assertEquals("1 minute ago", FeedRanker.ago(Duration.ofMinutes(1)));
        assertEquals("59 minutes ago", FeedRanker.ago(Duration.ofMinutes(59)));
        assertEquals("1 hour ago", FeedRanker.ago(Duration.ofMinutes(61)));
        assertEquals("47 hours ago", FeedRanker.ago(Duration.ofHours(47)));
        assertEquals("3 days ago", FeedRanker.ago(Duration.ofHours(75)));
        assertTrue(FeedRanker.ago(Duration.ofSeconds(-5)).equals("just now"));
    }
}
