package com.monsterhalo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * 二维色轮：角度=色相，半径=浓淡。
 * 逐像素生成位图，保证从圆心到边缘是连续过渡，而不是叠一层白。
 */
public class HueWheel extends View {

    public interface OnHue { void onHue(int color); }

    /**
     * 圆心处的最低饱和度。0.18 在 HSV 里等于 (255,204,204)，肉眼就是白，
     * 所以抬到 0.45（红=255,140,140），圆心也是明确的淡彩而不是白。
     */
    private static final float CORE_SAT = 0.45f;

    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private Bitmap bmp;
    private OnHue cb;
    private int cur = 0xFFFF0000;
    private int wheelSize = 0;
    private float sat = 1f;
    private float curHue = 0f;

    public HueWheel(Context c) {
        super(c);
        dot.setStyle(Paint.Style.STROKE);
        dot.setStrokeCap(Paint.Cap.ROUND);
        setClickable(true);
        setFocusable(false);
    }

    public void setOnHue(OnHue l) { cb = l; }

    /** 由外部滑块控制的浓度；色轮只负责色相。 */
    public void setSat(float v) {
        sat = Math.max(0.02f, Math.min(1f, v));
        invalidate();
    }

    public float getSat() { return sat; }

    public float getHue() { return curHue; }

    public void setColor(int c) {
        cur = c;
        invalidate();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        buildWheel(Math.min(w, h));
    }

    private void buildWheel(int size) {
        if (size <= 8) return;
        wheelSize = size;
        try {
            bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            return;
        }
        int[] px = new int[size * size];
        float c = size / 2f;
        float r = size * 0.46f;
        for (int y = 0; y < size; y++) {
            float dy = y - c;
            for (int x = 0; x < size; x++) {
                float dx = x - c;
                float d = (float) Math.hypot(dx, dy);
                int idx = y * size + x;
                if (d > r) { px[idx] = 0; continue; }
                float ang = (float) Math.toDegrees(Math.atan2(dy, dx));
                if (ang < 0) ang += 360;
                float t = d / r;
                // 让浓淡在中段就拉开，避免只有圆心附近才有变化
                float sat = CORE_SAT + (1f - CORE_SAT) * t;
                px[idx] = ColorMap.hue(ang, sat);
            }
        }
        bmp.setPixels(px, 0, size, 0, 0, size, size);
    }

    @Override
    protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        if (bmp != null) {
            cv.drawBitmap(bmp, cx - wheelSize / 2f, cy - wheelSize / 2f, null);
        }

        float[] hsv = new float[3];
        Color.colorToHSV(cur, hsv);
        float r = wheelSize * 0.46f;
        double rad = Math.toRadians(hsv[0]);
        // 色轮内部饱和度是 0.45..1.0，光标必须按同一映射算半径。
        float sat = Math.max(CORE_SAT, Math.min(1f, hsv[1]));
        float rr = r * (sat - CORE_SAT) / (1f - CORE_SAT);
        float px = (float) (cx + Math.cos(rad) * rr);
        float py = (float) (cy + Math.sin(rad) * rr);

        dot.setColor(0xFF000000);
        dot.setStrokeWidth(dp(4.5f));
        oval.set(px - dp(7f), py - dp(7f), px + dp(7f), py + dp(7f));
        cv.drawArc(oval, 0, 360, false, dot);
        dot.setColor(0xFFFFFFFF);
        dot.setStrokeWidth(dp(2.2f));
        oval.set(px - dp(7f), py - dp(7f), px + dp(7f), py + dp(7f));
        cv.drawArc(oval, 0, 360, false, dot);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            android.view.ViewParent vp = getParent();
            while (vp != null) {
                vp.requestDisallowInterceptTouchEvent(true);
                vp = vp.getParent();
            }
        }
        return super.dispatchTouchEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
            android.view.ViewParent vp = getParent();
            while (vp != null) {
                vp.requestDisallowInterceptTouchEvent(true);
                vp = vp.getParent();
            }
        }
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float dx = e.getX() - cx, dy = e.getY() - cy;
            double ang = Math.toDegrees(Math.atan2(dy, dx));
            if (ang < 0) ang += 360;
            float rr = wheelSize * 0.46f;
            if (rr <= 0) rr = Math.min(getWidth(), getHeight()) * 0.46f;
            if (rr <= 0) rr = 1f;
            float t = (float) Math.hypot(dx, dy) / rr;
            if (t > 1f) t = 1f;
            if (t < 0f) t = 0f;
            sat = CORE_SAT + (1f - CORE_SAT) * t;
            curHue = (float) ang;
            int c = ColorMap.hue(curHue, sat);
            cur = c;
            invalidate();
            if (cb != null) cb.onHue(c);
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            if (cb != null) cb.onHue(cur);
        }
        return true;
    }
}
