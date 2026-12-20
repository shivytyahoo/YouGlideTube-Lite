import io.github.shivytyahoo.youglidetube.lite.ui.OverlayGeometry;

/**
 * JVM harness for the player overlay geometry. The old overlay was a
 * nest of layouts whose on-device rectangles never matched the dp
 * numbers audited on paper (top row in the letterbox, pills floating
 * mid-height, seek bar below the picture). This harness feeds real
 * surface rectangles through the exact code PlayerOverlayView draws
 * with and asserts: every element inside the surface, no overlaps
 * between controls, top row on the top edge, seek bar on the bottom
 * edge, centre cluster clear of pills, hit-testing and D-pad moves.
 *
 * Run: tests/run-overlay-geometry-test.sh
 */
public final class OverlayGeometryTest {

    private static int failures;

    private static final String[] NAMES = {
            "COLLAPSE", "TITLE", "PIP", "CAST", "SLEEP", "SETTINGS",
            "PREVIOUS", "PLAY", "NEXT", "TIME_PILL", "QUALITY_PILL",
            "FULLSCREEN", "SEEK", "RESIZE"};

    public static void main(String[] args) {
        // Portrait phone surfaces (dp): 16:9 and 2.39:1 trailer at
        // three widths, plus a letterboxed surface offset in its frame.
        check("portrait 360x202 (16:9)", 0, 0, 360, 202, false, false);
        check("portrait 360x151 (2.39:1)", 0, 0, 360, 151, false, false);
        check("portrait 320x180 (16:9)", 0, 0, 320, 180, false, false);
        check("portrait 320x134 (2.39:1)", 0, 0, 320, 134, false, false);
        check("portrait 412x232 (16:9)", 0, 0, 412, 232, false, false);
        check("portrait 412x172 (2.39:1)", 0, 0, 412, 172, false, false);
        check("portrait letterboxed offset", 0, 26, 360, 151, false, false);
        check("portrait 360x101 (32:9)", 0, 0, 360, 101, false, false);
        // Fullscreen landscape.
        check("fullscreen 740x360", 0, 0, 740, 360, false, true);
        check("fullscreen 640x320", 0, 0, 640, 320, false, true);
        check("fullscreen 800x335 (2.39:1)", 0, 0, 800, 335, false, true);
        // TV.
        check("tv 960x540", 0, 0, 960, 540, true, true);
        check("tv 1280x720", 0, 0, 1280, 720, true, true);
        check("tv 960x402 (2.39:1)", 0, 0, 960, 402, true, true);

        glyphChecks();
        hitTests();
        focusMoves();

        if (failures > 0) {
            System.out.println("FAILED: " + failures + " assertion(s)");
            System.exit(1);
        }
        System.out.println("ALL OVERLAY GEOMETRY CHECKS PASSED");
    }

    private static void check(String label, float sx, float sy, float sw,
                              float sh, boolean tv, boolean wide) {
        // Measured text widths at pill size: "0:31 / 2:37" and "720p".
        OverlayGeometry g = OverlayGeometry.compute(
                sx, sy, sw, sh, tv, wide, 62f, 30f);
        System.out.println("== " + label + " surface (" + (int) sx + ","
                + (int) sy + ")-(" + (int) (sx + sw) + ","
                + (int) (sy + sh) + ") ==");
        for (int i = 0; i < OverlayGeometry.COUNT; i++) {
            if (g.isPresent(i)) {
                System.out.printf("  %-12s %s%n", NAMES[i], g.rect(i));
            }
        }
        float right = sx + sw;
        float bottom = sy + sh;
        // Every element inside the surface.
        for (int i = 0; i < OverlayGeometry.COUNT; i++) {
            if (!g.isPresent(i)) {
                continue;
            }
            OverlayGeometry.Rect r = g.rect(i);
            assertTrue(label + ": " + NAMES[i] + " inside surface " + r,
                    r.left >= sx - 0.5f && r.top >= sy - 0.5f
                            && r.right <= right + 0.5f
                            && r.bottom <= bottom + 0.5f
                            && r.width() > 0 && r.height() > 0);
        }
        // No overlaps between controls (TITLE is a text strip that may
        // sit between icons but must not cover them either).
        for (int i = 0; i < OverlayGeometry.COUNT; i++) {
            for (int j = i + 1; j < OverlayGeometry.COUNT; j++) {
                if (!g.isPresent(i) || !g.isPresent(j)) {
                    continue;
                }
                assertTrue(label + ": " + NAMES[i] + " overlaps "
                                + NAMES[j] + " " + g.rect(i) + " vs "
                                + g.rect(j),
                        !g.rect(i).intersects(g.rect(j)));
            }
        }
        // Top row on the top edge, settings at the top-right corner.
        assertTrue(label + ": collapse near top edge",
                g.rect(OverlayGeometry.COLLAPSE).top - sy <= 16f);
        assertTrue(label + ": settings near top-right corner",
                g.rect(OverlayGeometry.SETTINGS).top - sy <= 16f
                        && right - g.rect(OverlayGeometry.SETTINGS).right
                        <= 30f);
        // Seek bar on the absolute bottom edge, full width.
        OverlayGeometry.Rect seek = g.rect(OverlayGeometry.SEEK);
        assertTrue(label + ": seek on bottom edge " + seek,
                Math.abs(seek.bottom - bottom) < 0.5f
                        && seek.left <= sx + 0.5f
                        && seek.right >= right - 0.5f
                        && seek.height() >= 18f);
        // Pills directly above the seek bar, in the bottom corners.
        assertTrue(label + ": time pill above seek, bottom-left",
                Math.abs(g.rect(OverlayGeometry.TIME_PILL).bottom
                        - seek.top) <= 4f
                        && g.rect(OverlayGeometry.TIME_PILL).left - sx
                        <= 30f);
        assertTrue(label + ": quality pill above seek, bottom-right",
                Math.abs(g.rect(OverlayGeometry.QUALITY_PILL).bottom
                        - seek.top) <= 4f
                        && right - g.rect(OverlayGeometry.QUALITY_PILL).right
                        <= (tv ? 30f : 60f));
        // Centre cluster vertically centred in the free band and
        // clear of the pills (the floating-pills bug).
        assertTrue(label + ": play clear of pills",
                g.rect(OverlayGeometry.PLAY).bottom
                        <= g.rect(OverlayGeometry.TIME_PILL).top + 0.5f);
        assertTrue(label + ": previous/next clear of pills",
                g.rect(OverlayGeometry.PREVIOUS).bottom
                        <= g.rect(OverlayGeometry.TIME_PILL).top + 0.5f
                        && g.rect(OverlayGeometry.NEXT).bottom
                        <= g.rect(OverlayGeometry.QUALITY_PILL).top + 0.5f);
        assertTrue(label + ": centre cluster below top row",
                g.rect(OverlayGeometry.PLAY).top
                        >= g.rect(OverlayGeometry.COLLAPSE).bottom - 0.5f);
        // Play is horizontally centred.
        assertTrue(label + ": play centred",
                Math.abs(g.rect(OverlayGeometry.PLAY).centerX()
                        - (sx + sw / 2f)) < 1f);
    }


    /** Glyph rects (drawn size) must never overlap, any mode. */
    private static void glyphChecks() {
        float[][] cases = {
                {360, 202, 0, 0}, {360, 151, 0, 0}, {320, 134, 0, 0},
                {412, 232, 0, 0}, {740, 360, 0, 1}, {640, 320, 0, 1},
                {800, 335, 0, 1}, {960, 540, 1, 1}, {1280, 720, 1, 1}};
        int[] icons = {OverlayGeometry.COLLAPSE, OverlayGeometry.PIP,
                OverlayGeometry.CAST, OverlayGeometry.SLEEP,
                OverlayGeometry.SETTINGS, OverlayGeometry.PREVIOUS,
                OverlayGeometry.PLAY, OverlayGeometry.NEXT,
                OverlayGeometry.FULLSCREEN};
        for (float[] c : cases) {
            boolean tv = c[2] == 1;
            boolean wide = c[3] == 1;
            OverlayGeometry g = OverlayGeometry.compute(
                    0, 0, c[0], c[1], tv, wide, 62f, 30f);
            String label = "glyph " + (int) c[0] + "x" + (int) c[1]
                    + (tv ? " tv" : wide ? " wide" : "");
            assertTrue(label + ": top glyph <=28dp",
                    g.topGlyphSize <= 28f);
            assertTrue(label + ": side glyph <=32dp",
                    g.sideGlyphSize <= 32f);
            assertTrue(label + ": play glyph <=32dp",
                    g.playGlyphSize <= 32f);
            for (int i : icons) {
                if (!g.isPresent(i)) continue;
                OverlayGeometry.Rect gr = g.glyphRect(i);
                assertTrue(label + ": " + NAMES[i] + " glyph inside",
                        gr.left >= -0.5f && gr.top >= -0.5f
                                && gr.right <= c[0] + 0.5f
                                && gr.bottom <= c[1] + 0.5f);
                for (int j : icons) {
                    if (j <= i || !g.isPresent(j)) continue;
                    assertTrue(label + ": glyph " + NAMES[i]
                                    + " overlaps " + NAMES[j],
                            !gr.intersects(g.glyphRect(j)));
                }
            }
        }
    }

    private static void hitTests() {
        OverlayGeometry g = OverlayGeometry.compute(
                0, 0, 360, 151, false, false, 62f, 30f);
        assertTrue("hit settings",
                g.hitTest(g.rect(OverlayGeometry.SETTINGS).centerX(),
                        g.rect(OverlayGeometry.SETTINGS).centerY())
                        == OverlayGeometry.SETTINGS);
        assertTrue("hit play",
                g.hitTest(180, g.rect(OverlayGeometry.PLAY).centerY())
                        == OverlayGeometry.PLAY);
        assertTrue("hit seek strip",
                g.hitTest(180, 150) == OverlayGeometry.SEEK);
        assertTrue("hit quality pill",
                g.hitTest(g.rect(OverlayGeometry.QUALITY_PILL).centerX(),
                        g.rect(OverlayGeometry.QUALITY_PILL).centerY())
                        == OverlayGeometry.QUALITY_PILL);
        assertTrue("time pill is display-only",
                g.hitTest(g.rect(OverlayGeometry.TIME_PILL).centerX(),
                        g.rect(OverlayGeometry.TIME_PILL).centerY()) == -1);
        assertTrue("empty corner misses", g.hitTest(180, 8) == -1);
    }

    private static void focusMoves() {
        OverlayGeometry g = OverlayGeometry.compute(
                0, 0, 960, 540, true, true, 70f, 34f);
        assertTrue("tv down from play reaches quality/seek zone",
                g.moveFocus(OverlayGeometry.PLAY, 0, 1)
                        == OverlayGeometry.QUALITY_PILL
                        || g.moveFocus(OverlayGeometry.PLAY, 0, 1)
                        == OverlayGeometry.SEEK);
        assertTrue("tv left from play is previous",
                g.moveFocus(OverlayGeometry.PLAY, -1, 0)
                        == OverlayGeometry.PREVIOUS);
        assertTrue("tv right from play is next",
                g.moveFocus(OverlayGeometry.PLAY, 1, 0)
                        == OverlayGeometry.NEXT);
        assertTrue("tv up from play reaches top row",
                g.moveFocus(OverlayGeometry.PLAY, 0, -1)
                        == OverlayGeometry.SLEEP
                        || g.moveFocus(OverlayGeometry.PLAY, 0, -1)
                        == OverlayGeometry.CAST
                        || g.moveFocus(OverlayGeometry.PLAY, 0, -1)
                        == OverlayGeometry.SETTINGS);
        assertTrue("tv up from seek leaves seek",
                g.moveFocus(OverlayGeometry.SEEK, 0, -1)
                        != OverlayGeometry.SEEK);
    }

    private static void assertTrue(String label, boolean condition) {
        if (!condition) {
            failures++;
            System.out.println("  FAIL: " + label);
        }
    }
}
