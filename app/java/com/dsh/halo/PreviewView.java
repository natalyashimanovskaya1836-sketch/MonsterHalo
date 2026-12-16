package com.dsh.halo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 一个环形预览：4 个弧段对应 4 颗灯珠。 */
public class PreviewView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private int[] colors = {0xFFFF3B5C, 0xFFFF3B5C, 0xFFFF3B5C, 0xFFFF3B5C};
    private float phase = 0f;
    private boolean animating = true;

    public PreviewView(Context c) {
        super(c);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setColors(int[] c) {
        if (c != null) colors = c;
        invalidate();
    }

    public void setAnimating(boolean a) { animating = a; }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) * 0.34f;
        float stroke = Math.max(6f, r * 0.22f);

        // 底环
        paint.setStrokeWidth(stroke);
        paint.setColor(0xFF1B2030);
        oval.set(cx - r, cy - r, cx + r, cy + r);
        canvas.drawArc(oval, 0, 360, false, paint);

        if (animating) phase += 3.2f;
        float start = phase;

        // 4 段弧，每段 90°，留一点缝
        for (int i = 0; i < 4; i++) {
            int col = colors[Math.min(i, colors.length - 1)] | 0xFF000000;
            float s = start + i * 90f + 5f;

            glow.setStrokeWidth(stroke * 2.4f);
            glow.setColor((col & 0x00FFFFFF) | 0x33000000);
            canvas.drawArc(oval, s, 78f, false, glow);

            paint.setStrokeWidth(stroke);
            paint.setColor(col);
            canvas.drawArc(oval, s, 78f, false, paint);
        }

        if (animating) postInvalidateDelayed(33);
    }
}
