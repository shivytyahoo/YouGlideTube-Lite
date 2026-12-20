package io.github.shivytyahoo.youglidetube.lite.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/**
 * The player overlay as ONE custom View that draws everything itself.
 *
 * The previous overlay was a nest of LinearLayouts inside a
 * FrameLayout whose size was set from a separate code path. On device
 * the two silently disagreed for four releases in a row: the overlay
 * box was shorter than the picture and centred in the frame, so the
 * top row (collapse + Settings gear) sat in the black letterbox, the
 * time/quality pills floated at mid-height over Previous/Next, and
 * the seek bar sat below the picture, invisible and undraggable.
 * Every "fix" audited the dp numbers the layout was asked for; the
 * layout never produced them.
 *
 * This view has no children and no layout. It covers the player
 * frame, is told the exact video surface rectangle, computes every
 * control rectangle with {@link OverlayGeometry} (pure, JVM-tested),
 * draws top row / centre cluster / pills / seek bar at those
 * rectangles, and hit-tests touches against the same rectangles.
 * What is drawn is what is touched; neither can drift.
 *
 * Touch routing: a press that lands on a control or the seek strip
 * is handled here; every other touch stream is handed untouched to
 * the gesture listener (pinch zoom, double-tap seek, volume /
 * brightness swipe, long-press 2x), decided once on ACTION_DOWN so a
 * stream is never split between the two.
 *
 * TV: the view is focusable, D-pad moves a drawn focus ring between
 * controls (spatial, via OverlayGeometry.moveFocus), centre
 * activates, left/right on the focused seek bar steps the video.
 */
public final class PlayerOverlayView extends View {

    /** Callbacks into WatchActivity. */
    public interface Listener {
        void onCollapse();

        void onPip();

        void onCast();

        void onResize();

        void onSleep();

        void onSettings();

        void onPrevious();

        void onPlayPause();

        void onNext();

        void onQuality();

        void onFullscreenToggle();

        /** Scrub began (finger down on the seek strip). */
        void onScrubStart();

        /** Live seek while scrubbing / tap-to-seek, fraction 0..1. */
        void onSeekFraction(float fraction);

        /** Scrub ended. */
        void onScrubEnd();

        /** TV seek-bar step: -1 back, +1 forward. */
        void onSeekStep(int direction);

        /** Any control interaction: keep controls up, restart timer. */
        void onInteraction();
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    private Listener listener;
    private View.OnTouchListener gestureListener;

    // Surface rectangle in px, within this view.
    private float surfaceLeft;
    private float surfaceTop;
    private float surfaceWidth;
    private float surfaceHeight;
    private boolean surfaceSet;

    private boolean tv;
    private boolean wide;
    private boolean fullscreen;
    private boolean playing;
    private String title = "";
    private String timeText = "0:00 / 0:00";
    private String qualityLabel = "Auto";
    private float progress;
    private float buffered;
    private boolean scrubbing;
    private float scrubFraction;

    private OverlayGeometry geometry;
    private int pressedId = -1;
    private int focusId = OverlayGeometry.PLAY;
    private boolean touchOnControl;
    private boolean touchOnSeek;

    public PlayerOverlayView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        setFocusable(true);
        setFocusableInTouchMode(false);
        setContentDescription("Video player controls");
        glyphPaint.setColor(Color.WHITE);
        glyphPaint.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
        textPaint.setColor(Color.WHITE);
        textPaint.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** Gesture fallback for touches that miss every control. */
    public void setGestureListener(View.OnTouchListener listener) {
        gestureListener = listener;
    }

    public void setMode(boolean tv, boolean wide, boolean fullscreen) {
        this.tv = tv;
        this.wide = wide;
        this.fullscreen = fullscreen;
        geometry = null;
        invalidate();
    }

    /** Exact video surface rectangle (px) inside this view. */
    public void setSurfaceRect(float left, float top, float width,
                               float height) {
        if (surfaceSet && left == surfaceLeft && top == surfaceTop
                && width == surfaceWidth && height == surfaceHeight) {
            return;
        }
        surfaceLeft = left;
        surfaceTop = top;
        surfaceWidth = width;
        surfaceHeight = height;
        surfaceSet = width > 0 && height > 0;
        geometry = null;
        invalidate();
    }

    public void setPlaying(boolean playing) {
        if (this.playing != playing) {
            this.playing = playing;
            invalidate();
        }
    }

    public void setTitle(String title) {
        this.title = title == null ? "" : title;
        invalidate();
    }

    public void setTimeText(String timeText) {
        if (!timeText.equals(this.timeText)) {
            this.timeText = timeText;
            geometry = null; // pill width follows the text
            invalidate();
        }
    }

    public void setQualityLabel(String label) {
        if (!label.equals(qualityLabel)) {
            qualityLabel = label;
            geometry = null;
            invalidate();
        }
    }

    public String qualityLabel() {
        return qualityLabel;
    }

    /** Playback progress + buffered fraction, 0..1. */
    public void setProgress(float progress, float buffered) {
        this.progress = clamp01(progress);
        this.buffered = clamp01(buffered);
        invalidate();
    }

    public boolean isScrubbing() {
        return scrubbing;
    }

    /** Move the TV focus ring to Play and take view focus. */
    public void focusPlay() {
        focusId = OverlayGeometry.PLAY;
        requestFocus();
        invalidate();
    }

    public void focusQuality() {
        focusId = OverlayGeometry.QUALITY_PILL;
        requestFocus();
        invalidate();
    }

    /** Take view focus back without moving the drawn ring. */
    public void grabFocus() {
        requestFocus();
        invalidate();
    }

    /** True when the drawn ring is on Play (centre cluster). */
    public boolean isPlayFocused() {
        return focusId == OverlayGeometry.PLAY;
    }

    /** True when the drawn ring is on the seek bar. */
    public boolean isSeekFocused() {
        return focusId == OverlayGeometry.SEEK;
    }

    /** Current ring position (state, independent of view focus). */
    public int focusId() {
        return focusId;
    }

    /** True when the ring is on the top row of controls. */
    public boolean isTopRowFocused() {
        return focusId == OverlayGeometry.COLLAPSE
                || focusId == OverlayGeometry.PIP
                || focusId == OverlayGeometry.CAST
                || focusId == OverlayGeometry.RESIZE
                || focusId == OverlayGeometry.SLEEP
                || focusId == OverlayGeometry.SETTINGS;
    }

    /**
     * Move the ring one step, clamped at every edge. The ring is
     * state owned here; WatchActivity routes D-pad keys itself so a
     * lost view focus can never make the remote go dead.
     */
    public void moveRing(int dx, int dy) {
        OverlayGeometry g = geometry();
        if (g != null) {
            focusId = g.moveFocus(focusId, dx, dy);
        }
        requestFocus();
        invalidate();
    }

    /** Activate the control under the ring (TV centre key). */
    public void activateFocused() {
        if (focusId == OverlayGeometry.SEEK) {
            if (listener != null) {
                listener.onInteraction();
                listener.onPlayPause();
            }
            return;
        }
        activate(focusId);
    }

    private float dp(float value) {
        return value * density;
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    /**
     * Current geometry in dp, recomputed when the surface, mode or
     * pill text changes. Before the surface is known (first frames)
     * the whole view is treated as the surface so controls are never
     * missing.
     */
    private OverlayGeometry geometry() {
        if (geometry != null) {
            return geometry;
        }
        float sx;
        float sy;
        float sw;
        float sh;
        if (surfaceSet) {
            sx = surfaceLeft / density;
            sy = surfaceTop / density;
            sw = surfaceWidth / density;
            sh = surfaceHeight / density;
        } else {
            sx = 0;
            sy = 0;
            sw = getWidth() / density;
            sh = getHeight() / density;
        }
        if (sw <= 0 || sh <= 0) {
            return null;
        }
        textPaint.setTextSize(dp(tv ? 14 : sh < 175 && !wide ? 11 : 12));
        float timeWidth = textPaint.measureText(timeText) / density;
        float qualityWidth = textPaint.measureText(qualityLabel) / density;
        geometry = OverlayGeometry.compute(sx, sy, sw, sh, tv, wide,
                timeWidth, qualityWidth);
        return geometry;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        geometry = null;
    }

    // -------------------------------------------------------------- draw

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        OverlayGeometry g = geometry();
        if (g == null) {
            return;
        }
        float sx = surfaceSet ? surfaceLeft : 0;
        float sy = surfaceSet ? surfaceTop : 0;
        float sw = surfaceSet ? surfaceWidth : getWidth();
        float sh = surfaceSet ? surfaceHeight : getHeight();

        // Dim + scrims over the picture only.
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(0x1A000000);
        canvas.drawRect(sx, sy, sx + sw, sy + sh, paint);
        float scrimHeight = Math.min(sh * 0.32f, dp(tv ? 110 : 72));
        paint.setShader(new LinearGradient(0, sy, 0, sy + scrimHeight,
                0x99000000, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(sx, sy, sx + sw, sy + scrimHeight, paint);
        paint.setShader(new LinearGradient(0, sy + sh - scrimHeight, 0,
                sy + sh, 0x00000000, 0x99000000, Shader.TileMode.CLAMP));
        canvas.drawRect(sx, sy + sh - scrimHeight, sx + sw, sy + sh, paint);
        paint.setShader(null);

        // Top row.
        drawIcon(canvas, g, OverlayGeometry.COLLAPSE,
                IconButton.CHEVRON_DOWN, g.topGlyphSize);
        if (g.isPresent(OverlayGeometry.TITLE) && !title.isEmpty()) {
            OverlayGeometry.Rect r = g.rect(OverlayGeometry.TITLE);
            textPaint.setTextSize(dp(g.titleTextSize));
            textPaint.setFakeBoldText(true);
            textPaint.setTextAlign(Paint.Align.LEFT);
            String shown = ellipsize(title, dp(r.width()));
            canvas.drawText(shown, dp(r.left),
                    dp(r.centerY()) - (textPaint.descent()
                            + textPaint.ascent()) / 2f, textPaint);
            textPaint.setFakeBoldText(false);
        }
        drawIcon(canvas, g, OverlayGeometry.PIP, IconButton.PIP,
                g.topGlyphSize);
        drawIcon(canvas, g, OverlayGeometry.CAST, IconButton.CAST,
                g.topGlyphSize);
        drawIcon(canvas, g, OverlayGeometry.RESIZE, IconButton.RESIZE,
                g.topGlyphSize);
        drawIcon(canvas, g, OverlayGeometry.SLEEP, IconButton.SLEEP,
                g.topGlyphSize);
        drawIcon(canvas, g, OverlayGeometry.SETTINGS, IconButton.SETTINGS,
                g.topGlyphSize);

        // Centre cluster: Previous | Play in translucent circle | Next.
        drawIcon(canvas, g, OverlayGeometry.PREVIOUS, IconButton.PREVIOUS,
                g.sideGlyphSize);
        OverlayGeometry.Rect play = g.rect(OverlayGeometry.PLAY);
        paint.setColor(pressedId == OverlayGeometry.PLAY
                ? Ui.ACCENT : 0x8C000000);
        canvas.drawCircle(dp(play.centerX()), dp(play.centerY()),
                dp(play.width()) / 2f, paint);
        glyphPaint.setColor(Color.WHITE);
        IconButton.drawGlyph(canvas,
                playing ? IconButton.PAUSE : IconButton.PLAY,
                dp(play.centerX()), dp(play.centerY()),
                dp(g.playGlyphSize) / 2f, glyphPaint, textPaint);
        drawIcon(canvas, g, OverlayGeometry.NEXT, IconButton.NEXT,
                g.sideGlyphSize);

        // Bottom pills + fullscreen circle.
        drawPill(canvas, g, OverlayGeometry.TIME_PILL, timeText, false);
        drawPill(canvas, g, OverlayGeometry.QUALITY_PILL, qualityLabel, true);
        if (g.isPresent(OverlayGeometry.FULLSCREEN)) {
            OverlayGeometry.Rect fs = g.rect(OverlayGeometry.FULLSCREEN);
            paint.setColor(pressedId == OverlayGeometry.FULLSCREEN
                    ? Ui.ACCENT : 0x8C000000);
            canvas.drawCircle(dp(fs.centerX()), dp(fs.centerY()),
                    dp(fs.width()) / 2f, paint);
            glyphPaint.setColor(Color.WHITE);
            IconButton.drawGlyph(canvas,
                    fullscreen ? IconButton.EXIT_FULLSCREEN
                            : IconButton.FULLSCREEN,
                    dp(fs.centerX()), dp(fs.centerY()),
                    dp(g.fsGlyphSize) / 2f, glyphPaint, textPaint);
        }

        drawSeekBar(canvas, g);
        drawFocusRing(canvas, g);
    }

    private void drawIcon(Canvas canvas, OverlayGeometry g, int id,
                          int icon, float glyphSizeDp) {
        if (!g.isPresent(id)) {
            return;
        }
        OverlayGeometry.Rect r = g.rect(id);
        if (pressedId == id) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.ACCENT);
            canvas.drawCircle(dp(r.centerX()), dp(r.centerY()),
                    dp(Math.min(r.width(), r.height())) / 2f, paint);
        }
        glyphPaint.setColor(Color.WHITE);
        IconButton.drawGlyph(canvas, icon, dp(r.centerX()),
                dp(r.centerY()), dp(glyphSizeDp) / 2f, glyphPaint, textPaint);
    }

    private void drawPill(Canvas canvas, OverlayGeometry g, int id,
                          String text, boolean bold) {
        if (!g.isPresent(id)) {
            return;
        }
        OverlayGeometry.Rect r = g.rect(id);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(pressedId == id ? Ui.ACCENT : 0x80000000);
        float radius = dp(r.height()) / 2f;
        canvas.drawRoundRect(dp(r.left), dp(r.top), dp(r.right),
                dp(r.bottom), radius, radius, paint);
        textPaint.setTextSize(dp(g.pillTextSize));
        textPaint.setFakeBoldText(bold);
        textPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(text, dp(r.centerX()),
                dp(r.centerY()) - (textPaint.descent()
                        + textPaint.ascent()) / 2f, textPaint);
        textPaint.setFakeBoldText(false);
    }

    /**
     * The seek bar: bright track on the surface's absolute bottom
     * edge, buffered portion lighter, played portion accent, white
     * thumb. Drawn in every mode whenever the overlay is up.
     */
    private void drawSeekBar(Canvas canvas, OverlayGeometry g) {
        OverlayGeometry.Rect seek = g.rect(OverlayGeometry.SEEK);
        float trackLeft = dp(seek.left + g.seekTrackInset);
        float trackRight = dp(seek.right - g.seekTrackInset);
        float trackY = dp(g.seekTrackY);
        float half = dp(g.seekTrackHeight) / 2f;
        float shown = scrubbing ? scrubFraction : progress;
        paint.setStyle(Paint.Style.FILL);
        // Unplayed track: clearly visible on any frame.
        paint.setColor(0x8CFFFFFF);
        canvas.drawRoundRect(trackLeft, trackY - half, trackRight,
                trackY + half, half, half, paint);
        // Buffered portion.
        float bufferedX = trackLeft
                + (trackRight - trackLeft) * Math.max(buffered, shown);
        paint.setColor(0xD9FFFFFF);
        canvas.drawRoundRect(trackLeft, trackY - half, bufferedX,
                trackY + half, half, half, paint);
        // Played portion + thumb.
        float playedX = trackLeft + (trackRight - trackLeft) * shown;
        paint.setColor(Ui.ACCENT);
        canvas.drawRoundRect(trackLeft, trackY - half, playedX,
                trackY + half, half, half, paint);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(playedX, trackY,
                dp(g.thumbRadius) * (scrubbing ? 1.35f : 1f), paint);
    }

    private void drawFocusRing(Canvas canvas, OverlayGeometry g) {
        if (!tv || !isFocused() || !g.isPresent(focusId)) {
            return;
        }
        OverlayGeometry.Rect r = g.rect(focusId);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(3));
        paint.setColor(Ui.ACCENT);
        if (focusId == OverlayGeometry.SEEK
                || focusId == OverlayGeometry.QUALITY_PILL
                || focusId == OverlayGeometry.TIME_PILL) {
            canvas.drawRoundRect(dp(r.left - 3), dp(r.top - 3),
                    dp(r.right + 3), dp(r.bottom + 3),
                    dp(r.height()) / 2f, dp(r.height()) / 2f, paint);
        } else {
            canvas.drawCircle(dp(r.centerX()), dp(r.centerY()),
                    dp(Math.min(r.width(), r.height())) / 2f + dp(2),
                    paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private String ellipsize(String text, float maxWidthPx) {
        if (textPaint.measureText(text) <= maxWidthPx) {
            return text;
        }
        String ellipsis = "…";
        int end = text.length();
        while (end > 0 && textPaint.measureText(
                text.substring(0, end) + ellipsis) > maxWidthPx) {
            end--;
        }
        return text.substring(0, Math.max(0, end)) + ellipsis;
    }

    // ------------------------------------------------------------- touch

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        OverlayGeometry g = geometry();
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touchOnControl = false;
            touchOnSeek = false;
            pressedId = -1;
            if (g != null && getVisibility() == VISIBLE) {
                int hit = g.hitTest(event.getX() / density,
                        event.getY() / density);
                if (hit == OverlayGeometry.SEEK) {
                    touchOnSeek = true;
                    scrubbing = true;
                    scrubFraction = seekFraction(g, event.getX());
                    if (listener != null) {
                        listener.onInteraction();
                        listener.onScrubStart();
                        listener.onSeekFraction(scrubFraction);
                    }
                    invalidate();
                    return true;
                }
                if (hit >= 0) {
                    touchOnControl = true;
                    pressedId = hit;
                    invalidate();
                    return true;
                }
            }
            // Missed every control: the whole stream belongs to the
            // gesture listener (tap, double-tap, swipe, pinch).
            return gestureListener != null
                    && gestureListener.onTouch(this, event);
        }
        if (touchOnSeek) {
            if (action == MotionEvent.ACTION_MOVE && g != null) {
                scrubFraction = seekFraction(g, event.getX());
                if (listener != null) {
                    listener.onSeekFraction(scrubFraction);
                }
                invalidate();
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                touchOnSeek = false;
                scrubbing = false;
                if (listener != null) {
                    listener.onScrubEnd();
                }
                invalidate();
            }
            return true;
        }
        if (touchOnControl) {
            if (action == MotionEvent.ACTION_UP) {
                int hit = pressedId;
                pressedId = -1;
                touchOnControl = false;
                invalidate();
                if (g != null && hit >= 0
                        && g.hitTest(event.getX() / density,
                        event.getY() / density) == hit) {
                    activate(hit);
                }
            } else if (action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                pressedId = -1;
                touchOnControl = false;
                invalidate();
            }
            return true;
        }
        return gestureListener != null
                && gestureListener.onTouch(this, event);
    }

    private float seekFraction(OverlayGeometry g, float xPx) {
        OverlayGeometry.Rect seek = g.rect(OverlayGeometry.SEEK);
        float trackLeft = dp(seek.left + g.seekTrackInset);
        float trackRight = dp(seek.right - g.seekTrackInset);
        if (trackRight <= trackLeft) {
            return 0f;
        }
        return clamp01((xPx - trackLeft) / (trackRight - trackLeft));
    }

    private void activate(int id) {
        if (listener == null) {
            return;
        }
        listener.onInteraction();
        switch (id) {
            case OverlayGeometry.COLLAPSE:
                listener.onCollapse();
                break;
            case OverlayGeometry.PIP:
                listener.onPip();
                break;
            case OverlayGeometry.CAST:
                listener.onCast();
                break;
            case OverlayGeometry.RESIZE:
                listener.onResize();
                break;
            case OverlayGeometry.SLEEP:
                listener.onSleep();
                break;
            case OverlayGeometry.SETTINGS:
                listener.onSettings();
                break;
            case OverlayGeometry.PREVIOUS:
                listener.onPrevious();
                break;
            case OverlayGeometry.PLAY:
                listener.onPlayPause();
                break;
            case OverlayGeometry.NEXT:
                listener.onNext();
                break;
            case OverlayGeometry.QUALITY_PILL:
                listener.onQuality();
                break;
            case OverlayGeometry.FULLSCREEN:
                listener.onFullscreenToggle();
                break;
            default:
                break;
        }
    }

    // ---------------------------------------------------------------- TV

    /** True when D-pad Down cannot move focus any lower in the overlay. */
    public boolean focusAtBottomEdge() {
        OverlayGeometry g = geometry();
        return g == null || g.moveFocus(focusId, 0, 1) == focusId;
    }

    /** True when D-pad Right cannot move focus any further right. */
    public boolean focusAtRightEdge() {
        OverlayGeometry g = geometry();
        return g != null && focusId != OverlayGeometry.SEEK
                && g.moveFocus(focusId, 1, 0) == focusId;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (!tv) {
            return super.onKeyDown(keyCode, event);
        }
        OverlayGeometry g = geometry();
        if (g == null) {
            return super.onKeyDown(keyCode, event);
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (focusId == OverlayGeometry.SEEK) {
                    if (listener != null) {
                        listener.onInteraction();
                        listener.onSeekStep(-1);
                    }
                } else {
                    int next = g.moveFocus(focusId, -1, 0);
                    if (next == focusId) {
                        // Edge: stay in the overlay. Returning false
                        // let Android focus search park focus on the
                        // full-screen player frame (clickable, so
                        // focusable, with no visible ring), where
                        // every later arrow did nothing.
                        return true;
                    }
                    focusId = next;
                    invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (focusId == OverlayGeometry.SEEK) {
                    if (listener != null) {
                        listener.onInteraction();
                        listener.onSeekStep(1);
                    }
                } else {
                    int next = g.moveFocus(focusId, 1, 0);
                    if (next == focusId) {
                        return true; // edge: stay, see Left above
                    }
                    focusId = next;
                    invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_UP: {
                int next = g.moveFocus(focusId, 0, -1);
                if (next == focusId) {
                    // Top edge: there is no TV top bar to reach, so
                    // stay in the overlay instead of escaping to
                    // the invisible player frame.
                    return true;
                }
                focusId = next;
                invalidate();
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_DOWN: {
                int next = g.moveFocus(focusId, 0, 1);
                if (next == focusId) {
                    // Bottom edge: WatchActivity intercepts Down
                    // here and opens Up Next; never escape.
                    return true;
                }
                focusId = next;
                invalidate();
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (focusId != OverlayGeometry.SEEK) {
                    activate(focusId);
                }
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }
}
