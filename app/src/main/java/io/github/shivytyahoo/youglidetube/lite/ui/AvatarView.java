package io.github.shivytyahoo.youglidetube.lite.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.ImageView;

/**
 * Circular account avatar: the real profile photo when loaded, an
 * initial-letter disc while it loads or when the account has no photo.
 * Hand-drawn fallback, zero assets.
 */
public final class AvatarView extends ImageView {

    private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint letterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String initial = "";
    private boolean blob;

    public AvatarView(Context context) {
        super(context);
        setScaleType(ScaleType.CENTER_CROP);
        Ui.clipCircle(this);
        discPaint.setColor(Ui.accent(context));
        letterPaint.setColor(Color.WHITE);
        letterPaint.setTextAlign(Paint.Align.CENTER);
        letterPaint.setFakeBoldText(true);
        // Decorative by default: a plain avatar must never steal
        // D-pad focus from the row/card around it. Callers that make
        // it a button opt in with setFocusable(true) themselves.
        setFocusable(false);
        setClickable(false);
    }

    /** Scalloped blob clip (Music artist avatars). */
    public void setBlob(boolean blob) {
        this.blob = blob;
        setClipToOutline(!blob);
        invalidate();
    }

    private Path blobPath(float cx, float cy, float radius) {
        Path clip = new Path();
        int lobes = 9;
        for (int i = 0; i <= lobes * 2; i++) {
            double angle = Math.PI * i / lobes;
            float rr = radius * (i % 2 == 0 ? 1f : 0.88f);
            float x = cx + (float) (Math.cos(angle) * rr);
            float y = cy + (float) (Math.sin(angle) * rr);
            if (i == 0) {
                clip.moveTo(x, y);
            } else {
                double mid = angle - Math.PI / (lobes * 2);
                float mx = cx + (float) (Math.cos(mid) * radius * 1.02f);
                float my = cy + (float) (Math.sin(mid) * radius * 1.02f);
                clip.quadTo(mx, my, x, y);
            }
        }
        clip.close();
        return clip;
    }

    public void setInitial(String name) {
        initial = name == null || name.trim().isEmpty()
                ? "" : name.trim().substring(0, 1).toUpperCase();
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
        if (blob) {
            float r = Math.min(getWidth(), getHeight()) / 2f;
            canvas.clipPath(blobPath(getWidth() / 2f, getHeight() / 2f, r));
        }
        if (getDrawable() == null) {
            float r = Math.min(getWidth(), getHeight()) / 2f;
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, r, discPaint);
            if (!initial.isEmpty()) {
                letterPaint.setTextSize(r * 1.05f);
                Paint.FontMetrics fm = letterPaint.getFontMetrics();
                canvas.drawText(initial, getWidth() / 2f,
                        getHeight() / 2f - (fm.ascent + fm.descent) / 2f,
                        letterPaint);
            }
            if (isFocused() || isPressed()) {
                Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
                ring.setStyle(Paint.Style.STROKE);
                ring.setStrokeWidth(Ui.dp(getContext(), 2));
                ring.setColor(Color.WHITE);
                canvas.drawCircle(getWidth() / 2f, getHeight() / 2f,
                        r - Ui.dp(getContext(), 1), ring);
            }
            return;
        }
        super.onDraw(canvas);
        if (isFocused() || isPressed()) {
            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(Ui.dp(getContext(), 2));
                ring.setColor(Ui.accent(getContext()));
            float r = Math.min(getWidth(), getHeight()) / 2f;
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f,
                    r - Ui.dp(getContext(), 1), ring);
        }
    }
}
