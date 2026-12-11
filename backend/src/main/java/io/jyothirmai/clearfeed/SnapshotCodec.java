package io.jyothirmai.clearfeed;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Turns a ranked video into one line of text for Redis and back. Hand-written on purpose: the
 * format is tiny, has no library to depend on, and is covered by round-trip tests.
 * Fields are separated by control characters that cannot appear in usernames or reasons, and
 * any control character in a title is replaced by a space before it is stored.
 */
final class SnapshotCodec {
    private static final char FIELD = '\u001f';
    private static final char REASON = '\u001e';
    private static final char PART = '\u001d';
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1f]");

    private SnapshotCodec() { }

    static String encode(FeedItem item) {
        StringBuilder why = new StringBuilder();
        for (Reason r : item.why()) {
            if (why.length() > 0) {
                why.append(REASON);
            }
            why.append(clean(r.factor())).append(PART).append(r.points()).append(PART).append(clean(r.text()));
        }
        return String.join(String.valueOf(FIELD),
                item.id().toString(),
                clean(item.title()),
                item.ownerId().toString(),
                clean(item.ownerUsername()),
                item.uploadedAt().toString(),
                Long.toString(item.likeCount()),
                item.likedByMe() ? "1" : "0",
                item.followingOwner() ? "1" : "0",
                why.toString(),
                Long.toString(item.views()));
    }

    /** Throws IllegalArgumentException for anything that is not a line this class wrote. */
    static FeedItem decode(String line) {
        try {
            String[] f = line.split(String.valueOf(FIELD), -1);
            if (f.length != 10) {
                throw new IllegalArgumentException("expected 10 fields, found " + f.length);
            }
            List<Reason> why = new ArrayList<>();
            if (!f[8].isEmpty()) {
                for (String part : f[8].split(String.valueOf(REASON), -1)) {
                    String[] p = part.split(String.valueOf(PART), -1);
                    if (p.length != 3) {
                        throw new IllegalArgumentException("bad reason");
                    }
                    why.add(new Reason(p[0], p[2], Integer.parseInt(p[1])));
                }
            }
            return new FeedItem(UUID.fromString(f[0]), f[1], UUID.fromString(f[2]), f[3],
                    Instant.parse(f[4]), Long.parseLong(f[5]), "1".equals(f[6]), "1".equals(f[7]),
                    List.copyOf(why), Long.parseLong(f[9]));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Unreadable snapshot entry", e);
        }
    }

    private static String clean(String text) {
        return CONTROL.matcher(text).replaceAll(" ");
    }
}
