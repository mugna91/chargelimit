package de.irmo.chargelimit;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Circular arc gauge showing the charge limit, with a marker for the live battery level. */
public class GaugeView extends View {

    private static final float START_ANGLE = 135f;
    private static final float SWEEP       = 270f;

    private final Paint track   = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint marker  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint big     = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint small   = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF box = new RectF();

    private float limit = 0f;       // animated 0..100
    private float target = 0f;
    private int battery = -1;
    private String caption = "";

    private int colAccent, colAccent2, colTrack, colText, colTextDim, colMarker;

    public GaugeView(Context c) {
        super(c);
        float d = getResources().getDisplayMetrics().density;

        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(14 * d);
        track.setStrokeCap(Paint.Cap.ROUND);

        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeWidth(14 * d);
        arc.setStrokeCap(Paint.Cap.ROUND);

        marker.setStyle(Paint.Style.STROKE);
        marker.setStrokeWidth(3.5f * d);
        marker.setStrokeCap(Paint.Cap.ROUND);

        big.setTextAlign(Paint.Align.CENTER);
        big.setTextSize(56 * d);
        big.setFakeBoldText(true);

        small.setTextAlign(Paint.Align.CENTER);
        small.setTextSize(13 * d);
    }

    public void setColors(int accent, int accent2, int trackCol, int text, int textDim, int markerCol) {
        colAccent = accent; colAccent2 = accent2; colTrack = trackCol;
        colText = text; colTextDim = textDim; colMarker = markerCol;
        track.setColor(colTrack);
        marker.setColor(colMarker);
        big.setColor(colText);
        small.setColor(colTextDim);
        invalidate();
    }

    /** Animate the arc to a new limit value. */
    public void setLimit(float value, boolean animate) {
        target = value;
        if (!animate) { limit = value; invalidate(); return; }
        ValueAnimator a = ValueAnimator.ofFloat(limit, value);
        a.setDuration(650);
        a.setInterpolator(new DecelerateInterpolator(1.6f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator an) {
                limit = (Float) an.getAnimatedValue();
                invalidate();
            }
        });
        a.start();
    }

    public void setBattery(int pct) { battery = pct; invalidate(); }
    public void setCaption(String s) { caption = s == null ? "" : s; invalidate(); }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int size = Math.min(w, (int) (260 * getResources().getDisplayMetrics().density));
        setMeasuredDimension(w, size);
    }

    @Override
    protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float inset = 12 * d;
        float side = Math.min(getWidth(), getHeight()) - inset * 2;
        float left = (getWidth() - side) / 2f;
        float top = (getHeight() - side) / 2f;
        box.set(left, top, left + side, top + side);

        c.drawArc(box, START_ANGLE, SWEEP, false, track);

        if (arc.getShader() == null && colAccent != 0) {
            arc.setShader(new LinearGradient(box.left, box.top, box.right, box.bottom,
                    colAccent2, colAccent, Shader.TileMode.CLAMP));
        }
        float sweep = SWEEP * Math.max(0f, Math.min(100f, limit)) / 100f;
        if (sweep > 0) c.drawArc(box, START_ANGLE, sweep, false, arc);

        // live battery level tick on the same track
        if (battery >= 0) {
            float ang = (float) Math.toRadians(START_ANGLE + SWEEP * battery / 100f);
            float r = side / 2f;
            float cx = box.centerX(), cy = box.centerY();
            float r1 = r - 11 * d, r2 = r + 11 * d;
            c.drawLine(cx + (float) Math.cos(ang) * r1, cy + (float) Math.sin(ang) * r1,
                       cx + (float) Math.cos(ang) * r2, cy + (float) Math.sin(ang) * r2, marker);
        }

        String txt = limit <= 0 ? "—" : String.valueOf(Math.round(limit));
        float cy = box.centerY();
        c.drawText(txt, box.centerX(), cy + 14 * d, big);
        c.drawText("%", box.centerX(), cy + 40 * d, small);
        if (!caption.isEmpty()) c.drawText(caption, box.centerX(), cy + 62 * d, small);
    }
}
