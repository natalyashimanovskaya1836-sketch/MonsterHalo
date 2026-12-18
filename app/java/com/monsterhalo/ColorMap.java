package com.monsterhalo;

import android.graphics.Color;

/** 色相 → 实际下发给灯的颜色。面板与输出必须共用这一套，否则看到和亮的不一致。 */
public final class ColorMap {

    /** 蓝色补偿系数；1.0 表示不做任何提升。 */
    private static double BLUE_GAMMA = 1.0;

    /** 绿色相附近，淡色时压蓝的强度（0～1）。 */
    private static final float GREEN_BLUE_SUPPRESS = 0.55f;

    private ColorMap() {}

    public static void setBlueGamma(double g) {
        if (g < 0.3) g = 0.3;
        if (g > 1.5) g = 1.5;
        BLUE_GAMMA = g;
    }

    public static double blueGamma() { return BLUE_GAMMA; }

    public static int boostBlue(int c) {
        int b = c & 0xFF;
        int nb = (int) (Math.pow(b / 255.0, BLUE_GAMMA) * 255.0 + 0.5);
        if (nb > 255) nb = 255;
        return (c & 0xFFFFFF00) | nb;
    }

    public static int hue(float deg) { return hue(deg, 1f, 1f); }

    public static int hue(float deg, float sat) { return hue(deg, sat, 1f); }

    /** deg=色相角，sat=0 淡 → 1 纯色，val=明度 0.05 暗 → 1 亮。 */
    public static int hue(float deg, float sat, float val) {
        float h = deg % 360f;
        if (h < 0) h += 360f;
        if (sat < 0f) sat = 0f;
        if (sat > 1f) sat = 1f;
        if (val < 0.05f) val = 0.05f;
        if (val > 1f) val = 1f;

        int c = boostBlue(Color.HSVToColor(new float[]{h, sat, val}));

        // 淡色时 HSV 会混入等量白，绿色相这颗蓝通道偏强，会把浅绿顶成青蓝。
        // 只对 60°~180° 的绿色相、且浓度较低时压蓝，不影响蓝色本身。
        float gw = 0f;
        if (h > 60f && h < 180f) {
            gw = 1f - Math.abs(h - 120f) / 60f;
            if (gw < 0f) gw = 0f;
        }
        int b = c & 0xFF;
        float k = 1f - gw * (1f - sat) * GREEN_BLUE_SUPPRESS;
        int nb = (int) (b * k);
        if (nb > 255) nb = 255;
        if (nb < 0) nb = 0;
        return (c & 0xFFFFFF00) | nb;
    }
}
