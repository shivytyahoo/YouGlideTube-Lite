package io.github.shivytyahoo.youglidetube.lite.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.github.shivytyahoo.youglidetube.lite.core.Models.CommentItem;

/**
 * Shared guards for comment/post engagement, hand-written for Lite.
 *
 * Three jobs the watch, Shorts and channel-post surfaces all need and
 * used to each half-do (or not do):
 *
 * 1. Double-tap guards. One vote/write per comment or post may be in
 *    flight at a time. A fast second tap on Like used to send a second
 *    performCommentAction while the first was still travelling, and
 *    the two answers raced the optimistic counter. Callers acquire a
 *    key before the write and release it in both callbacks; a tap that
 *    cannot acquire is dropped, never queued.
 *
 * 2. Stale write-token detection. Comment/post write tokens
 *    (createReplyParams, performCommentAction endpoints, edit params)
 *    are minted with the list payload and go stale while a sheet sits
 *    open. The server then refuses with HTTP 400/403/404 or an
 *    invalid-params message, which is a refusal, not an applied
 *    write, so refreshing the token and retrying once is safe.
 *    Network failures are deliberately NOT stale: the write may have
 *    landed, and retrying a reply could post it twice.
 *
 * 3. Oldest comment order. YouTube serves Top and Newest only; Oldest
 *    is the chronological (Newest) list read backwards, pinned first,
 *    with a stable age sort so coarse buckets ("2 days ago") keep the
 *    reversed server order inside the bucket. Callers must feed this
 *    the Newest-ordered rows, never the Top rows.
 */
public final class EngagementGuards {

    private static final Set<String> IN_FLIGHT = new HashSet<String>();

    private EngagementGuards() {
    }

    // ------------------------------------------------------ double-tap guard

    /** True when this caller now owns the key; false = drop the tap. */
    public static boolean tryAcquire(String key) {
        if (key == null || key.isEmpty()) {
            return true;
        }
        synchronized (IN_FLIGHT) {
            return IN_FLIGHT.add(key);
        }
    }

    public static void release(String key) {
        if (key == null) {
            return;
        }
        synchronized (IN_FLIGHT) {
            IN_FLIGHT.remove(key);
        }
    }

    public static boolean inFlight(String key) {
        synchronized (IN_FLIGHT) {
            return key != null && IN_FLIGHT.contains(key);
        }
    }

    /**
     * Stable guard/identity key for one comment row: the server id
     * when present, otherwise author + time + text (author + text
     * alone collides for duplicate comments and bound replies to the
     * wrong parent).
     */
    public static String commentKey(CommentItem item) {
        if (item == null) {
            return "";
        }
        if (item.commentId != null && !item.commentId.isEmpty()) {
            return "id:" + item.commentId;
        }
        return item.author + "|" + item.timeText + "|" + item.text;
    }

    public static String voteKey(String surface, CommentItem item) {
        return surface + ":vote:" + commentKey(item);
    }

    // ------------------------------------------------------ stale write token

    /**
     * True when a comment/post write was refused in a way a fresh
     * token can fix. Matches the raw HTTP shapes and the friendly
     * messages AccountExtras/EngagementApi map them to (403 becomes
     * "Sign in again...", 400/404 become "The server refused this
     * (HTTP ...)"), plus explicit invalid-token wording.
     */
    public static boolean isStaleWriteError(String message) {
        if (message == null) {
            return false;
        }
        String lower = message.toLowerCase(Locale.US);
        if (lower.contains("http 400") || lower.contains("http 403")
                || lower.contains("http 404")) {
            return true;
        }
        if (lower.startsWith("sign in again")) {
            return true;
        }
        return lower.contains("invalid") && (lower.contains("token")
                || lower.contains("param")
                || lower.contains("endpoint")
                || lower.contains("argument"));
    }

    // ------------------------------------------------------ oldest order

    /**
     * Oldest-first view of Newest-ordered top-level rows. Pinned rows
     * stay first (main-app behaviour); the rest are reversed, then
     * stably sorted by parsed age descending so a row the server
     * bucketed coarsely still lands behind genuinely older rows.
     * Rows whose age does not parse keep their reversed position at
     * the end rather than sorting as brand new.
     */
    public static List<CommentItem> oldestOrder(List<CommentItem> newest) {
        List<CommentItem> pinned = new ArrayList<CommentItem>();
        List<CommentItem> rest = new ArrayList<CommentItem>();
        if (newest != null) {
            for (CommentItem item : newest) {
                if (item == null || item.isReply) {
                    continue;
                }
                if (item.pinnedText != null
                        && !item.pinnedText.isEmpty()) {
                    pinned.add(item);
                } else {
                    rest.add(item);
                }
            }
        }
        Collections.reverse(rest);
        // Stable sort: equal ages keep the reversed server order,
        // which inside one coarse bucket is oldest-first already.
        Collections.sort(rest, new Comparator<CommentItem>() {
            @Override
            public int compare(CommentItem a, CommentItem b) {
                long ageA = ageMs(a.timeText);
                long ageB = ageMs(b.timeText);
                if (ageA < 0 && ageB < 0) {
                    return 0;
                }
                if (ageA < 0) {
                    return 1;
                }
                if (ageB < 0) {
                    return -1;
                }
                return ageA > ageB ? -1 : (ageA == ageB ? 0 : 1);
            }
        });
        List<CommentItem> out = new ArrayList<CommentItem>(pinned);
        out.addAll(rest);
        return out;
    }

    /**
     * Age in ms from a relative time label ("3 days ago", "just
     * now", "(edited) 2 years ago"), or -1 when it carries no age.
     */
    public static long ageMs(String timeText) {
        if (timeText == null) {
            return -1;
        }
        String text = timeText.toLowerCase(Locale.US).trim();
        if (text.contains("just now") || text.equals("now")) {
            return 0;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(\\d+)\\s*(second|minute|hour|day|week|month|year)")
                .matcher(text);
        if (!matcher.find()) {
            return -1;
        }
        long value;
        try {
            value = Long.parseLong(matcher.group(1));
        } catch (NumberFormatException e) {
            return -1;
        }
        String unit = matcher.group(2);
        long unitMs;
        if ("second".equals(unit)) {
            unitMs = 1000L;
        } else if ("minute".equals(unit)) {
            unitMs = 60_000L;
        } else if ("hour".equals(unit)) {
            unitMs = 3_600_000L;
        } else if ("day".equals(unit)) {
            unitMs = 86_400_000L;
        } else if ("week".equals(unit)) {
            unitMs = 7L * 86_400_000L;
        } else if ("month".equals(unit)) {
            unitMs = 30L * 86_400_000L;
        } else {
            unitMs = 365L * 86_400_000L;
        }
        return value * unitMs;
    }
}
