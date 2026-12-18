package com.monsterhalo;

import android.content.Context;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Monster Halo 的视觉底座：一套深色玻璃卡片的颜色、圆角、字体和控件工厂。
 *
 * 设计取向（对着官方「气氛光效」那张图定）：
 *   底色比官方更黑（#060608），卡片更薄更透，强调色用我们自己的
 *   粉 → 紫 → 青 三段渐变，而不是官方那根 iOS 蓝。
 */
public final class Ui {

    // ---- 底色 ----
    public static final int BG      = 0xFF060608;
    public static final int CARD    = 0xFF111114;
    public static final int CARD_HI = 0xFF1B1B21;
    public static final int LINE    = 0x14FFFFFF;   // 8% 白，卡片描边
    public static final int DIVIDER = 0x0FFFFFFF;   // 6% 白，分隔线

    // ---- 文字 ----
    public static final int TEXT  = 0xFFF2F2F5;
    public static final int SUB   = 0xFF8C8C95;
    public static final int FAINT = 0xFF565660;

    // ---- 品牌色 ----
    public static final int PINK   = 0xFFFF3D8B;
    public static final int PURPLE = 0xFFA05CFF;
    public static final int CYAN   = 0xFF29E0FF;
    public static final int GREEN  = 0xFF3DDC84;

    public static final Typeface BLACK  = Typeface.create("sans-serif-black", Typeface.NORMAL);
    public static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    public final Context ctx;
    public final float density;

    public Ui(Context c) {
        ctx = c;
        density = c.getResources().getDisplayMetrics().density;
    }

    public int dp(float v) {
        return (int) (v * density + 0.5f);
    }

    // ---------------- 文字 ----------------

    public TextView text(String s, float sp, int color) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    public TextView title(String s, float sp, int color) {
        TextView t = text(s, sp, color);
        t.setTypeface(MEDIUM);
        return t;
    }

    public TextView label(String s) {
        TextView t = text(s, 15f, TEXT);
        t.setTypeface(MEDIUM);
        return t;
    }

    public TextView sub(String s) {
        return text(s, 12.5f, SUB);
    }

    /** 小写字母间距宽一点的分区标题，官方那种调调。 */
    public TextView eyebrow(String s) {
        TextView t = text(s, 11.5f, FAINT);
        t.setLetterSpacing(0.18f);
        t.setTypeface(MEDIUM);
        return t;
    }

    /** 把一段文字刷成粉→紫→青的横向渐变（view 布局完成后才量得到宽度）。 */
    public static void gradient(final TextView t, final int[] colors) {
        t.post(new Runnable() {
            @Override
            public void run() {
                int w = t.getWidth();
                if (w <= 0) {
                    t.postDelayed(this, 60);
                    return;
                }
                t.getPaint().setShader(new LinearGradient(
                        0, 0, w, 0, colors, null, Shader.TileMode.CLAMP));
                t.invalidate();
            }
        });
    }

    // ---------------- 容器 ----------------

    public GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    public GradientDrawable cardBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(26));
        g.setStroke(dp(1), LINE);
        return g;
    }

    public GradientDrawable cardBgHi() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD_HI);
        g.setCornerRadius(dp(26));
        g.setStroke(dp(1), 0x22FFFFFF);
        return g;
    }

    /** 一张标准卡片：26dp 圆角、18dp 内边距、竖向排列。 */
    public LinearLayout card() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(cardBg());
        l.setPadding(dp(18), dp(16), dp(18), dp(16));
        return l;
    }

    /** 卡片里一行左右分栏：左标题、右数值。 */
    public LinearLayout rowHeader(String name, String value) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView a = label(name);
        r.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView b = text(value, 12.5f, SUB);
        b.setGravity(Gravity.END);
        r.addView(b);
        return r;
    }

    public TextView valueTag(String s) {
        return text(s, 12.5f, SUB);
    }

    public android.view.View divider() {
        android.view.View v = new android.view.View(ctx);
        v.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(1));
        p.topMargin = dp(15);
        p.bottomMargin = dp(15);
        v.setLayoutParams(p);
        return v;
    }

    public LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public LinearLayout.LayoutParams lp(int w, int h, int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top);
        p.bottomMargin = dp(bottom);
        return p;
    }

    // ---------------- 滑杆 ----------------

    /** 细轨 + 粉紫渐变填充 + 空心渐变环 thumb。 */
    public SeekBar slider(int max, int progress) {
        SeekBar s = new SeekBar(ctx);
        s.setMax(max);
        s.setProgress(progress);

        int h = dp(6);
        GradientDrawable track = new GradientDrawable();
        track.setCornerRadius(h);
        track.setColor(0xFF23232A);

        GradientDrawable fill = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{PINK, PURPLE});
        fill.setCornerRadius(h);

        ClipDrawable clip = new ClipDrawable(fill, Gravity.LEFT, ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{track, clip});
        layers.setLayerHeight(0, h);
        layers.setLayerHeight(1, h);
        s.setProgressDrawable(layers);

        // thumb 必须自己带 intrinsic size，SeekBar 靠它量把手；
        // 之前用 LayerDrawable（没有 intrinsic）所以把手整根没画出来。
        int t = dp(26);
        GradientDrawable thumb = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFFFFFFF, 0xFFF2E8FB});
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setStroke(dp(2.6f), PINK);
        thumb.setSize(t, t);
        s.setThumb(thumb);
        s.setThumbOffset(t / 2);
        s.setSplitTrack(false);
        s.setMinimumHeight(dp(48));
        s.setPadding(dp(13), dp(10), dp(13), dp(10));
        return s;
    }

    // ---------------- 色环 ----------------

    /** 一颗灯的色环按钮：外环用灯色描边，内芯实色，中间压深色缝。 */
    public TextView lampDot(final int index, int color, boolean active) {
        TextView v = new TextView(ctx);
        v.setText(String.valueOf(index + 1));
        v.setGravity(Gravity.CENTER);
        v.setTextSize(12f);
        v.setTypeface(MEDIUM);
        v.setTextColor(0xCCFFFFFF);
        v.setBackground(lampBg(color, active));
        return v;
    }

    public Drawable lampBg(int color, boolean active) {
        int solid = 0xFF000000 | (color & 0xFFFFFF);
        GradientDrawable outer = new GradientDrawable();
        outer.setShape(GradientDrawable.OVAL);
        outer.setColor(active ? 0x33FFFFFF : 0x0AFFFFFF);
        outer.setStroke(dp(active ? 2.5f : 1.5f), active ? 0xFFFFFFFF : ((color & 0xFFFFFF) | 0x55000000));

        GradientDrawable inner = new GradientDrawable();
        inner.setShape(GradientDrawable.OVAL);
        inner.setColor(solid);

        LayerDrawable ld = new LayerDrawable(new Drawable[]{outer, inner});
        ld.setLayerInset(1, dp(5), dp(5), dp(5), dp(5));
        return ld;
    }

    /** 通用胶囊按钮。 */
    public TextView chip(String s, boolean primary) {
        TextView t = text(s, 13.5f, primary ? 0xFFFFFFFF : TEXT);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(MEDIUM);
        t.setPadding(dp(16), 0, dp(16), 0);
        if (primary) {
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT, new int[]{PINK, PURPLE});
            g.setCornerRadius(dp(24));
            t.setBackground(g);
        } else {
            GradientDrawable g = new GradientDrawable();
            g.setColor(CARD_HI);
            g.setCornerRadius(dp(24));
            g.setStroke(dp(1), LINE);
            t.setBackground(g);
        }
        return t;
    }
}
