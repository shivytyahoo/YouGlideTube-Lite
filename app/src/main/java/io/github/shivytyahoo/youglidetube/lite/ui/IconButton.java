package io.github.shivytyahoo.youglidetube.lite.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.View;

/**
 * Hand-drawn transparent overlay icon button — no icon library, no solid
 * box. White glyph with a soft shadow so it reads on any video frame;
 * a filled accent circle marks D-pad focus / press on TV.
 */
public final class IconButton extends View {

    public static final int PLAY = 0;
    public static final int PAUSE = 1;
    public static final int REWIND = 2;
    public static final int FORWARD = 3;
    public static final int PREVIOUS = 4;
    public static final int NEXT = 5;
    public static final int QUALITY = 6;
    public static final int SUBTITLES = 7;
    public static final int AUDIO = 8;
    public static final int DOWNLOAD = 9;
    public static final int FULLSCREEN = 10;
    public static final int EXIT_FULLSCREEN = 11;
    public static final int SPEED = 12;
    public static final int DESCRIPTION = 13;
    public static final int UP_NEXT = 14;
    public static final int SHARE = 15;
    public static final int COMMENTS = 16;
    public static final int BACK = 17;
    public static final int HOME = 18;
    public static final int SHORTS = 19;
    public static final int LIBRARY = 20;
    public static final int MUSIC = 21;
    public static final int SETTINGS = 22;
    public static final int SEARCH = 23;
    public static final int SUBSCRIPTIONS = 24;
    public static final int HISTORY = 25;
    public static final int ACCOUNT = 26;
    public static final int INFO = 27;
    public static final int EXPLORE = 28;
    public static final int LIKE = 29;
    public static final int DISLIKE = 30;
    public static final int SAVE = 31;
    public static final int CLIP = 32;
    public static final int PIP = 33;
    public static final int FILTER = 34;
    public static final int PLAYLIST = 35;
    public static final int BELL = 36;
    public static final int PLUS = 37;
    public static final int LOOP = 38;
    public static final int SLEEP = 39;
    public static final int EQUALIZER = 40;
    public static final int TRANSCRIPT = 41;
    public static final int LIVE = 42;
    public static final int CAST = 43;
    public static final int RESIZE = 44;
    public static final int CHAPTERS = 45;
    public static final int QUEUE = 46;
    public static final int CHECK = 47;
    public static final int FOLDER = 48;
    public static final int LOCAL = 49;
    public static final int TRENDING = 50;
    public static final int CLOSE = 51;
    public static final int MORE = 52;
    public static final int SHUFFLE = 53;
    public static final int CHEVRON_DOWN = 54;
    public static final int MORE_VERTICAL = 55;

    private int icon;
    private String label = "";
    private float glyphFraction = 0.52f;
    private int tint = Color.WHITE;
    private boolean navItem;
    private boolean selectedState;
    private boolean circleBackground;
    private boolean activeState;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public IconButton(Context context, int icon, String contentDescription) {
        super(context);
        this.icon = icon;
        setContentDescription(contentDescription);
        setFocusable(true);
        setClickable(true);
        paint.setColor(Color.WHITE);
        paint.setShadowLayer(Ui.dp(context, 3), 0, Ui.dp(context, 1), 0xCC000000);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);
        textPaint.setShadowLayer(Ui.dp(context, 3), 0, Ui.dp(context, 1), 0xCC000000);
    }

    /**
     * Intrinsic size so WRAP_CONTENT can never blow up: a plain View's
     * default measure returns the full AT_MOST spec (the whole parent),
     * which once made these icons fill the video. Exact sizes from the
     * layout still win; wrap_content means a sane 48dp button.
     */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desired = Ui.dp(getContext(), 48);
        setMeasuredDimension(
                resolveSize(desired, widthMeasureSpec),
                resolveSize(desired, heightMeasureSpec));
    }

    public void setIcon(int icon) {
        if (this.icon != icon) {
            this.icon = icon;
            invalidate();
        }
    }

    /** Small caption under the glyph, e.g. the current quality height. */
    public void setLabel(String label) {
        this.label = label == null ? "" : label;
        invalidate();
    }

    /**
     * Glyph size as a fraction of the button radius. Centre-cluster
     * buttons keep the default 0.52; the compact bottom row uses 0.60 so
     * a 40dp target carries a true 24dp glyph, and the labelled quality
     * button uses ~0.74 so its glyph stays ~20dp above the 11sp label.
     */
    public void setGlyphFraction(float fraction) {
        glyphFraction = fraction;
        invalidate();
    }

    /** Glyph/label colour (overlay default white; nav uses muted text). */
    public void setTint(int color) {
        tint = color;
        invalidate();
    }

    /**
     * Navigation item mode: label under glyph, selected = tonal accent
     * pill + accent glyph (filled feel), focus = solid accent pill.
     */
    public void setNavItem(boolean nav) {
        navItem = nav;
        invalidate();
    }

    public void setSelectedState(boolean selected) {
        selectedState = selected;
        invalidate();
    }

    public boolean isSelectedState() {
        return selectedState;
    }

    /** Flat chrome (top bar): no drop shadow on the glyph. */
    public void setFlat(boolean flat) {
        if (flat) {
            paint.clearShadowLayer();
            textPaint.clearShadowLayer();
        }
        invalidate();
    }

    /** Translucent dark circle behind the glyph (Shorts rail). */
    public void setCircleBackground(boolean circle) {
        circleBackground = circle;
        invalidate();
    }

    /** Toggled-on state (liked/subscribed): accent glyph. */
    public void setActiveState(boolean active) {
        activeState = active;
        invalidate();
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction,
                                  android.graphics.Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        invalidate();
    }

    @Override
    public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        boolean tv = Ui.isTv(getContext());
        // Fixed label strip (13dp phone / 14dp TV) so the 11sp/12sp label
        // always sits INSIDE the button, never hanging below the surface.
        float labelSpace = label.isEmpty() ? 0 : Ui.dp(getContext(), tv ? 14 : 13);
        float cy = (h - labelSpace) / 2f;
        float r = Math.min(w, h - labelSpace) / 2f;

        if (navItem && (selectedState || isFocused() || isPressed())) {
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(isFocused() || isPressed() || label.isEmpty()
                    ? Ui.accent(getContext())
                    : (Ui.accent(getContext()) & 0x00FFFFFF) | 0x26000000);
            float pillW = label.isEmpty()
                    ? Math.min(w, h) - Ui.dp(getContext(), 6)
                    : Math.min(w - Ui.dp(getContext(), 12),
                            Ui.dp(getContext(), 52));
            float pillH = label.isEmpty() ? pillW
                    : Math.min(h - labelSpace, Ui.dp(getContext(), 28));
            canvas.drawRoundRect(cx - pillW / 2f, cy - pillH / 2f,
                    cx + pillW / 2f, cy + pillH / 2f,
                    pillH / 2f, pillH / 2f, bg);
        } else if (isFocused() || isPressed()) {
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(Ui.accent(getContext()));
            canvas.drawCircle(cx, cy, Math.max(0, r - Ui.dp(getContext(), 2)), bg);
        } else if (circleBackground) {
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(0x8C000000);
            canvas.drawCircle(cx, cy, Math.max(0, r - Ui.dp(getContext(), 1)), bg);
        }
        int glyphColor = activeState && !isFocused() && !isPressed()
                ? Ui.accent(getContext())
                : navItem && selectedState && label.isEmpty() && !isFocused()
                        ? android.graphics.Color.WHITE
                        : navItem && selectedState && !isFocused()
                ? Ui.accent(getContext()) : (isFocused() || isPressed() ? Color.WHITE : tint);
        paint.setColor(glyphColor);
        textPaint.setColor(navItem && selectedState ? Ui.accent(getContext()) : tint);

        drawGlyph(canvas, icon, cx, cy, r * glyphFraction, paint, textPaint);
        drawLabel(canvas, cx, h, tv);
    }

    /**
     * Shared glyph painter: one consistent hand-drawn icon set on a
     * 24dp grid (s = half-size), rounded strokes, used by overlay
     * buttons, bottom nav, chips and compound button drawables.
     */
    /**
     * Icon metaphors follow the main YouGlideTube Material symbol set
     * (Home, Subscriptions, VideoLibrary, MusicNote, Settings,
     * ThumbUp/Down, Share nodes, Download, Bookmark, Search,
     * Notifications, AccountCircle, Explore compass, History,
     * PlaylistPlay, PictureInPicture, Speed gauge, Bedtime,
     * GraphicEq, Article, Comment, Cast, AspectRatio, QueueMusic,
     * Folder, TrendingUp, Tune sliders, Repeat) - every glyph is
     * redrawn by hand here; no font, library or asset is copied.
     */
    public static void drawGlyph(Canvas canvas, int icon, float cx, float cy,
                                 float s, Paint paint, Paint textPaint) {
    paint.setStyle(Paint.Style.FILL);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);
    switch (icon) {
        case PLAY:
            triangle(canvas, cx - s * 0.55f, cy - s, cx - s * 0.55f, cy + s,
                    cx + s * 0.95f, cy, paint);
            break;
        case PAUSE:
            canvas.drawRect(cx - s * 0.72f, cy - s, cx - s * 0.18f, cy + s, paint);
            canvas.drawRect(cx + s * 0.18f, cy - s, cx + s * 0.72f, cy + s, paint);
            break;
        case REWIND:
            triangle(canvas, cx + s * 0.1f, cy - s * 0.85f, cx + s * 0.1f,
                    cy + s * 0.85f, cx - s * 0.95f, cy, paint);
            triangle(canvas, cx + s * 1.0f, cy - s * 0.85f, cx + s * 1.0f,
                    cy + s * 0.85f, cx - s * 0.05f, cy, paint);
            break;
        case FORWARD:
            triangle(canvas, cx - s * 0.1f, cy - s * 0.85f, cx - s * 0.1f,
                    cy + s * 0.85f, cx + s * 0.95f, cy, paint);
            triangle(canvas, cx - s * 1.0f, cy - s * 0.85f, cx - s * 1.0f,
                    cy + s * 0.85f, cx + s * 0.05f, cy, paint);
            break;
        case PREVIOUS:
            canvas.drawRect(cx - s * 0.95f, cy - s * 0.85f,
                    cx - s * 0.62f, cy + s * 0.85f, paint);
            triangle(canvas, cx + s * 0.85f, cy - s * 0.85f, cx + s * 0.85f,
                    cy + s * 0.85f, cx - s * 0.4f, cy, paint);
            break;
        case NEXT:
            triangle(canvas, cx - s * 0.85f, cy - s * 0.85f, cx - s * 0.85f,
                    cy + s * 0.85f, cx + s * 0.4f, cy, paint);
            canvas.drawRect(cx + s * 0.62f, cy - s * 0.85f,
                    cx + s * 0.95f, cy + s * 0.85f, paint);
            break;
        case QUALITY:
            // Sliders: three lines with knobs.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            float[] rows = {cy - s * 0.62f, cy, cy + s * 0.62f};
            float[] knobs = {cx + s * 0.35f, cx - s * 0.3f, cx + s * 0.1f};
            for (int i = 0; i < 3; i++) {
                canvas.drawLine(cx - s * 0.9f, rows[i], cx + s * 0.9f, rows[i], paint);
            }
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 3; i++) {
                canvas.drawCircle(knobs[i], rows[i], s * 0.3f, paint);
            }
            break;
        case SUBTITLES: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.18f);
            RectF rect = new RectF(cx - s * 1.05f, cy - s * 0.72f,
                    cx + s * 1.05f, cy + s * 0.72f);
            canvas.drawRoundRect(rect, s * 0.25f, s * 0.25f, paint);
            textPaint.setTextSize(s * 0.78f);
            canvas.drawText("CC", cx, cy + s * 0.28f, textPaint);
            break;
        }
        case AUDIO: {
            // Speaker + sound arcs.
            Path speaker = new Path();
            speaker.moveTo(cx - s * 0.95f, cy - s * 0.32f);
            speaker.lineTo(cx - s * 0.45f, cy - s * 0.32f);
            speaker.lineTo(cx + s * 0.05f, cy - s * 0.85f);
            speaker.lineTo(cx + s * 0.05f, cy + s * 0.85f);
            speaker.lineTo(cx - s * 0.45f, cy + s * 0.32f);
            speaker.lineTo(cx - s * 0.95f, cy + s * 0.32f);
            speaker.close();
            canvas.drawPath(speaker, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            RectF arc1 = new RectF(cx - s * 0.15f, cy - s * 0.55f,
                    cx + s * 0.75f, cy + s * 0.55f);
            canvas.drawArc(arc1, -55, 110, false, paint);
            RectF arc2 = new RectF(cx - s * 0.05f, cy - s * 0.9f,
                    cx + s * 1.15f, cy + s * 0.9f);
            canvas.drawArc(arc2, -55, 110, false, paint);
            break;
        }
        case DOWNLOAD: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.18f);
            canvas.drawLine(cx, cy - s * 0.95f, cx, cy + s * 0.35f, paint);
            Path head = new Path();
            head.moveTo(cx - s * 0.55f, cy - s * 0.1f);
            head.lineTo(cx, cy + s * 0.5f);
            head.lineTo(cx + s * 0.55f, cy - s * 0.1f);
            canvas.drawPath(head, paint);
            canvas.drawLine(cx - s * 0.85f, cy + s * 0.9f,
                    cx + s * 0.85f, cy + s * 0.9f, paint);
            break;
        }
        case FULLSCREEN:
        case EXIT_FULLSCREEN: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.18f);
            boolean exit = icon == EXIT_FULLSCREEN;
            float o = s * 0.95f;
            float i = s * 0.38f;
            float a = exit ? i : o;
            float b = exit ? o : i;
            // Four corner brackets.
            corner(canvas, cx - a, cy - a, cx - a, cy - b, cx - b, cy - a, paint);
            corner(canvas, cx + a, cy - a, cx + a, cy - b, cx + b, cy - a, paint);
            corner(canvas, cx - a, cy + a, cx - a, cy + b, cx - b, cy + a, paint);
            corner(canvas, cx + a, cy + a, cx + a, cy + b, cx + b, cy + a, paint);
            break;
        }
        case SPEED: {
            // Gauge: arc + needle.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            RectF gauge = new RectF(cx - s * 0.95f, cy - s * 0.95f,
                    cx + s * 0.95f, cy + s * 0.95f);
            canvas.drawArc(gauge, 150, 240, false, paint);
            canvas.drawLine(cx, cy, cx + s * 0.62f, cy - s * 0.55f, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, s * 0.18f, paint);
            break;
        }
        case DESCRIPTION: {
            // Article: page outline with text lines.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            canvas.drawRoundRect(new RectF(cx - s * 0.75f, cy - s * 0.95f,
                    cx + s * 0.75f, cy + s * 0.95f), s * 0.18f, s * 0.18f, paint);
            canvas.drawLine(cx - s * 0.42f, cy - s * 0.45f,
                    cx + s * 0.42f, cy - s * 0.45f, paint);
            canvas.drawLine(cx - s * 0.42f, cy, cx + s * 0.42f, cy, paint);
            canvas.drawLine(cx - s * 0.42f, cy + s * 0.45f,
                    cx + s * 0.1f, cy + s * 0.45f, paint);
            break;
        }
        case UP_NEXT: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            float[] listRows = {cy - s * 0.65f, cy, cy + s * 0.65f};
            for (float row : listRows) {
                canvas.drawLine(cx - s * 0.25f, row, cx + s * 0.9f, row, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            for (float row : listRows) {
                canvas.drawCircle(cx - s * 0.7f, row, s * 0.16f, paint);
            }
            break;
        }
        case SHARE: {
            // Three nodes joined by lines (share metaphor).
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            canvas.drawLine(cx - s * 0.55f, cy, cx + s * 0.6f, cy - s * 0.65f, paint);
            canvas.drawLine(cx - s * 0.55f, cy, cx + s * 0.6f, cy + s * 0.65f, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx - s * 0.62f, cy, s * 0.3f, paint);
            canvas.drawCircle(cx + s * 0.68f, cy - s * 0.7f, s * 0.3f, paint);
            canvas.drawCircle(cx + s * 0.68f, cy + s * 0.7f, s * 0.3f, paint);
            break;
        }
        case COMMENTS: {
            // Speech bubble with two text lines.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            RectF bubble = new RectF(cx - s * 0.95f, cy - s * 0.85f,
                    cx + s * 0.95f, cy + s * 0.45f);
            canvas.drawRoundRect(bubble, s * 0.3f, s * 0.3f, paint);
            Path tail = new Path();
            tail.moveTo(cx - s * 0.45f, cy + s * 0.45f);
            tail.lineTo(cx - s * 0.45f, cy + s * 0.95f);
            tail.lineTo(cx + s * 0.05f, cy + s * 0.45f);
            canvas.drawPath(tail, paint);
            canvas.drawLine(cx - s * 0.55f, cy - s * 0.35f,
                    cx + s * 0.55f, cy - s * 0.35f, paint);
            canvas.drawLine(cx - s * 0.55f, cy + s * 0.05f,
                    cx + s * 0.25f, cy + s * 0.05f, paint);
            break;
        }

        case HOME: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            Path roof = new Path();
            roof.moveTo(cx - s * 0.95f, cy - s * 0.05f);
            roof.lineTo(cx, cy - s * 0.95f);
            roof.lineTo(cx + s * 0.95f, cy - s * 0.05f);
            canvas.drawPath(roof, paint);
            canvas.drawLine(cx - s * 0.65f, cy - s * 0.35f,
                    cx - s * 0.65f, cy + s * 0.9f, paint);
            canvas.drawLine(cx + s * 0.65f, cy - s * 0.35f,
                    cx + s * 0.65f, cy + s * 0.9f, paint);
            canvas.drawLine(cx - s * 0.65f, cy + s * 0.9f,
                    cx + s * 0.65f, cy + s * 0.9f, paint);
            break;
        }
        case SHORTS: {
            // Lightning-ish play bolt in a rounded phone outline.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            RectF phone = new RectF(cx - s * 0.62f, cy - s * 0.98f,
                    cx + s * 0.62f, cy + s * 0.98f);
            canvas.drawRoundRect(phone, s * 0.3f, s * 0.3f, paint);
            paint.setStyle(Paint.Style.FILL);
            triangle(canvas, cx - s * 0.28f, cy - s * 0.42f,
                    cx - s * 0.28f, cy + s * 0.42f, cx + s * 0.42f, cy, paint);
            break;
        }
        case LIBRARY: {
            // Video library: screen with play + shelf line.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            canvas.drawRoundRect(new RectF(cx - s * 0.95f, cy - s * 0.62f,
                    cx + s * 0.95f, cy + s * 0.55f), s * 0.2f, s * 0.2f, paint);
            canvas.drawLine(cx - s * 0.6f, cy + s * 0.92f,
                    cx + s * 0.6f, cy + s * 0.92f, paint);
            paint.setStyle(Paint.Style.FILL);
            triangle(canvas, cx - s * 0.28f, cy - s * 0.42f,
                    cx - s * 0.28f, cy + s * 0.32f, cx + s * 0.38f,
                    cy - s * 0.05f, paint);
            break;
        }
        case MUSIC: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            canvas.drawLine(cx + s * 0.55f, cy - s * 0.95f,
                    cx + s * 0.55f, cy + s * 0.55f, paint);
            canvas.drawLine(cx + s * 0.55f, cy - s * 0.95f,
                    cx - s * 0.35f, cy - s * 0.7f, paint);
            canvas.drawLine(cx - s * 0.35f, cy - s * 0.7f,
                    cx - s * 0.35f, cy + s * 0.75f, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx - s * 0.58f, cy + s * 0.75f, s * 0.34f, paint);
            canvas.drawCircle(cx + s * 0.32f, cy + s * 0.55f, s * 0.34f, paint);
            break;
        }
        case SETTINGS: {
            // Gear: toothed ring with a centre hole (not sun rays).
            paint.setStyle(Paint.Style.FILL);
            android.graphics.Path gear = new android.graphics.Path();
            int teeth = 8;
            for (int i = 0; i < teeth * 4; i++) {
                double a = i * Math.PI / (teeth * 2);
                float radius = (i % 4 == 1 || i % 4 == 2)
                        ? s * 0.95f : s * 0.72f;
                float x = cx + (float) Math.cos(a) * radius;
                float y = cy + (float) Math.sin(a) * radius;
                if (i == 0) {
                    gear.moveTo(x, y);
                } else {
                    gear.lineTo(x, y);
                }
            }
            gear.close();
            canvas.drawPath(gear, paint);
            int holeColor = paint.getColor();
            paint.setColor(0xFF10141C);
            canvas.drawCircle(cx, cy, s * 0.34f, paint);
            paint.setColor(holeColor);
            break;
        }
        case SEARCH: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.18f);
            canvas.drawCircle(cx - s * 0.18f, cy - s * 0.18f, s * 0.62f, paint);
            canvas.drawLine(cx + s * 0.28f, cy + s * 0.28f,
                    cx + s * 0.9f, cy + s * 0.9f, paint);
            break;
        }
        case SUBSCRIPTIONS: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            RectF stack1 = new RectF(cx - s * 0.95f, cy - s * 0.95f,
                    cx + s * 0.55f, cy + s * 0.35f);
            canvas.drawRoundRect(stack1, s * 0.22f, s * 0.22f, paint);
            RectF stack2 = new RectF(cx - s * 0.55f, cy - s * 0.35f,
                    cx + s * 0.95f, cy + s * 0.95f);
            canvas.drawRoundRect(stack2, s * 0.22f, s * 0.22f, paint);
            paint.setStyle(Paint.Style.FILL);
            triangle(canvas, cx + s * 0.02f, cy + s * 0.05f,
                    cx + s * 0.02f, cy + s * 0.55f, cx + s * 0.48f, cy + s * 0.3f, paint);
            break;
        }
        case HISTORY: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            canvas.drawCircle(cx, cy, s * 0.88f, paint);
            canvas.drawLine(cx, cy, cx, cy - s * 0.55f, paint);
            canvas.drawLine(cx, cy, cx + s * 0.42f, cy + s * 0.25f, paint);
            break;
        }
        case ACCOUNT: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            canvas.drawCircle(cx, cy - s * 0.38f, s * 0.42f, paint);
            RectF shoulders = new RectF(cx - s * 0.85f, cy + s * 0.05f,
                    cx + s * 0.85f, cy + s * 1.25f);
            canvas.drawArc(shoulders, 180, 180, false, paint);
            break;
        }
        case INFO: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            canvas.drawCircle(cx, cy, s * 0.9f, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy - s * 0.45f, s * 0.14f, paint);
            canvas.drawRect(cx - s * 0.11f, cy - s * 0.12f,
                    cx + s * 0.11f, cy + s * 0.55f, paint);
            break;
        }
        case EXPLORE: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            canvas.drawCircle(cx, cy, s * 0.92f, paint);
            paint.setStyle(Paint.Style.FILL);
            triangle(canvas, cx + s * 0.55f, cy - s * 0.55f,
                    cx - s * 0.15f, cy + s * 0.15f, cx + s * 0.05f, cy - s * 0.05f, paint);
            triangle(canvas, cx - s * 0.55f, cy + s * 0.55f,
                    cx + s * 0.15f, cy - s * 0.15f, cx - s * 0.05f, cy + s * 0.05f, paint);
            break;
        }
        case LIKE:
        case DISLIKE: {
            float flip = icon == DISLIKE ? -1f : 1f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            Path thumb = new Path();
            thumb.moveTo(cx - s * 0.35f, cy + flip * s * 0.85f);
            thumb.lineTo(cx - s * 0.35f, cy - flip * s * 0.05f);
            thumb.lineTo(cx - s * 0.05f, cy - flip * s * 0.05f);
            thumb.lineTo(cx + s * 0.25f, cy - flip * s * 0.95f);
            thumb.lineTo(cx + s * 0.62f, cy - flip * s * 0.95f);
            thumb.lineTo(cx + s * 0.45f, cy - flip * s * 0.25f);
            thumb.lineTo(cx + s * 0.95f, cy - flip * s * 0.25f);
            thumb.lineTo(cx + s * 0.78f, cy + flip * s * 0.85f);
            thumb.close();
            canvas.drawPath(thumb, paint);
            canvas.drawRect(cx - s * 0.95f,
                    cy + (flip > 0 ? -s * 0.05f : -s * 0.85f),
                    cx - s * 0.55f,
                    cy + (flip > 0 ? s * 0.85f : s * 0.05f), paint);
            break;
        }
        case SAVE: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            Path mark = new Path();
            mark.moveTo(cx - s * 0.6f, cy - s * 0.95f);
            mark.lineTo(cx + s * 0.6f, cy - s * 0.95f);
            mark.lineTo(cx + s * 0.6f, cy + s * 0.95f);
            mark.lineTo(cx, cy + s * 0.45f);
            mark.lineTo(cx - s * 0.6f, cy + s * 0.95f);
            mark.close();
            canvas.drawPath(mark, paint);
            break;
        }
        case CLIP: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            canvas.drawCircle(cx - s * 0.55f, cy + s * 0.6f, s * 0.34f, paint);
            canvas.drawCircle(cx + s * 0.55f, cy + s * 0.6f, s * 0.34f, paint);
            canvas.drawLine(cx - s * 0.4f, cy + s * 0.35f,
                    cx + s * 0.8f, cy - s * 0.9f, paint);
            canvas.drawLine(cx + s * 0.4f, cy + s * 0.35f,
                    cx - s * 0.8f, cy - s * 0.9f, paint);
            break;
        }
        case PIP: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            RectF outer = new RectF(cx - s * 0.98f, cy - s * 0.75f,
                    cx + s * 0.98f, cy + s * 0.75f);
            canvas.drawRoundRect(outer, s * 0.2f, s * 0.2f, paint);
            paint.setStyle(Paint.Style.FILL);
            RectF inner = new RectF(cx + s * 0.05f, cy + s * 0.05f,
                    cx + s * 0.8f, cy + s * 0.58f);
            canvas.drawRoundRect(inner, s * 0.12f, s * 0.12f, paint);
            break;
        }
        case FILTER: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.18f);
            canvas.drawLine(cx - s * 0.95f, cy - s * 0.65f,
                    cx + s * 0.95f, cy - s * 0.65f, paint);
            canvas.drawLine(cx - s * 0.6f, cy, cx + s * 0.6f, cy, paint);
            canvas.drawLine(cx - s * 0.3f, cy + s * 0.65f,
                    cx + s * 0.3f, cy + s * 0.65f, paint);
            break;
        }
        case PLAYLIST:
        case QUEUE: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            float[] listRows = {cy - s * 0.7f, cy - s * 0.05f, cy + s * 0.6f};
            for (float row : listRows) {
                canvas.drawLine(cx - s * 0.15f, row, cx + s * 0.95f, row, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            triangle(canvas, cx - s * 0.95f, cy - s * 0.95f,
                    cx - s * 0.95f, cy - s * 0.45f, cx - s * 0.45f, cy - s * 0.7f, paint);
            canvas.drawCircle(cx - s * 0.7f, cy - s * 0.05f, s * 0.15f, paint);
            canvas.drawCircle(cx - s * 0.7f, cy + s * 0.6f, s * 0.15f, paint);
            break;
        }
        case BELL: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            Path bell = new Path();
            bell.moveTo(cx - s * 0.7f, cy + s * 0.55f);
            bell.lineTo(cx - s * 0.45f, cy - s * 0.1f);
            bell.quadTo(cx - s * 0.45f, cy - s * 0.85f, cx, cy - s * 0.85f);
            bell.quadTo(cx + s * 0.45f, cy - s * 0.85f,
                    cx + s * 0.45f, cy - s * 0.1f);
            bell.lineTo(cx + s * 0.7f, cy + s * 0.55f);
            bell.close();
            canvas.drawPath(bell, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy + s * 0.82f, s * 0.18f, paint);
            break;
        }
        case PLUS: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.26f);
            canvas.drawLine(cx, cy - s * 0.85f, cx, cy + s * 0.85f, paint);
            canvas.drawLine(cx - s * 0.85f, cy, cx + s * 0.85f, cy, paint);
            break;
        }
        case LOOP: {
            // Repeat: two arrows chasing around a rounded rectangle.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            Path top = new Path();
            top.moveTo(cx - s * 0.75f, cy - s * 0.15f);
            top.lineTo(cx - s * 0.75f, cy - s * 0.6f);
            top.lineTo(cx + s * 0.45f, cy - s * 0.6f);
            canvas.drawPath(top, paint);
            Path headTop = new Path();
            headTop.moveTo(cx + s * 0.25f, cy - s * 0.88f);
            headTop.lineTo(cx + s * 0.8f, cy - s * 0.6f);
            headTop.lineTo(cx + s * 0.25f, cy - s * 0.32f);
            canvas.drawPath(headTop, paint);
            Path bottom = new Path();
            bottom.moveTo(cx + s * 0.75f, cy + s * 0.15f);
            bottom.lineTo(cx + s * 0.75f, cy + s * 0.6f);
            bottom.lineTo(cx - s * 0.45f, cy + s * 0.6f);
            canvas.drawPath(bottom, paint);
            Path headBottom = new Path();
            headBottom.moveTo(cx - s * 0.25f, cy + s * 0.88f);
            headBottom.lineTo(cx - s * 0.8f, cy + s * 0.6f);
            headBottom.lineTo(cx - s * 0.25f, cy + s * 0.32f);
            canvas.drawPath(headBottom, paint);
            break;
        }
        case SLEEP: {
            // Clean filled crescent: one disc minus an offset disc
            // (even-odd), no double overlapping outline circles.
            paint.setStyle(Paint.Style.FILL);
            Path moon = new Path();
            moon.setFillType(Path.FillType.EVEN_ODD);
            moon.addCircle(cx - s * 0.12f, cy, s * 0.88f,
                    Path.Direction.CW);
            moon.addCircle(cx + s * 0.38f, cy - s * 0.34f, s * 0.74f,
                    Path.Direction.CW);
            canvas.drawPath(moon, paint);
            break;
        }
        case EQUALIZER: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.18f);
            float[] xs = {cx - s * 0.65f, cx, cx + s * 0.65f};
            float[] tops = {cy - s * 0.35f, cy - s * 0.85f, cy - s * 0.55f};
            for (int i = 0; i < 3; i++) {
                canvas.drawLine(xs[i], cy + s * 0.9f, xs[i], tops[i], paint);
            }
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 3; i++) {
                canvas.drawCircle(xs[i], tops[i] - s * 0.12f, s * 0.2f, paint);
            }
            break;
        }
        case TRANSCRIPT: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            RectF doc = new RectF(cx - s * 0.7f, cy - s * 0.98f,
                    cx + s * 0.7f, cy + s * 0.98f);
            canvas.drawRoundRect(doc, s * 0.18f, s * 0.18f, paint);
            canvas.drawLine(cx - s * 0.4f, cy - s * 0.45f,
                    cx + s * 0.4f, cy - s * 0.45f, paint);
            canvas.drawLine(cx - s * 0.4f, cy, cx + s * 0.4f, cy, paint);
            canvas.drawLine(cx - s * 0.4f, cy + s * 0.45f,
                    cx + s * 0.1f, cy + s * 0.45f, paint);
            break;
        }
        case LIVE: {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, s * 0.28f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            RectF a1 = new RectF(cx - s * 0.65f, cy - s * 0.65f,
                    cx + s * 0.65f, cy + s * 0.65f);
            canvas.drawArc(a1, -50, 100, false, paint);
            canvas.drawArc(a1, 130, 100, false, paint);
            RectF a2 = new RectF(cx - s * 0.98f, cy - s * 0.98f,
                    cx + s * 0.98f, cy + s * 0.98f);
            canvas.drawArc(a2, -50, 100, false, paint);
            canvas.drawArc(a2, 130, 100, false, paint);
            break;
        }
        case CAST: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.2f);
            RectF screen = new RectF(cx - s * 0.98f, cy - s * 0.8f,
                    cx + s * 0.98f, cy + s * 0.8f);
            canvas.drawRoundRect(screen, s * 0.2f, s * 0.2f, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx - s * 0.65f, cy + s * 0.5f, s * 0.15f, paint);
            paint.setStyle(Paint.Style.STROKE);
            RectF wave = new RectF(cx - s * 0.95f, cy - s * 0.15f,
                    cx - s * 0.05f, cy + s * 0.75f);
            canvas.drawArc(wave, -90, 90, false, paint);
            break;
        }
        case RESIZE: {
            // Kept inside +-0.68s so the diagonal arrows read the
            // same size as neighbouring top icons (gear/cast),
            // not bigger just because they reach the corners.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.16f);
            canvas.drawLine(cx - s * 0.62f, cy + s * 0.62f,
                    cx + s * 0.62f, cy - s * 0.62f, paint);
            Path h1 = new Path();
            h1.moveTo(cx + s * 0.18f, cy - s * 0.68f);
            h1.lineTo(cx + s * 0.68f, cy - s * 0.68f);
            h1.lineTo(cx + s * 0.68f, cy - s * 0.18f);
            canvas.drawPath(h1, paint);
            Path h2 = new Path();
            h2.moveTo(cx - s * 0.18f, cy + s * 0.68f);
            h2.lineTo(cx - s * 0.68f, cy + s * 0.68f);
            h2.lineTo(cx - s * 0.68f, cy + s * 0.18f);
            canvas.drawPath(h2, paint);
            break;
        }
        case CHAPTERS: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            canvas.drawLine(cx - s * 0.9f, cy, cx + s * 0.9f, cy, paint);
            paint.setStyle(Paint.Style.FILL);
            float[] ticks = {cx - s * 0.9f, cx - s * 0.25f,
                    cx + s * 0.4f, cx + s * 0.9f};
            for (float tick : ticks) {
                canvas.drawCircle(tick, cy, s * 0.17f, paint);
            }
            break;
        }
        case CHECK: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.28f);
            Path tick = new Path();
            tick.moveTo(cx - s * 0.85f, cy + s * 0.05f);
            tick.lineTo(cx - s * 0.25f, cy + s * 0.7f);
            tick.lineTo(cx + s * 0.9f, cy - s * 0.75f);
            canvas.drawPath(tick, paint);
            break;
        }
        case FOLDER:
        case LOCAL: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            Path folder = new Path();
            folder.moveTo(cx - s * 0.95f, cy + s * 0.8f);
            folder.lineTo(cx - s * 0.95f, cy - s * 0.7f);
            folder.lineTo(cx - s * 0.25f, cy - s * 0.7f);
            folder.lineTo(cx + s * 0.05f, cy - s * 0.35f);
            folder.lineTo(cx + s * 0.95f, cy - s * 0.35f);
            folder.lineTo(cx + s * 0.95f, cy + s * 0.8f);
            folder.close();
            canvas.drawPath(folder, paint);
            break;
        }
        case CLOSE: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.18f);
            canvas.drawLine(cx - s * 0.65f, cy - s * 0.65f,
                    cx + s * 0.65f, cy + s * 0.65f, paint);
            canvas.drawLine(cx + s * 0.65f, cy - s * 0.65f,
                    cx - s * 0.65f, cy + s * 0.65f, paint);
            break;
        }
        case MORE: {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy - s * 0.7f, s * 0.18f, paint);
            canvas.drawCircle(cx, cy, s * 0.18f, paint);
            canvas.drawCircle(cx, cy + s * 0.7f, s * 0.18f, paint);
            break;
        }
        case SHUFFLE: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.22f);
            Path a = new Path();
            a.moveTo(cx - s * 0.95f, cy - s * 0.6f);
            a.cubicTo(cx - s * 0.2f, cy - s * 0.6f, cx + s * 0.2f,
                    cy + s * 0.6f, cx + s * 0.55f, cy + s * 0.6f);
            canvas.drawPath(a, paint);
            Path b = new Path();
            b.moveTo(cx - s * 0.95f, cy + s * 0.6f);
            b.cubicTo(cx - s * 0.2f, cy + s * 0.6f, cx + s * 0.2f,
                    cy - s * 0.6f, cx + s * 0.55f, cy - s * 0.6f);
            canvas.drawPath(b, paint);
            Path h1 = new Path();
            h1.moveTo(cx + s * 0.35f, cy + s * 0.32f);
            h1.lineTo(cx + s * 0.9f, cy + s * 0.6f);
            h1.lineTo(cx + s * 0.35f, cy + s * 0.88f);
            canvas.drawPath(h1, paint);
            Path h2 = new Path();
            h2.moveTo(cx + s * 0.35f, cy - s * 0.88f);
            h2.lineTo(cx + s * 0.9f, cy - s * 0.6f);
            h2.lineTo(cx + s * 0.35f, cy - s * 0.32f);
            canvas.drawPath(h2, paint);
            break;
        }
        case TRENDING: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.18f);
            Path line = new Path();
            line.moveTo(cx - s * 0.95f, cy + s * 0.65f);
            line.lineTo(cx - s * 0.3f, cy - s * 0.05f);
            line.lineTo(cx + s * 0.15f, cy + s * 0.3f);
            line.lineTo(cx + s * 0.8f, cy - s * 0.7f);
            canvas.drawPath(line, paint);
            Path head = new Path();
            head.moveTo(cx + s * 0.25f, cy - s * 0.75f);
            head.lineTo(cx + s * 0.9f, cy - s * 0.8f);
            head.lineTo(cx + s * 0.85f, cy - s * 0.1f);
            canvas.drawPath(head, paint);
            break;
        }
        case CHEVRON_DOWN: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.24f);
            Path chevron = new Path();
            chevron.moveTo(cx - s * 0.8f, cy - s * 0.42f);
            chevron.lineTo(cx, cy + s * 0.45f);
            chevron.lineTo(cx + s * 0.8f, cy - s * 0.42f);
            canvas.drawPath(chevron, paint);
            break;
        }
        case MORE_VERTICAL: {
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy - s * 0.72f, s * 0.2f, paint);
            canvas.drawCircle(cx, cy, s * 0.2f, paint);
            canvas.drawCircle(cx, cy + s * 0.72f, s * 0.2f, paint);
            break;
        }
        case BACK: {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(s * 0.18f);
            canvas.drawLine(cx + s * 0.85f, cy, cx - s * 0.75f, cy, paint);
            Path head = new Path();
            head.moveTo(cx - s * 0.2f, cy - s * 0.6f);
            head.lineTo(cx - s * 0.8f, cy);
            head.lineTo(cx - s * 0.2f, cy + s * 0.6f);
            canvas.drawPath(head, paint);
            break;
        }
        default:
            break;
    }
    }

    private void drawLabel(Canvas canvas, float cx, float h, boolean tv) {
        if (!label.isEmpty()) {
            textPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, tv ? 12 : 11,
                    getResources().getDisplayMetrics()));
            canvas.drawText(label, cx, h - Ui.dp(getContext(), 2), textPaint);
        }
    }

    private static void triangle(Canvas canvas, float x1, float y1,
                          float x2, float y2, float x3, float y3,
                          Paint paint) {
        Path path = new Path();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        path.lineTo(x3, y3);
        path.close();
        canvas.drawPath(path, paint);
    }

    private static void corner(Canvas canvas, float x1, float y1,
                        float x2, float y2, float x3, float y3,
                        Paint paint) {
        Path path = new Path();
        path.moveTo(x2, y2);
        path.lineTo(x1, y1);
        path.lineTo(x3, y3);
        canvas.drawPath(path, paint);
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }
}
