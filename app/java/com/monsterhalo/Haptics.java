package com.monsterhalo;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

/**
 * 触觉反馈：三档力度，轻 / 中 / 重。
 *
 * 档位不是拍脑袋定的——duration 和 amplitude 都分开：
 *   LIGHT   8ms / 80   选效果、点色环、点段
 *   MEDIUM 16ms / 140  开关、试听、加段、面板展开
 *   HEAVY  28ms / 230  删除、关闭
 *
 * 尊重系统的「触感反馈」总开关；没有振幅控制的马达（转子）
 * 退化为用时长区分，不会甩 255 一刀切。
 */
public final class Haptics {

    public static final int LIGHT = 0;
    public static final int MEDIUM = 1;
    public static final int HEAVY = 2;

    private Haptics() {
    }

    public static void tap(Context c, int level) {
        try {
            int enabled = Settings.System.getInt(
                    c.getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1);
            if (enabled == 0) return;

            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;

            int ms;
            int amp;
            switch (level) {
                case HEAVY:
                    ms = 28;
                    amp = 230;
                    break;
                case MEDIUM:
                    ms = 16;
                    amp = 140;
                    break;
                default:
                    ms = 8;
                    amp = 80;
                    break;
            }

            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(ms,
                        v.hasAmplitudeControl() ? amp : 255));
            } else {
                v.vibrate(ms);
            }
        } catch (Throwable ignored) {
            // 没有马达 / 厂商限制，都不能影响点击本身
        }
    }
}
