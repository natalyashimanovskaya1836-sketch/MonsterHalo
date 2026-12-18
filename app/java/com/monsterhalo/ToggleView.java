package com.monsterhalo;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * 自绘开关：开=粉紫渐变胶囊，关=深灰胶囊，拇指白圆带投影，
 * 切换走 220ms 缓动，不是系统 Switch 那种硬切。
 */
public class ToggleView extends View {

    public interface OnChange {
        void on(boolean on);
    }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bg = new RectF();
    private boolean on;
    private float k;          // 0 = 关，1 = 开（动画中间值）
    private OnChange cb;
    private ValueAnimator anim;

    public ToggleView(Context c) {
        super(c);
        setClickable(true);
        setFocusable(true);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle();
            }
        });
    }

    public void setChecked(boolean b) {
        on = b;
        k = b ? 1f : 0f;
        invalidate();
    }

    public boolean isChecked() {
        return on;
    }

    public void setOnChange(OnChange c) {
        cb = c;
    }

    public void toggle() {
        on = !on;
        if (cb != null) cb.on(on);
        animateTo(on ? 1f : 0f);
    }

    private void animateTo(float to) {
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(k, to);
        anim.setDuration(220);
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                k = (float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension(
                resolveSize((int) (dp(58) + 0.5f), wSpec),
                resolveSize((int) (dp(34) + 0.5f), hSpec));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float pad = dp(2);
        bg.set(pad, pad, w - pad, h - pad);
        float r = bg.height() / 2f;

        // 轨道：关态深灰，开态渐变，交叉淡入
        if (k < 0.99f) {
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF2B2B33);
            p.setAlpha((int) (255 * (1f - k)));
            c.drawRoundRect(bg, r, r, p);
        }
        if (k > 0.01f) {
            p.setShader(new LinearGradient(bg.left, bg.top, bg.right, bg.bottom,
                    new int[]{Ui.PINK, Ui.PURPLE}, null, Shader.TileMode.CLAMP));
            p.setAlpha((int) (255 * k));
            c.drawRoundRect(bg, r, r, p);
            p.setShader(null);
        }
        p.setAlpha(255);

        // 拇指
        float tr = bg.height() / 2f - dp(3);
        float cx = bg.left + r + (bg.width() - 2f * r) * k;
        p.setColor(0xFFFFFFFF);
        p.setShadowLayer(dp(4), 0, dp(1.5f), 0x55000000);
        c.drawCircle(cx, bg.centerY(), tr, p);
        p.clearShadowLayer();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        return super.onTouchEvent(e);
    }
}
