package com.dsh.halo;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * iQOO 13 后盖实时预览。
 *
 * 底图和光环遮罩全部从官方「气氛光效」页面截图里 1:1 抠出来：
 *   halo_phone.png  机身 + 相机模组 + 四摄（官方原图，透明底）
 *   halo_ring0..3   官方光环按上/右/下/左四段切开的遮罩（带官方光晕和羽化）
 *
 * 所以形态 100% 是官方那台机器，不用再手搓矢量。
 * App 只负责给四段遮罩着色 + 按模式调制亮度，就得到会呼吸、会流动的官方图。
 */
public class HaloPreview extends View {

    public interface OnLamp {
        void onLamp(int index);
    }

    private static final float CARD_RATIO = 2.12f;   // 官方卡片 1028x485
    private static final float BODY_W = 0.4475f;     // 机身宽 / 卡片宽
    private static final float BODY_TOP = 0.105f;    // 机身顶 / 卡片高
    private static final float RING_CX = 180.5f;     // 环中心（遮罩图坐标）
    private static final float RING_CY = 182.0f;
    private static final float SRC_W = 460f;
    private static final float SRC_H = 434f;

    private final int[] cols = {0xFFFF2979, 0xFFFF0000, 0xFFFFD400, 0xFF9C27FF};
    private final int[] brights = {100, 100, 100, 100};
    private int mode = 0;
    private int periodMs = 2000;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private final PorterDuffColorFilter[] filters = new PorterDuffColorFilter[4];

    private Bitmap phone;
    private final Bitmap[] rings = new Bitmap[4];

    private float ringCx, ringCy, ringHalf;

    private ValueAnimator anim;
    private long t0 = System.nanoTime();

    private OnLamp cb;

    public HaloPreview(Context c) {
        super(c);
        setClickable(true);
        p.setFilterBitmap(true);
        p.setDither(true);
        load(c);
    }

    private void load(Context c) {
        try {
            AssetManager am = c.getAssets();
            phone = BitmapFactory.decodeStream(am.open("halo_phone.png"));
            for (int i = 0; i < 4; i++) {
                rings[i] = BitmapFactory.decodeStream(am.open("halo_ring" + i + ".png"));
            }
        } catch (Exception e) {
            phone = null;
        }
    }

    public void setOnLamp(OnLamp c) {
        cb = c;
    }

    public void setState(int[] colors, int[] bright, int newMode, int period) {
        if (colors != null && colors.length >= 4) {
            for (int i = 0; i < 4; i++) {
                if (cols[i] != colors[i]) {
                    cols[i] = colors[i];
                    filters[i] = new PorterDuffColorFilter(
                            0xFF000000 | (colors[i] & 0xFFFFFF), PorterDuff.Mode.SRC_IN);
                }
            }
        }
        if (bright != null && bright.length >= 4) System.arraycopy(bright, 0, brights, 0, 4);
        boolean modeChanged = mode != newMode;
        mode = newMode;
        periodMs = period;
        if (modeChanged) t0 = System.nanoTime();
        if (isDynamic()) startAnim();
        else stopAnim();
        invalidate();
    }

    private boolean isDynamic() {
        return mode != 0 && mode != 11;
    }

    private void startAnim() {
        if (anim != null) return;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(1000);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setRepeatMode(ValueAnimator.RESTART);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                invalidate();
            }
        });
        anim.start();
    }

    private void stopAnim() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnim();
        super.onDetachedFromWindow();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        if (w <= 0) w = getResources().getDisplayMetrics().widthPixels;
        setMeasuredDimension(w, (int) (w / CARD_RATIO));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        float bw = w * BODY_W;
        float bh = bw * (SRC_H / SRC_W);
        float bx = (w - bw) / 2f;
        float by = h * BODY_TOP;
        dst.set(bx, by, bx + bw, by + bh);

        float sx = bw / SRC_W;
        float sy = bh / SRC_H;
        ringCx = bx + RING_CX * sx;
        ringCy = by + RING_CY * sy;
        ringHalf = 146f * sx;
    }

    // ---------------- 节奏 ----------------

    private static float pulse(float x, float center, float width) {
        float d = Math.abs(x - center);
        if (d >= width) return 0f;
        return (float) Math.cos(d / width * Math.PI * 0.5);
    }

    private float[] amps() {
        double t = (System.nanoTime() - t0) / 1e9;
        float[] a = new float[4];

        float per = periodMs / 1000f;
        if (mode == 2) per = 1.2f;
        else if (mode == 3) per = 0.9f;
        else if (mode == 4) per = 0.5f;
        if (per < 0.35f) per = 0.35f;
        float ph = (float) ((t % per) / per);

        switch (mode) {
            case 0:
                for (int i = 0; i < 4; i++) a[i] = 1f;
                break;
            case 1: {
                float v = 0.5f - 0.5f * (float) Math.cos(ph * 2 * Math.PI);
                for (int i = 0; i < 4; i++) a[i] = 0.16f + 0.84f * v;
                break;
            }
            case 2: {
                float b = Math.max(pulse(ph, 0.06f, 0.13f), 0.55f * pulse(ph, 0.27f, 0.14f));
                for (int i = 0; i < 4; i++) a[i] = 0.10f + 0.90f * b;
                break;
            }
            case 3: {
                float v = (float) Math.pow(1 - ph, 2.2);
                for (int i = 0; i < 4; i++) a[i] = 0.10f + 0.90f * v;
                break;
            }
            case 4: {
                for (int i = 0; i < 4; i++) a[i] = ph < 0.5f ? 1f : 0.06f;
                break;
            }
            case 5: {
                for (int i = 0; i < 4; i++) {
                    float x = (ph + i * 0.25f) % 1f;
                    float v = 0.5f + 0.5f * (float) Math.cos((x - 0.5f) * 2 * Math.PI);
                    a[i] = 0.12f + 0.88f * (float) Math.pow(v, 1.4);
                }
                break;
            }
            case 6: {
                float posi = ph * 4f;
                int head = (int) posi % 4;
                float fade = posi - (float) Math.floor(posi);
                for (int i = 0; i < 4; i++) {
                    a[i] = (i == head) ? (1f - 0.45f * fade) : 0.07f;
                }
                break;
            }
            default:
                for (int i = 0; i < 4; i++) a[i] = 0f;
        }

        for (int i = 0; i < 4; i++) {
            a[i] *= brights[i] / 100f;
            if (a[i] < 0f) a[i] = 0f;
            if (a[i] > 1f) a[i] = 1f;
        }
        return a;
    }

    // ---------------- 绘制 ----------------

    @Override
    protected void onDraw(Canvas c) {
        if (phone == null) {
            p.setColor(0xFF1A1A1E);
            c.drawRoundRect(dst, dp(18), dp(18), p);
            return;
        }
        c.drawBitmap(phone, null, dst, p);

        float[] amp = amps();
        for (int i = 0; i < 4; i++) {
            float a = amp[i];
            if (a <= 0.004f) continue;
            if (rings[i] == null) continue;
            if (filters[i] == null) {
                filters[i] = new PorterDuffColorFilter(
                        0xFF000000 | (cols[i] & 0xFFFFFF), PorterDuff.Mode.SRC_IN);
            }
            p.setColorFilter(filters[i]);
            p.setAlpha((int) (255 * a));
            c.drawBitmap(rings[i], null, dst, p);
        }
        p.setColorFilter(null);
        p.setAlpha(255);
    }

    // ---------------- 交互 ----------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_UP && cb != null) {
            float dx = e.getX() - ringCx;
            float dy = e.getY() - ringCy;
            float d = (float) Math.hypot(dx, dy);
            if (d < ringHalf * 1.20f) {
                int q;
                if (Math.abs(dx) > Math.abs(dy)) q = dx > 0 ? 1 : 3;
                else q = dy > 0 ? 2 : 0;
                cb.onLamp(q);
                performClick();
                return true;
            }
        }
        return true;
    }
}
