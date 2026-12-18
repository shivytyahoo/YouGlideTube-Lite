package io.github.shivytyahoo.youglidetube.lite.ui;

/**
 * Pure geometry for the player overlay: every control rectangle is
 * computed here, in dp, from the actual video surface rectangle.
 *
 * Why this exists: the old overlay was a nest of LinearLayouts inside
 * a FrameLayout whose size was set from a separate code path
 * (layoutOverlayToSurface). On device the two disagreed silently -
 * the overlay box ended up shorter than the picture and centred in
 * the frame, so the top row sat in the black letterbox (invisible),
 * the bottom pills floated at mid-height over Previous/Next, and the
 * seek bar sat below the picture where nobody could see or drag it.
 * The dp numbers audited on paper were the numbers the layout was
 * *asked* for, never the numbers it produced.
 *
 * Now there is no layout at all: PlayerOverlayView draws every
 * element itself at the rectangles computed here and hit-tests
 * touches against the same rectangles. This class has no Android
 * imports so tests/OverlayGeometryTest.java can verify it on a plain
 * JVM: every element inside the surface, no overlaps, top row on the
 * top edge, seek bar on the bottom edge.
 */
public final class OverlayGeometry {

    // Element ids.
    public static final int COLLAPSE = 0;
    public static final int TITLE = 1;
    public static final int PIP = 2;
    public static final int CAST = 3;
    public static final int SLEEP = 4;
    public static final int SETTINGS = 5;
    public static final int PREVIOUS = 6;
    public static final int PLAY = 7;
    public static final int NEXT = 8;
    public static final int TIME_PILL = 9;
    public static final int QUALITY_PILL = 10;
    public static final int FULLSCREEN = 11;
    public static final int SEEK = 12;
    public static final int RESIZE = 13;
    public static final int COUNT = 14;

    /** Axis-aligned rectangle in dp. */
    public static final class Rect {
        public float left;
        public float top;
        public float right;
        public float bottom;

        public Rect() {
        }

        public Rect(float left, float top, float right, float bottom) {
            set(left, top, right, bottom);
        }

        public void set(float l, float t, float r, float b) {
            left = l;
            top = t;
            right = r;
            bottom = b;
        }

        public float width() {
            return right - left;
        }

        public float height() {
            return bottom - top;
        }

        public float centerX() {
            return (left + right) / 2f;
        }

        public float centerY() {
            return (top + bottom) / 2f;
        }

        public boolean contains(float x, float y) {
            return x >= left && x <= right && y >= top && y <= bottom;
        }

        public boolean intersects(Rect other) {
            return left < other.right && right > other.left
                    && top < other.bottom && bottom > other.top;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.US,
                    "(%.0f,%.0f)-(%.0f,%.0f)", left, top, right, bottom);
        }
    }

    private final Rect[] rects = new Rect[COUNT];
    private final boolean[] present = new boolean[COUNT];

    // Layout facts the view needs for drawing (dp).
    public float padX;
    public float seekTrackInset;
    public float seekTrackY;
    public float seekTrackHeight;
    public float thumbRadius;
    public float topGlyphSize;
    public float sideGlyphSize;
    public float playGlyphSize;
    public float pillTextSize;
    public float titleTextSize;
    public float fsGlyphSize;

    private OverlayGeometry() {
        for (int i = 0; i < COUNT; i++) {
            rects[i] = new Rect();
        }
    }

    public Rect rect(int id) {
        return rects[id];
    }

    public boolean isPresent(int id) {
        return present[id];
    }

    /**
     * Compute every control rectangle for a video surface.
     *
     * @param sx surface left in dp (within the overlay view)
     * @param sy surface top in dp
     * @param sw surface width in dp
     * @param sh surface height in dp
     * @param tv television form factor (overscan padding, big targets)
     * @param wide fullscreen landscape (title + PiP/Cast/Sleep row)
     * @param timeTextWidth measured width of the time pill text, dp
     * @param qualityTextWidth measured width of the quality text, dp
     */
    public static OverlayGeometry compute(float sx, float sy, float sw,
                                          float sh, boolean tv,
                                          boolean wide,
                                          float timeTextWidth,
                                          float qualityTextWidth) {
        OverlayGeometry g = new OverlayGeometry();
        float right = sx + sw;
        float bottom = sy + sh;
        boolean tiny = !tv && !wide && sh < 175f;

        g.padX = tv ? 28f : 10f;
        // Targets are touch areas; glyphs drawn inside them are
        // 24dp (28dp TV) - see topGlyphSize below. The 0.2.5 bug
        // was the view passing full glyph size where the glyph
        // painter expects half-size, doubling every icon.
        float topSize = tv ? 48f : 40f;
        float topPad = tv ? 14f : 4f;
        float seekHeight = tv ? 24f : tiny ? 18f : 20f;
        float pillHeight = tv ? 32f : 28f;
        float bottomRowHeight = 36f;
        float fsSize = 36f;
        float big = tv ? 64f : wide ? 64f : 56f;
        float side = tv ? 48f : wide ? 44f : 40f;
        float gap = tv ? 48f : wide ? 40f : 32f;
        g.pillTextSize = tv ? 14f : tiny ? 11f : 12f;
        g.titleTextSize = tv ? 18f : 15f;
        g.seekTrackHeight = tv ? 5f : 4f;
        g.thumbRadius = tv ? 8f : 6f;
        g.seekTrackInset = g.padX;

        // ---- top row, anchored to the surface top edge ----
        float topY = sy + topPad;
        float topBottom = topY + topSize;
        g.set(COLLAPSE, sx + g.padX, topY,
                sx + g.padX + topSize, topBottom);
        // Right-hand icons, laid out right to left: Settings last.
        int[] rightIcons;
        if (tv) {
            rightIcons = new int[]{CAST, RESIZE, SLEEP, SETTINGS};
        } else if (wide) {
            rightIcons = new int[]{PIP, CAST, RESIZE, SLEEP, SETTINGS};
        } else {
            rightIcons = new int[]{RESIZE, SETTINGS};
        }
        float cursor = right - g.padX;
        for (int i = rightIcons.length - 1; i >= 0; i--) {
            g.set(rightIcons[i], cursor - topSize, topY, cursor, topBottom);
            cursor -= topSize + 8f;
        }
        float rightIconsLeft = cursor + 4f;
        if (wide || tv) {
            float titleLeft = sx + g.padX + topSize + 4f;
            float titleRight = Math.max(titleLeft, rightIconsLeft - 8f);
            g.set(TITLE, titleLeft, topY, titleRight, topBottom);
        }
        g.topGlyphSize = tv ? 28f : 24f;

        // ---- bottom zone: pills row above the seek bar ----
        float seekTop = bottom - seekHeight;
        g.set(SEEK, sx, seekTop, right, bottom);
        g.seekTrackY = seekTop + seekHeight / 2f;
        float pillTop = seekTop - bottomRowHeight;
        float pillCenterY = pillTop + bottomRowHeight / 2f;
        // Fullscreen circle at the bottom-right corner (phone only).
        float qualityRight = right - g.padX;
        g.fsGlyphSize = 18f;
        if (!tv) {
            float fsTop = pillCenterY - fsSize / 2f;
            g.set(FULLSCREEN, right - g.padX - fsSize, fsTop,
                    right - g.padX, fsTop + fsSize);
            qualityRight = right - g.padX - fsSize - 8f;
        }
        float qualityWidth = Math.min(qualityTextWidth + 20f, sw * 0.32f);
        float qualityPillHeight = pillHeight;
        g.set(QUALITY_PILL, qualityRight - qualityWidth,
                pillCenterY - qualityPillHeight / 2f, qualityRight,
                pillCenterY + qualityPillHeight / 2f);
        float timeWidth = Math.min(timeTextWidth + 20f, sw * 0.42f);
        g.set(TIME_PILL, sx + g.padX,
                pillCenterY - qualityPillHeight / 2f,
                sx + g.padX + timeWidth,
                pillCenterY + qualityPillHeight / 2f);

        // ---- centre cluster, in the space between the two zones ----
        // Sizes shrink to the available band so the cluster can never
        // overlap the top row or the pills, whatever the aspect ratio.
        float bandTop = topBottom;
        float bandBottom = pillTop;
        float bandHeight = Math.max(0f, bandBottom - bandTop);
        big = Math.min(big, bandHeight);
        side = Math.min(side, bandHeight);
        float clusterWidth = side * 2f + big + gap * 2f;
        float maxCluster = sw - g.padX * 2f;
        if (clusterWidth > maxCluster && gap > 8f) {
            gap = Math.max(8f, (maxCluster - side * 2f - big) / 2f);
            clusterWidth = side * 2f + big + gap * 2f;
        }
        // Keep the cluster clear of the pills horizontally too: on a
        // narrow surface the time/quality pills live below the band,
        // so vertical separation already guarantees no overlap.
        float cy = bandTop + bandHeight / 2f;
        float cx = sx + sw / 2f;
        float playLeft = cx - big / 2f;
        g.set(PLAY, playLeft, cy - big / 2f, playLeft + big, cy + big / 2f);
        g.set(PREVIOUS, playLeft - gap - side, cy - side / 2f,
                playLeft - gap, cy + side / 2f);
        g.set(NEXT, playLeft + big + gap, cy - side / 2f,
                playLeft + big + gap + side, cy + side / 2f);
        g.playGlyphSize = Math.min(tv || wide ? 32f : 28f, big * 0.55f);
        g.sideGlyphSize = Math.min(tv ? 32f : 28f, side * 0.72f);
        return g;
    }

    private void set(int id, float l, float t, float r, float b) {
        rects[id].set(l, t, r, b);
        present[id] = true;
    }

    /** Drawn glyph rectangle for an element (centred, glyph size). */
    public Rect glyphRect(int id) {
        Rect r = rects[id];
        float size;
        switch (id) {
            case COLLAPSE:
            case PIP:
            case CAST:
            case RESIZE:
            case SLEEP:
            case SETTINGS:
                size = topGlyphSize;
                break;
            case PREVIOUS:
            case NEXT:
                size = sideGlyphSize;
                break;
            case PLAY:
                size = playGlyphSize;
                break;
            case FULLSCREEN:
                size = fsGlyphSize;
                break;
            default:
                return new Rect(r.left, r.top, r.right, r.bottom);
        }
        return new Rect(r.centerX() - size / 2f, r.centerY() - size / 2f,
                r.centerX() + size / 2f, r.centerY() + size / 2f);
    }

    /**
     * Hit test in dp coordinates. Seek wins its full-width strip;
     * otherwise the smallest containing control wins. TITLE and the
     * time pill are display-only and never hit.
     *
     * @return element id, or -1 for no control
     */
    public int hitTest(float x, float y) {
        if (present[SEEK] && rects[SEEK].contains(x, y)) {
            return SEEK;
        }
        int best = -1;
        float bestArea = Float.MAX_VALUE;
        for (int i = 0; i < COUNT; i++) {
            if (!present[i] || i == TITLE || i == TIME_PILL || i == SEEK) {
                continue;
            }
            Rect r = rects[i];
            if (r.contains(x, y)) {
                float area = r.width() * r.height();
                if (area < bestArea) {
                    bestArea = area;
                    best = i;
                }
            }
        }
        return best;
    }

    /** Focusable elements in reading order (TV D-pad). */
    public int[] focusOrder() {
        int[] all = {COLLAPSE, PIP, CAST, RESIZE, SLEEP, SETTINGS,
                PREVIOUS, PLAY, NEXT, QUALITY_PILL, FULLSCREEN, SEEK};
        int n = 0;
        for (int id : all) {
            if (present[id]) {
                n++;
            }
        }
        int[] out = new int[n];
        int i = 0;
        for (int id : all) {
            if (present[id]) {
                out[i++] = id;
            }
        }
        return out;
    }

    /**
     * Spatial D-pad navigation: nearest focusable centre in the given
     * direction (dx, dy one of the four unit vectors). Returns the
     * current id when nothing lies that way.
     */
    public int moveFocus(int current, int dx, int dy) {
        if (!present[current]) {
            return PLAY;
        }
        Rect from = rects[current];
        int best = current;
        float bestScore = Float.MAX_VALUE;
        for (int id : focusOrder()) {
            if (id == current) {
                continue;
            }
            Rect r = rects[id];
            float ddx = r.centerX() - from.centerX();
            float ddy = r.centerY() - from.centerY();
            float along = ddx * dx + ddy * dy;
            if (along <= 1f) {
                continue;
            }
            float across = Math.abs(ddx * dy - ddy * dx);
            float score = along + across * 2.5f;
            if (score < bestScore) {
                bestScore = score;
                best = id;
            }
        }
        return best;
    }
}
