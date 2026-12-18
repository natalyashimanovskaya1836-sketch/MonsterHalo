package com.monsterhalo;

import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * 轻量物理动效：真的按阻尼弹簧方程积分（不用 androidx，也不靠 overshoot 插值硬凑）。
 * 加速度 = -k·位移 - c·速度，每帧积分，所以按下的回弹、落位的手感是真的。
 */
public final class Fx {

    private Fx() {}

    private static final java.util.WeakHashMap<View, ValueAnimator> RUNNING = new java.util.WeakHashMap<>();

    /** 阻尼弹簧：把 view 的缩放从当前值弹到 to。同一个 view 的新动画会取消旧动画，绝不叠加。 */
    public static void springScale(final View v, float from, float to, float k, float c) {
        ValueAnimator old = RUNNING.get(v);
        if (old != null) old.cancel();
        final float[] pos = {v.getScaleX()};
        final float[] vel = {0f};
        final float dt = 1f / 60f;
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(700);
        a.addUpdateListener(an -> {
            for (int i = 0; i < 2; i++) {
                float acc = -k * (pos[0] - to) - c * vel[0];
                vel[0] += acc * dt;
                pos[0] += vel[0] * dt;
            }
            v.setScaleX(pos[0]);
            v.setScaleY(pos[0]);
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animator) {
                if (RUNNING.get(v) == a) RUNNING.remove(v);
            }
        });
        RUNNING.put(v, a);
        a.start();
    }

    /** 按下：快速收缩（硬弹簧、强阻尼）。 */
    public static void press(final View v) {
        springScale(v, 1f, 0.93f, 900f, 46f);
    }

    /** 松手：回弹（弹簧略软，有轻微过冲）。 */
    public static void release(final View v) {
        springScale(v, 0.93f, 1f, 520f, 22f);
    }

    /** 点一下的「弹跳」反馈。 */
    public static void pop(final View v) {
        springScale(v, 0.84f, 1.14f, 640f, 21f);
        v.postDelayed(() -> springScale(v, 1.14f, 1f, 430f, 25f), 120);
    }

    /** 进场：淡入 + 从下方弹性落位。 */
    public static void enter(final View v, long delay, float rise) {
        v.setAlpha(0f);
        v.setTranslationY(rise);
        v.animate().alpha(1f).setStartDelay(delay).setDuration(300)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
        v.postDelayed(() -> {
            final float[] pos = {rise};
            final float[] vel = {0f};
            final float dt = 1f / 60f;
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(900);
            a.addUpdateListener(an -> {
                for (int i = 0; i < 2; i++) {
                    float acc = -260f * pos[0] - 26f * vel[0];
                    vel[0] += acc * dt;
                    pos[0] += vel[0] * dt;
                }
                v.setTranslationY(pos[0]);
            });
            a.start();
        }, delay);
    }

    /** 文字/内容切换时的淡入淡出，避免生硬跳变。 */
    public static void fadeSwap(final View v, Runnable change) {
        v.animate().cancel();
        v.animate().alpha(0f).setDuration(80).withEndAction(() -> {
            change.run();
            v.animate().alpha(1f).setDuration(170).start();
        }).start();
    }

    /** 带一点落位感的横向冲量（给选中指示）。 */
    public static void nudge(final View v, float dx) {
        final float[] pos = {dx};
        final float[] vel = {0f};
        final float dt = 1f / 60f;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(760);
        a.addUpdateListener(an -> {
            for (int i = 0; i < 2; i++) {
                float acc = -420f * pos[0] - 30f * vel[0];
                vel[0] += acc * dt;
                pos[0] += vel[0] * dt;
            }
            v.setTranslationX(pos[0]);
        });
        a.start();
    }
}
