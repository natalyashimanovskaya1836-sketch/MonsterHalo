package com.monsterhalo;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** 独立调色盘弹窗：不受外层 ScrollView 干扰，色轮触摸完整。 */
public class ColorPicker extends Dialog {

    public interface OnPick { void onPick(int color); }

    private final HueWheel wheel;
    private final TextView preview;
    private int curColor;

    public ColorPicker(Context ctx, int initial, OnPick cb) {
        super(ctx, android.R.style.Theme_Material_NoActionBar);
        curColor = initial;
        setTitle("调色盘");

        float d = ctx.getResources().getDisplayMetrics().density;
        int dp = (int) (d + 0.5f);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp * 24, dp * 32, dp * 24, dp * 32);
        root.setBackgroundColor(0xFF0D1119);

        TextView title = new TextView(ctx);
        title.setText("调色盘");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(20);
        title.setTypeface(null, 1);
        root.addView(title);

        preview = new TextView(ctx);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp * 54);
        plp.topMargin = dp * 14;
        root.addView(preview, plp);
        setPreview(initial);

        float[] initHsv = new float[3];
        Color.colorToHSV(initial, initHsv);
        final int[] currentVal = {Math.max(5, Math.min(100, Math.round(initHsv[2] * 100f)))};

        wheel = new HueWheel(ctx);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        wlp.topMargin = dp * 12;
        root.addView(wheel, wlp);
        wheel.setColor(initial);
        wheel.setOnHue(c -> {
            // 色轮按满明度算色相/浓淡；这里把滑块的明度还回去，
            // 否则调过明度后一碰色轮颜色就会“变亮”。
            float[] hsv = new float[3];
            Color.colorToHSV(c, hsv);
            hsv[2] = currentVal[0] / 100f;
            curColor = Color.HSVToColor(hsv);
            setPreview(curColor);
        });

        TextView valLabel = new TextView(ctx);
        valLabel.setText("明度 " + currentVal[0] + "%");
        valLabel.setTextColor(0xFF8899AA);
        valLabel.setTextSize(12);
        valLabel.setPadding(0, dp * 12, 0, 0);
        root.addView(valLabel);

        SeekBar valBar = new SeekBar(ctx);
        valBar.setMax(95);
        valBar.setProgress(currentVal[0] - 5);
        valBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                int v = p + 5;
                currentVal[0] = v;
                valLabel.setText("明度 " + v + "%");
                float[] hsv = new float[3];
                Color.colorToHSV(curColor, hsv);
                hsv[2] = v / 100f;
                curColor = Color.HSVToColor(hsv);
                wheel.setColor(curColor);
                setPreview(curColor);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(valBar);

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp * 52);
        blp.topMargin = dp * 16;
        root.addView(btnRow, blp);

        TextView cancel = new TextView(ctx);
        cancel.setText("取消");
        cancel.setTextColor(0xFF8899AA);
        cancel.setTextSize(15);
        cancel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp * 52, 1f);
        clp.rightMargin = dp * 8;
        btnRow.addView(cancel, clp);
        cancel.setOnClickListener(v -> dismiss());

        TextView ok = new TextView(ctx);
        ok.setText("确定");
        ok.setTextColor(Color.WHITE);
        ok.setTextSize(15);
        ok.setTypeface(null, 1);
        ok.setGravity(Gravity.CENTER);
        ok.setBackground(round(0xFF2A9D8F, dp * 12));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, dp * 52, 1f);
        olp.leftMargin = dp * 8;
        btnRow.addView(ok, olp);
        ok.setOnClickListener(v -> {
            if (cb != null) cb.onPick(curColor);
            dismiss();
        });

        setContentView(root);
    }

    private void setPreview(int c) {
        preview.setBackground(round(c, 14));
    }

    private static android.graphics.drawable.GradientDrawable round(int color, int r) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(r);
        return g;
    }
}
