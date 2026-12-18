/*
 * 玩机小白，有漏洞勿喷。
 * Monster Halo 光环控制台 —— 仅限 iQOO 13（V2408A）
 * 仅验证于 Android 17 / PD2408D_A_17.2.13.3.W10，其它版本未测试。
 */
package com.monsterhalo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Monster Halo 控制台。
 *
 * 视觉：纯黑底 + 26dp 玻璃卡片，强调色走我们自己的粉→紫→青，
 * 顶部是示意后盖预览（HaloPreview），中间是总开关和效果选择，
 * 下面是多段编排时间轴。所有数值仍旧只写 SharedPreferences，
 * 执行器 halo_hook_pub 每 150ms 轮询，键名一个没改。
 */
public class MainActivity extends Activity {

    // ---- 模式表 ----
    private static final int[] EFF_MODE = {0, 1, 2, 3, 4, 5, 6, 11};
    private static final String[] EFF_NAME = {"常亮", "呼吸", "心跳", "脉冲", "闪烁", "流光", "跑马", "关闭"};
    private static final String[] EFF_DESC = {"恒亮", "明暗", "双跳", "闪光", "频闪", "相位", "绕圈", "全灭"};

    // 官方 vendor HAL 的 WorkMode 枚举共有 0–10 这 11 个编号。
    // App 里默认叫 Type 0…Type 10，名字可自定义；编号原样下发。
    private final String[] workModeNames = {
            "Type 0", "Type 1", "Type 2", "Type 3", "Type 4", "Type 5",
            "Type 6", "Type 7", "Type 8", "Type 9", "Type 10"
    };
    // 每个官方 type 可以有一份独立的四灯时序；保存后成为效果区里的自定义模块。
    private static final int[] WORK_TIMING_DEFAULT = {250, 500, 750, 1000};
    private final int[][][] workTiming = new int[11][4][5];
    private final boolean[] workTimingOn = new boolean[11];
    // 效果区模块顺序：p<mode> 是原有预设，w<type> 是自定义 Type 模块。
    private final List<String> moduleOrder = new ArrayList<String>();

    private Ui ui;
    private SharedPreferences sp;

    // ---- 状态 ----
    private final int[] cols = {0xFFFF2979, 0xFFFF0000, 0xFFFFD400, 0xFF9C27FF};
    private final int[] bright = {100, 100, 100, 100};
    private int mode = 0;
    private int lastMode = 0;
    private int periodMs = 2000;
    private int amp = 100;
    private int brightAll = 100;
    private int u18ms = 0;
    private boolean workModeOn = false;
    private int workMode = 0;
    private boolean advOpen = false;
    private boolean tourRunning = false;
    private boolean stageLoop = true;
    private boolean stagesOn = true;
    private boolean savePending = false;
    private final List<Stage> stages = new ArrayList<Stage>();

    // ---- 控件 ----
    private HaloPreview preview;
    private ToggleView power;
    private TextView previewCap;
    private LinearLayout effRow;
    private LinearLayout lampRow;
    private LinearLayout stageRow;
    private LinearLayout stageBar;
    private LinearLayout advPanel;
    private TextView speedVal;
    private TextView brightVal;
    private TextView stageOnChip;
    private TextView stageSummary;
    private TextView advToggle;
    private TextView tourBtn;
    private TextView statusText;
    private View statusDot;
    private LinearLayout connectRow;
    private TextView connectBtn;
    private AlertDialog typeDevDialog;
    private boolean starting = false;
    private Runnable tourNext;

    private final Handler uiThread = new Handler(Looper.getMainLooper());
    private long lastTick = 0;

    static class Stage {
        int mode;
        int color;
        int ms;

        Stage(int m, int c, int t) {
            mode = m;
            color = c;
            ms = t;
        }
    }

    // ---------------- 生命周期 ----------------

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        sp = getSharedPreferences("halo", 0);
        load();
        buildUi();
        refreshAll();
        uiThread.postDelayed(statusTick, 800);
    }

    @Override
    protected void onPause() {
        stopTour();
        super.onPause();
    }

    @Override
    protected void onStop() {
        flushSave();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        stopTour();
        if (tourNext != null) { uiThread.removeCallbacks(tourNext); tourNext = null; }
        flushSave();
        uiThread.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---------------- 界面搭建 ----------------

    /** 按下缩放 + 松手回弹 + 震动。OnTouchListener 返回 false，不影响原来的点击逻辑。 */
    private void attachTap(final View v, final int level) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    Fx.press(view);
                } else if (a == MotionEvent.ACTION_UP) {
                    Fx.release(view);
                    Haptics.tap(MainActivity.this, level);
                } else if (a == MotionEvent.ACTION_CANCEL) {
                    Fx.release(view);
                }
                return false;
            }
        });
    }

    /** 滑杆拖动时的轻震，70ms 节流，避免滴滴滴。 */
    private void tick() {
        long now = System.currentTimeMillis();
        if (now - lastTick < 70) return;
        lastTick = now;
        Haptics.tap(this, Haptics.LIGHT);
    }

    /** 未连接时显示的提示条 + 一键启动按钮。 */
    private View connectBar() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(ui.round(0xFF1B1B21, 22));
        row.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(ui.text("执行器未连接", 12f, Ui.SUB));
        texts.addView(ui.text("请到面具里允许本应用", 10.5f, Ui.FAINT));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        connectBtn = ui.chip("一键启动", true);
        connectBtn.setTextSize(12f);
        connectBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startHook();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, ui.dp(36));
        row.addView(connectBtn, blp);

        connectRow = row;
        row.setVisibility(View.GONE);
        return row;
    }

    /** 一键启动前检查机型和系统版本；不支持的机型直接拒绝，旧/新系统弹窗确认后仍可尝试。 */
    private void startHook() {
        if (starting) return;
        String model = Build.MODEL == null ? "" : Build.MODEL;
        if (!model.toUpperCase().contains("V2408A")) {
            new AlertDialog.Builder(this)
                    .setTitle("不支持的机型")
                    .setMessage("只支持 iQOO 13（V2408A）。\n当前机型：" + model + "\n已取消启动。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        String release = Build.VERSION.RELEASE == null ? "?" : Build.VERSION.RELEASE;
        if (!release.startsWith("17")) {
            new AlertDialog.Builder(this)
                    .setTitle("系统版本不匹配")
                    .setMessage("当前是 Android " + release + "。\n只实测过 Android 17 / PD2408D_A_17.2.13.3.W10，继续可能不会成功。\n仍要尝试吗？")
                    .setPositiveButton("继续", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            reallyStartHook();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        reallyStartHook();
    }

    /** 机型/版本检查通过后，真正用 root 部署并启动执行器。 */
    private void reallyStartHook() {
        if (starting) return;
        starting = true;
        connectBtn.setText("启动中…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String r = RootHook.start(MainActivity.this);
                uiThread.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        starting = false;
                        connectBtn.setText("一键启动");
                        Toast.makeText(MainActivity.this, r, Toast.LENGTH_SHORT).show();
                        uiThread.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                updateStatusUi();
                            }
                        }, 1500);
                    }
                });
            }
        }).start();
    }

    private void stopHook() {
        if (starting) return;
        starting = true;
        Toast.makeText(this, "正在停止执行器…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String r = RootHook.stop();
                uiThread.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        starting = false;
                        Toast.makeText(MainActivity.this, r, Toast.LENGTH_SHORT).show();
                        if (r.startsWith("已停止")) {
                            File f = statusFile();
                            if (f != null) f.delete();
                            updateStatusUi();
                        }
                    }
                });
            }
        }).start();
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        sv.setVerticalScrollBarEnabled(false);
        sv.setFillViewport(false);
        if (Build.VERSION.SDK_INT >= 35) {
            // Android 15+ 的 targetSdk 35+ 会强制 edge-to-edge，自己把状态栏/导航栏让出来。
            sv.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return insets;
                }
            });
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(ui.dp(18), ui.dp(30), ui.dp(18), ui.dp(36));
        sv.addView(root, new ViewGroup.LayoutParams(-1, -2));

        root.addView(header(), ui.lp(-1, -2, 0, 18));

        TextView redeployBtn = ui.chip("重装 / 重启执行器", true);
        redeployBtn.setTextSize(13f);
        redeployBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startHook();
            }
        });
        attachTap(redeployBtn, Haptics.MEDIUM);
        root.addView(redeployBtn, ui.lp(-1, ui.dp(48), 0, 10));

        root.addView(connectBar(), ui.lp(-1, -2, 0, 10));
        root.addView(previewCard(), ui.lp(-1, -2, 0, 8));
        previewCap = ui.text("", 12f, Ui.SUB);
        previewCap.setGravity(Gravity.CENTER);
        root.addView(previewCap, ui.lp(-1, -2, 0, 12));
        root.addView(powerCard(), ui.lp(-1, -2, 0, 12));
        root.addView(effectCard(), ui.lp(-1, -2, 0, 12));
        root.addView(stageCard(), ui.lp(-1, -2, 0, 12));

        tourBtn = ui.chip("试听全部效果", false);
        tourBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleTour();
            }
        });
        attachTap(tourBtn, Haptics.MEDIUM);
        root.addView(tourBtn, ui.lp(-1, ui.dp(50), 0, 10));

        advToggle = ui.chip("高级参数  ›", false);
        advToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                advOpen = !advOpen;
                advPanel.setVisibility(advOpen ? View.VISIBLE : View.GONE);
                advToggle.setText(advOpen ? "高级参数  ⌄" : "高级参数  ›");
            }
        });
        attachTap(advToggle, Haptics.MEDIUM);
        root.addView(advToggle, ui.lp(-1, ui.dp(50), 0, 0));

        advPanel = new LinearLayout(this);
        advPanel.setOrientation(LinearLayout.VERTICAL);
        advPanel.setVisibility(View.GONE);
        advPanel.setPadding(0, ui.dp(14), 0, 0);
        root.addView(advPanel, ui.lp(-1, -2, 0, 0));
        buildAdvanced();

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setGravity(Gravity.CENTER);
        TextView ft0 = ui.text("仅适用于 iQOO 13（V2408A）", 11f, Ui.FAINT);
        ft0.setGravity(Gravity.CENTER);
        foot.addView(ft0);

        TextView ft1 = ui.text("仅在 Android 17 / PD2408D_A_17.2.13.3.W10 测试过，其余系统版本不保证", 10f, Ui.FAINT);
        ft1.setGravity(Gravity.CENTER);
        foot.addView(ft1, ui.lp(-1, -2, 3, 0));

        TextView ft = ui.text("灯效由后盖硬件直驱，App 只下参数", 10.5f, Ui.FAINT);
        ft.setGravity(Gravity.CENTER);
        foot.addView(ft, ui.lp(-1, -2, 3, 0));
        root.addView(foot, ui.lp(-1, -2, 22, 0));

        setContentView(sv);
    }

    private View header() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(2), 0, ui.dp(2), 0);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        TextView t = ui.text("Monster Halo", 31f, Ui.TEXT);
        t.setTypeface(Ui.BLACK);
        t.setLetterSpacing(-0.02f);
        Ui.gradient(t, new int[]{Ui.PINK, Ui.PURPLE, Ui.CYAN});
        left.addView(t);

        TextView sub = ui.text("iQOO 13 · 把光环的控制权还给用户", 11.5f, Ui.SUB);
        sub.setLetterSpacing(0.04f);
        left.addView(sub, ui.lp(-2, -2, 3, 0));

        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable cg = new GradientDrawable();
        cg.setColor(0xFF14141A);
        cg.setCornerRadius(ui.dp(20));
        cg.setStroke(ui.dp(1), Ui.LINE);
        chip.setBackground(cg);
        chip.setPadding(ui.dp(10), ui.dp(6), ui.dp(12), ui.dp(6));

        statusDot = new View(this);
        setDotColor(Ui.FAINT);
        chip.addView(statusDot, new LinearLayout.LayoutParams(ui.dp(7), ui.dp(7)));

        statusText = ui.text("连接", 11f, Ui.SUB);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(-2, -2);
        stp.leftMargin = ui.dp(6);
        chip.addView(statusText, stp);

        row.addView(chip);
        return row;
    }

    private View previewCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ui.cardBg());
        card.setClipToOutline(true);

        preview = new HaloPreview(this);
        preview.setOnLamp(new HaloPreview.OnLamp() {
            @Override
            public void onLamp(int i) {
                pickColor(i);
            }
        });
        card.addView(preview, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private View powerCard() {
        LinearLayout card = ui.card();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(ui.title("光环", 16.5f, Ui.TEXT));
        left.addView(ui.sub("点亮后盖 Monster Halo"), ui.lp(-2, -2, 3, 0));
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

        power = new ToggleView(this);
        power.setChecked(mode != 11);
        power.setOnChange(new ToggleView.OnChange() {
            @Override
            public void on(boolean on) {
                if (on) {
                    mode = lastMode;
                } else {
                    stopTour();
                    if (mode != 11) lastMode = mode;
                    mode = 11;
                }
                save();
                refreshAll();
            }
        });
        attachTap(power, Haptics.MEDIUM);
        row.addView(power);

        card.addView(row);
        return card;
    }

    private View effectCard() {
        LinearLayout card = ui.card();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(ui.label("效果"), new LinearLayout.LayoutParams(0, -2, 1f));
        effCurrent = ui.text("", 12.5f, Ui.PINK);
        effCurrent.setTypeface(Ui.MEDIUM);
        head.addView(effCurrent);
        card.addView(head);

        effRow = new LinearLayout(this);
        effRow.setOrientation(LinearLayout.VERTICAL);
        card.addView(effRow, ui.lp(-1, -2, 10, 0));
        buildEffects();

        TextView plus = ui.text("+", 24f, Ui.SUB);
        plus.setGravity(Gravity.CENTER);
        plus.setTypeface(Ui.MEDIUM);
        plus.setContentDescription("官方 type 0 到 10");
        GradientDrawable plusBg = new GradientDrawable();
        plusBg.setColor(0xFF17171C);
        plusBg.setCornerRadius(ui.dp(14));
        plusBg.setStroke(ui.dp(1), Ui.LINE);
        plus.setBackground(plusBg);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTypeDev();
            }
        });
        attachTap(plus, Haptics.MEDIUM);
        card.addView(plus, ui.lp(-1, ui.dp(46), 8, 0));

        TextView moduleHint = ui.text("长按模块可移动 / 删除", 10f, Ui.FAINT);
        moduleHint.setGravity(Gravity.CENTER);
        card.addView(moduleHint, ui.lp(-1, -2, 6, 0));

        card.addView(ui.divider());

        LinearLayout sHead = new LinearLayout(this);
        sHead.setOrientation(LinearLayout.HORIZONTAL);
        sHead.setGravity(Gravity.CENTER_VERTICAL);
        sHead.addView(ui.label("速度"), new LinearLayout.LayoutParams(0, -2, 1f));
        speedVal = ui.text("", 12.5f, Ui.SUB);
        sHead.addView(speedVal);
        card.addView(sHead);

        SeekBar speed = ui.slider(9700, Math.max(0, Math.min(9700, periodMs - 300)));
        speed.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (fromUser) tick();
                periodMs = progress + 300;
                speedVal.setText(speedLabel());
                if (preview != null) preview.setState(cols, bright, mode, periodMs);
                if (previewCap != null) previewCap.setText(capText());
                save();
            }
        });
        card.addView(speed, ui.lp(-1, -2, 8, 0));

        card.addView(ui.divider());

        LinearLayout cHead = new LinearLayout(this);
        cHead.setOrientation(LinearLayout.HORIZONTAL);
        cHead.setGravity(Gravity.CENTER_VERTICAL);
        cHead.addView(ui.label("颜色"), new LinearLayout.LayoutParams(0, -2, 1f));
        cHead.addView(ui.text("四灯独立", 12.5f, Ui.SUB));
        card.addView(cHead);

        lampRow = new LinearLayout(this);
        lampRow.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(lampRow, ui.lp(-1, -2, 14, 0));

        TextView same = ui.chip("四灯同色", false);
        same.setTextSize(12.5f);
        same.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                for (int i = 1; i < 4; i++) cols[i] = cols[0];
                refreshAll();
                save();
            }
        });
        LinearLayout.LayoutParams sameLp = new LinearLayout.LayoutParams(-2, ui.dp(38));
        sameLp.topMargin = ui.dp(12);
        attachTap(same, Haptics.LIGHT);
        card.addView(same, sameLp);

        card.addView(ui.divider());

        LinearLayout bHead = new LinearLayout(this);
        bHead.setOrientation(LinearLayout.HORIZONTAL);
        bHead.setGravity(Gravity.CENTER_VERTICAL);
        bHead.addView(ui.label("亮度"), new LinearLayout.LayoutParams(0, -2, 1f));
        brightVal = ui.text("", 12.5f, Ui.SUB);
        bHead.addView(brightVal);
        card.addView(bHead);

        SeekBar bs = ui.slider(99, Math.max(0, Math.min(99, brightAll - 1)));
        bs.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (fromUser) tick();
                brightAll = progress + 1;
                for (int i = 0; i < 4; i++) bright[i] = brightAll;
                if (brightVal != null) brightVal.setText(brightAll + "%");
                if (preview != null) preview.setState(cols, bright, mode, periodMs);
                save();
            }
        });
        card.addView(bs, ui.lp(-1, -2, 8, 0));

        return card;
    }

    /** 点“+”进入开发界面：先选官方 Type，再进入统一的模块编辑/保存。 */
    private void showTypeDev() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(6));

        TextView notice = ui.text(
                "这是从官方接口里扒出来的所有 type。开发者没有逐一试过，可以自行探索。\n"
                        + "由于驱动问题，不同的 type 接口可能表现出一样的效果。\n"
                        + "点一个 Type 设置名称和时序，最后点保存生成模块。",
                11.5f, Ui.SUB);
        notice.setLineSpacing(0, 1.1f);
        notice.setBackground(ui.round(0xFF1B1B21, 14));
        notice.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        box.addView(notice);

        for (int t = 0; t <= 10; t++) {
            final int type = t;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(12), ui.dp(9), ui.dp(8), ui.dp(9));
            row.setBackground(cellBg(workModeOn && workMode == type));

            TextView num = ui.text(String.valueOf(type), 13f, Ui.SUB);
            num.setTypeface(Ui.MEDIUM);
            num.setGravity(Gravity.CENTER);
            row.addView(num, new LinearLayout.LayoutParams(ui.dp(28), -2));

            TextView name = ui.text(workModeName(type), 13.5f, Ui.TEXT);
            name.setTypeface(Ui.MEDIUM);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView action = ui.text(workTimingOn[type] ? "编辑" : "设置", 11.5f, Ui.SUB);
            action.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(7));
            row.addView(action);

            attachTap(row, Haptics.LIGHT);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    editWorkModule(type);
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = ui.dp(6);
            box.addView(row, lp);
        }

        ScrollView sv = new ScrollView(this);
        sv.addView(box, new ViewGroup.LayoutParams(-1, -2));
        final AlertDialog dev = new AlertDialog.Builder(this)
                .setTitle("开发 · 官方 Type")
                .setView(sv)
                .setNegativeButton("关闭", null)
                .setNeutralButton("恢复默认模块", null)
                .create();
        typeDevDialog = dev;
        dev.show();
        dev.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                if (typeDevDialog == dev) typeDevDialog = null;
            }
        });
        dev.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        confirmRestoreModules();
                    }
                });
    }

    /** 选中一个官方 type，交给执行器原样下发。 */
    private void applyWorkMode(int type) {
        stopTour();
        pauseStagesForManual();
        if (mode == 11) mode = lastMode;
        workMode = type;
        workModeOn = true;
        save();
        refreshAll();
    }

    private String workModeName(int type) {
        if (type < 0 || type > 10) return "Type 0";
        String n = workModeNames[type];
        if (n == null || n.trim().length() == 0) return "Type " + type;
        return n.trim();
    }

    private String workModeLabel() {
        String n = workModeName(workMode);
        String d = "Type " + workMode;
        return n.equals(d) ? d : d + " · " + n;
    }

    private void initWorkTimingDefaults() {
        for (int t = 0; t <= 10; t++) {
            for (int lamp = 0; lamp < 4; lamp++) {
                for (int j = 0; j < 4; j++) {
                    workTiming[t][lamp][j] = WORK_TIMING_DEFAULT[lamp];
                }
                workTiming[t][lamp][4] = 0;
            }
            workTimingOn[t] = false;
        }
    }

    private String formatLampTiming(int[] t) {
        return t[0] + "," + t[1] + "," + t[2] + "," + t[3] + "," + t[4];
    }

    private String formatWorkTiming(int type) {
        StringBuilder sb = new StringBuilder();
        for (int lamp = 0; lamp < 4; lamp++) {
            if (lamp > 0) sb.append(';');
            sb.append(formatLampTiming(workTiming[type][lamp]));
        }
        return sb.toString();
    }

    private boolean parseLampTiming(String s, int[] out) {
        if (s == null) return false;
        String[] f = s.trim().split("\\s*,\\s*");
        if (f.length != 5) return false;
        try {
            for (int i = 0; i < 5; i++) {
                int v = Integer.parseInt(f[i]);
                if (v < 0 || v > 60000) return false;
                out[i] = v;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean parseWorkTiming(String s, int[][] out) {
        if (s == null) return false;
        String[] rows = s.trim().split(";");
        if (rows.length != 4) return false;
        for (int lamp = 0; lamp < 4; lamp++) {
            if (!parseLampTiming(rows[lamp], out[lamp])) return false;
        }
        return true;
    }

    /** 每个官方 type 一份四灯时序；保存后刷新效果区，同 type 只保留一个模块。 */
    private int timingSliderMs(int progress) {
        return (progress + 1) * 50;
    }

    private int timingMsToProgress(int ms) {
        int v = Math.max(50, Math.min(10000, ms));
        return Math.max(0, Math.min(199, (v + 25) / 50 - 1));
    }

    private String timingSeconds(int ms) {
        return String.format("%.2f 秒", ms / 1000f);
    }

    /** 统一的模块编辑：名称、四灯滑块都可以不改，最后点一次保存才生成/更新模块。 */
    private void editWorkModule(final int type) {
        final AlertDialog dev = typeDevDialog;
        final boolean hadModule = workTimingOn[type];

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(4));

        TextView help = ui.text(
                "时序就是每颗灯亮灭变化的快慢：滑块往左更快，往右更慢。"
                        + "四灯不同会前后错开，看起来像流动/拖尾；相同会一起变。\n"
                        + "实际观感还跟 Type 有关；名称留空就继续用 Type N。",
                11.5f, Ui.SUB);
        help.setLineSpacing(0, 1.1f);
        help.setBackground(ui.round(0xFF1B1B21, 14));
        help.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        box.addView(help);

        box.addView(ui.text("模块名称", 11.5f, Ui.SUB), ui.lp(-1, -2, 12, 0));
        final EditText nameInput = new EditText(this);
        nameInput.setSingleLine(true);
        nameInput.setText(workModeName(type));
        nameInput.setSelectAllOnFocus(true);
        nameInput.setHint("Type " + type);
        nameInput.setHintTextColor(Ui.FAINT);
        nameInput.setTextSize(14f);
        nameInput.setTextColor(Ui.TEXT);
        nameInput.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8));
        nameInput.setBackground(ui.round(0xFF17171C, 10));
        box.addView(nameInput, ui.lp(-1, -2, 4, 0));

        box.addView(ui.text("四灯时序", 11.5f, Ui.SUB), ui.lp(-1, -2, 12, 0));
        final int[] values = new int[4];
        for (int lamp = 0; lamp < 4; lamp++) {
            final int li = lamp;
            int initial = timingSliderMs(timingMsToProgress(workTiming[type][lamp][0]));
            values[lamp] = initial;

            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = ui.text("灯 " + (lamp + 1), 13f, Ui.TEXT);
            label.setTypeface(Ui.MEDIUM);
            titleRow.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
            final TextView value = ui.text(timingSeconds(initial), 12.5f, Ui.PINK);
            titleRow.addView(value);
            box.addView(titleRow, ui.lp(-1, -2, 8, 0));

            SeekBar slider = ui.slider(199, timingMsToProgress(initial));
            slider.setOnSeekBarChangeListener(new SimpleSeek() {
                @Override
                public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                    int ms = timingSliderMs(progress);
                    values[li] = ms;
                    value.setText(timingSeconds(ms));
                    if (fromUser) tick();
                }
            });
            box.addView(slider, ui.lp(-1, -2, 2, 0));
        }

        ScrollView sv = new ScrollView(this);
        sv.addView(box, new ViewGroup.LayoutParams(-1, -2));
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Type " + type + " 模块")
                .setView(sv)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null);
        if (hadModule) b.setNeutralButton("移除模块", null);
        final AlertDialog d = b.create();
        d.show();
        // 名称框默认聚焦但不弹键盘，先让用户看到四灯滑块。
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);

        if (hadModule) {
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            boolean active = isModuleActive("w" + type);
                            workTimingOn[type] = false;
                            moduleOrder.remove("w" + type);
                            if (active) selectFallbackModule();
                            save();
                            refreshAll();
                            Toast.makeText(MainActivity.this, "已移除模块", Toast.LENGTH_SHORT).show();
                            d.dismiss();
                            closeTypeDev(dev);
                        }
                    });
        }
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String n = nameInput.getText().toString().trim();
                        if (n.length() == 0) n = "Type " + type;
                        if (n.length() > 20) {
                            Toast.makeText(MainActivity.this, "名称最多 20 个字",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        for (int lamp = 0; lamp < 4; lamp++) {
                            for (int j = 0; j < 4; j++) {
                                workTiming[type][lamp][j] = values[lamp];
                            }
                            workTiming[type][lamp][4] = 0;
                        }
                        workModeNames[type] = n;
                        workTimingOn[type] = true;
                        if (!moduleOrder.contains("w" + type)) {
                            moduleOrder.add("w" + type);
                        }
                        applyWorkMode(type);
                        Toast.makeText(MainActivity.this,
                                (hadModule ? "已更新并应用模块：" : "已添加并应用模块：") + n,
                                Toast.LENGTH_SHORT).show();
                        d.dismiss();
                        closeTypeDev(dev);
                    }
                });
    }

    private void closeTypeDev(AlertDialog dev) {
        if (dev == null) return;
        dev.dismiss();
        if (typeDevDialog == dev) typeDevDialog = null;
    }

    private View stageCard() {
        LinearLayout card = ui.card();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(ui.label("多段编排"), new LinearLayout.LayoutParams(0, -2, 1f));

        stageOnChip = ui.text(stagesOn ? "多段 · 开" : "多段 · 关", 12f, Ui.SUB);
        stageOnChip.setBackground(ui.round(0xFF1B1B21, 14));
        stageOnChip.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
        stageOnChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean turningOn = !stagesOn;
                if (turningOn && workModeOn) {
                    workModeOn = false;
                    Toast.makeText(MainActivity.this, "已退出官方类型覆盖", Toast.LENGTH_SHORT).show();
                }
                stagesOn = turningOn;
                if (stagesOn) stopTour();
                save();
                refreshAll();
            }
        });
        attachTap(stageOnChip, Haptics.LIGHT);
        LinearLayout.LayoutParams stageOnLp = new LinearLayout.LayoutParams(-2, -2);
        stageOnLp.leftMargin = ui.dp(6);
        head.addView(stageOnChip, stageOnLp);

        final TextView loop = ui.text(stageLoop ? "循环 · 开" : "循环 · 关", 12f, Ui.SUB);
        loop.setBackground(ui.round(0xFF1B1B21, 14));
        loop.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
        loop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stageLoop = !stageLoop;
                loop.setText(stageLoop ? "循环 · 开" : "循环 · 关");
                save();
            }
        });
        attachTap(loop, Haptics.LIGHT);
        head.addView(loop);
        card.addView(head);

        stageBar = new LinearLayout(this);
        stageBar.setOrientation(LinearLayout.HORIZONTAL);
        stageBar.setBackground(ui.round(0xFF1B1B21, 6));
        card.addView(stageBar, ui.lp(-1, ui.dp(12), 12, 0));

        stageSummary = ui.text("", 12f, Ui.SUB);
        card.addView(stageSummary, ui.lp(-1, -2, 10, 0));

        stageRow = new LinearLayout(this);
        stageRow.setOrientation(LinearLayout.VERTICAL);
        card.addView(stageRow, ui.lp(-1, -2, 8, 0));

        TextView add = ui.chip("+ 添加一段", false);
        add.setTextSize(12.5f);
        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (stages.size() >= 8) return;
                stopTour();
                stages.add(new Stage(1, cols[0], 2000));
                stagesOn = true;
                workModeOn = false;
                save();
                refreshAll();
            }
        });
        attachTap(add, Haptics.MEDIUM);
        card.addView(add, ui.lp(-1, ui.dp(40), 10, 0));

        buildStages();
        return card;
    }

    private void buildAdvanced() {
        advPanel.removeAllViews();
        LinearLayout card = ui.card();
        card.addView(ui.eyebrow("硬件参数"));
        advPanel.addView(card);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(ui.label("周期微调"), new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView pv = ui.text(periodMs + " ms", 12.5f, Ui.SUB);
        head.addView(pv);
        card.addView(head, ui.lp(-1, -2, 12, 0));

        SeekBar s = ui.slider(9700, Math.max(0, Math.min(9700, periodMs - 300)));
        s.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                periodMs = progress + 300;
                pv.setText(periodMs + " ms");
                speedVal.setText(speedLabel());
                if (preview != null) preview.setState(cols, bright, mode, periodMs);
                if (previewCap != null) previewCap.setText(capText());
                save();
            }
        });
        card.addView(s, ui.lp(-1, -2, 8, 0));

        LinearLayout h2 = new LinearLayout(this);
        h2.setOrientation(LinearLayout.HORIZONTAL);
        h2.setGravity(Gravity.CENTER_VERTICAL);
        h2.addView(ui.label("u18 叠加"), new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView uv = ui.text(u18ms + " ms", 12.5f, Ui.SUB);
        h2.addView(uv);
        card.addView(h2, ui.lp(-1, -2, 16, 0));

        TextView note = ui.text("叠加进芯片周期，调大会拖慢一轮。", 11f, Ui.FAINT);
        card.addView(note, ui.lp(-1, -2, 4, 0));

        SeekBar s2 = ui.slider(3000, Math.max(0, Math.min(3000, u18ms)));
        s2.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                u18ms = progress;
                uv.setText(u18ms + " ms");
                save();
            }
        });
        card.addView(s2, ui.lp(-1, -2, 8, 0));

        TextView stopBtn = ui.chip("停止执行器（归还系统控制）", false);
        stopBtn.setTextSize(12.5f);
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("停止执行器")
                        .setMessage("停止后系统灯光服务接管；灯可能停在当前状态，建议先关闭光环。\n再次使用请点「一键启动」。\n继续？")
                        .setPositiveButton("停止", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                stopHook();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        attachTap(stopBtn, Haptics.MEDIUM);
        advPanel.addView(stopBtn, ui.lp(-1, ui.dp(42), 0, 0));
    }

    // ---------------- 模块顺序与管理 ----------------

    private int presetModeOf(String token) {
        if (token == null || token.length() < 2 || token.charAt(0) != 'p') return -1;
        try {
            int m = Integer.parseInt(token.substring(1));
            for (int v : EFF_MODE) if (v == m) return m;
        } catch (Exception ignored) {
        }
        return -1;
    }

    private int customTypeOf(String token) {
        if (token == null || token.length() < 2 || token.charAt(0) != 'w') return -1;
        try {
            int t = Integer.parseInt(token.substring(1));
            if (t >= 0 && t <= 10) return t;
        } catch (Exception ignored) {
        }
        return -1;
    }

    private boolean isValidModuleToken(String token) {
        return presetModeOf(token) >= 0 || customTypeOf(token) >= 0;
    }

    private String moduleName(String token) {
        int m = presetModeOf(token);
        if (m >= 0) return EFF_NAME[idxOf(m)];
        int t = customTypeOf(token);
        if (t >= 0) return workModeName(t);
        return "";
    }

    private void loadModuleOrder() {
        moduleOrder.clear();
        if (sp.contains("module_order")) {
            String order = sp.getString("module_order", "");
            if (order != null && order.length() > 0) {
                for (String token : order.split(",")) {
                    token = token.trim();
                    if (!isValidModuleToken(token) || moduleOrder.contains(token)) continue;
                    moduleOrder.add(token);
                }
            }
        } else {
            for (int m : EFF_MODE) moduleOrder.add("p" + m);
        }
        for (int i = moduleOrder.size() - 1; i >= 0; i--) {
            int t = customTypeOf(moduleOrder.get(i));
            if (t >= 0 && !workTimingOn[t]) moduleOrder.remove(i);
        }
        for (int t = 0; t <= 10; t++) {
            if (workTimingOn[t] && !moduleOrder.contains("w" + t)) moduleOrder.add("w" + t);
        }
    }

    private void restoreDefaultModules() {
        moduleOrder.clear();
        for (int m : EFF_MODE) moduleOrder.add("p" + m);
        for (int t = 0; t <= 10; t++) {
            if (workTimingOn[t]) moduleOrder.add("w" + t);
        }
        save();
        refreshAll();
    }

    private void confirmRestoreModules() {
        new AlertDialog.Builder(this)
                .setTitle("恢复默认模块")
                .setMessage("恢复 8 个预设模块并重置模块顺序？自定义模块会保留。")
                .setPositiveButton("恢复", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        restoreDefaultModules();
                        Toast.makeText(MainActivity.this, "已恢复默认模块", Toast.LENGTH_SHORT).show();
                        if (typeDevDialog != null) {
                            typeDevDialog.dismiss();
                            typeDevDialog = null;
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private boolean isModuleActive(String token) {
        int t = customTypeOf(token);
        if (t >= 0) return workModeOn && workMode == t;
        int m = presetModeOf(token);
        return m >= 0 && !workModeOn && mode == m;
    }

    private void selectFallbackModule() {
        if (mode == 11) {
            workModeOn = false;
            return;
        }
        for (int i = 0; i < moduleOrder.size(); i++) {
            String token = moduleOrder.get(i);
            int m = presetModeOf(token);
            if (m >= 0) {
                if (m == 11) continue;
                workModeOn = false;
                mode = m;
                lastMode = m;
                return;
            }
            int t = customTypeOf(token);
            if (t >= 0) {
                workModeOn = true;
                workMode = t;
                return;
            }
        }
        workModeOn = false;
        mode = 11;
    }

    private void deleteModuleToken(String token) {
        if (!moduleOrder.remove(token)) return;
        int t = customTypeOf(token);
        boolean active = isModuleActive(token);
        if (t >= 0) workTimingOn[t] = false;
        if (active) selectFallbackModule();
        save();
        refreshAll();
    }

    private void confirmDeleteModule(final String token, final String name) {
        new AlertDialog.Builder(this)
                .setTitle("删除模块")
                .setMessage("确定删除「" + name + "」？")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        deleteModuleToken(token);
                        Toast.makeText(MainActivity.this, "已删除模块", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showModuleActions(final String token) {
        final String name = moduleName(token);
        final String[] items = {"上移", "下移", "移到最前", "移到最后", "删除"};
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int idx = moduleOrder.indexOf(token);
                        if (idx < 0) return;
                        if (which == 0) {
                            if (idx == 0) {
                                Toast.makeText(MainActivity.this, "已经在最前", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            moduleOrder.set(idx, moduleOrder.get(idx - 1));
                            moduleOrder.set(idx - 1, token);
                        } else if (which == 1) {
                            if (idx >= moduleOrder.size() - 1) {
                                Toast.makeText(MainActivity.this, "已经在最后", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            moduleOrder.set(idx, moduleOrder.get(idx + 1));
                            moduleOrder.set(idx + 1, token);
                        } else if (which == 2) {
                            if (idx == 0) return;
                            moduleOrder.remove(idx);
                            moduleOrder.add(0, token);
                        } else if (which == 3) {
                            if (idx >= moduleOrder.size() - 1) return;
                            moduleOrder.remove(idx);
                            moduleOrder.add(token);
                        } else if (which == 4) {
                            confirmDeleteModule(token, name);
                            return;
                        }
                        save();
                        refreshAll();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 效果网格 ----------------

    private TextView effCurrent;

    private void buildEffects() {
        effRow.removeAllViews();
        int per = 4;
        List<String> tokens = new ArrayList<String>();
        for (int i = 0; i < moduleOrder.size(); i++) {
            String token = moduleOrder.get(i);
            int customType = customTypeOf(token);
            if (customType >= 0 && !workTimingOn[customType]) continue;
            if (isValidModuleToken(token)) tokens.add(token);
        }
        int total = tokens.size();
        int rows = (total + per - 1) / per;
        for (int r = 0; r < rows; r++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < per; c++) {
                int idx = r * per + c;
                if (idx >= total) {
                    View blank = new View(this);
                    LinearLayout.LayoutParams lp =
                            new LinearLayout.LayoutParams(0, ui.dp(60), 1f);
                    int m = ui.dp(3);
                    lp.setMargins(m, m, m, m);
                    line.addView(blank, lp);
                    continue;
                }

                final String cellToken = tokens.get(idx);
                int presetMode = presetModeOf(cellToken);
                boolean custom = presetMode < 0;
                int customType = custom ? customTypeOf(cellToken) : -1;
                final int cellMode = custom ? 100 + customType : presetMode;
                String cellName = custom ? workModeName(customType) : EFF_NAME[idxOf(presetMode)];
                String cellDesc = custom ? "自定义" : EFF_DESC[idxOf(presetMode)];

                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(ui.dp(2), ui.dp(9), ui.dp(2), ui.dp(8));
                cell.setTag(Integer.valueOf(cellMode));

                TextView n = ui.text(cellName, 13f, Ui.TEXT);
                n.setTypeface(Ui.MEDIUM);
                n.setGravity(Gravity.CENTER);
                cell.addView(n);

                TextView d = ui.text(cellDesc, 9.5f, Ui.FAINT);
                d.setGravity(Gravity.CENTER);
                cell.addView(d, ui.lp(-2, -2, 3, 0));

                attachTap(cell, cellMode == 11 ? Haptics.HEAVY : Haptics.LIGHT);
                cell.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        Haptics.tap(MainActivity.this, Haptics.HEAVY);
                        showModuleActions(cellToken);
                        return true;
                    }
                });
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (cellMode >= 100) {
                            applyWorkMode(cellMode - 100);
                        } else {
                            stopTour();
                            pauseStagesForManual();
                            workModeOn = false;
                            mode = cellMode;
                            if (mode != 11) lastMode = mode;
                            save();
                            refreshAll();
                        }
                    }
                });

                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(0, ui.dp(60), 1f);
                int m = ui.dp(3);
                lp.setMargins(m, m, m, m);
                line.addView(cell, lp);
            }
            effRow.addView(line);
        }
        refreshEffects();
    }

    private GradientDrawable cellBg(boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(ui.dp(16));
        if (on) {
            g.setColors(new int[]{0x33FF3D8B, 0x33A05CFF});
            g.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            g.setStroke(ui.dp(1.4f), Ui.PINK);
        } else {
            g.setColor(0xFF17171C);
            g.setStroke(ui.dp(1), 0x0AFFFFFF);
        }
        return g;
    }

    private void refreshEffects() {
        if (effRow == null) return;
        for (int r = 0; r < effRow.getChildCount(); r++) {
            LinearLayout line = (LinearLayout) effRow.getChildAt(r);
            for (int c = 0; c < line.getChildCount(); c++) {
                View child = line.getChildAt(c);
                if (!(child instanceof LinearLayout)) continue;
                LinearLayout cell = (LinearLayout) child;
                Object tag = cell.getTag();
                if (!(tag instanceof Integer)) continue;
                int cellMode = ((Integer) tag).intValue();
                boolean on;
                if (cellMode >= 100) {
                    on = workModeOn && mode != 11 && workMode == cellMode - 100;
                } else {
                    on = !workModeOn && cellMode == mode;
                }
                cell.setBackground(cellBg(on));
                TextView n = (TextView) cell.getChildAt(0);
                n.setTextColor(on ? 0xFFFFFFFF : Ui.TEXT);
            }
        }
        if (effCurrent != null) {
            if (mode == 11) {
                effCurrent.setText("已关闭");
            } else if (workModeOn) {
                effCurrent.setText(workModeLabel());
            } else {
                effCurrent.setText(EFF_NAME[idxOf(mode)]);
            }
        }
    }

    // ---------------- 色环 ----------------

    private void buildLamps() {
        lampRow.removeAllViews();
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout wrap = new LinearLayout(this);
            wrap.setGravity(Gravity.CENTER);
            TextView dot = ui.lampDot(i, cols[i], false);
            dot.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickColor(idx);
                }
            });
            attachTap(wrap, Haptics.LIGHT);
            wrap.addView(dot, new LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)));
            lampRow.addView(wrap, new LinearLayout.LayoutParams(0, ui.dp(50), 1f));
        }
    }

    private void refreshLamps() {
        if (lampRow == null) return;
        buildLamps();
    }

    private void pickColor(final int i) {
        new ColorPicker(this, cols[i], new ColorPicker.OnPick() {
            @Override
            public void onPick(int c) {
                cols[i] = c;
                refreshAll();
                save();
            }
        }).show();
    }

    // ---------------- 多段 ----------------

    private void buildStages() {
        stageBar.removeAllViews();
        stageRow.removeAllViews();

        if (stages.isEmpty()) {
            stageBar.setVisibility(View.GONE);
            stageSummary.setText("还没有多段。加几段，到点自动切，循环播放。");
        } else {
            stageBar.setVisibility(View.VISIBLE);
            int total = 0;
            for (Stage s : stages) total += s.ms;
            for (int i = 0; i < stages.size(); i++) {
                Stage s = stages.get(i);
                View v = new View(this);
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(ui.dp(4));
                g.setColor(0xFF000000 | (s.color & 0xFFFFFF));
                v.setBackground(g);
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(0, ui.dp(10), s.ms);
                int m = ui.dp(2);
                lp.setMargins(m, 0, m, 0);
                stageBar.addView(v, lp);
            }
            stageSummary.setText(stages.size() + " 段 · 一轮 "
                    + String.format("%.1f", total / 1000f) + " 秒");
        }

        for (int i = 0; i < stages.size(); i++) {
            final int idx = i;
            final Stage s = stages.get(i);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ui.dp(10), ui.dp(8), ui.dp(6), ui.dp(8));
            row.setBackground(ui.round(0xFF17171C, 15));

            View sw = new View(this);
            GradientDrawable sg = new GradientDrawable();
            sg.setCornerRadius(ui.dp(3));
            sg.setColor(0xFF000000 | (s.color & 0xFFFFFF));
            sw.setBackground(sg);
            row.addView(sw, new LinearLayout.LayoutParams(ui.dp(4), ui.dp(26)));

            LinearLayout txt = new LinearLayout(this);
            txt.setOrientation(LinearLayout.VERTICAL);
            TextView a = ui.text((idx + 1) + "  " + EFF_NAME[idxOf(s.mode)], 13.5f, Ui.TEXT);
            a.setTypeface(Ui.MEDIUM);
            txt.addView(a);
            txt.addView(ui.text(String.format("%.1f 秒", s.ms / 1000f), 10.5f, Ui.FAINT),
                    ui.lp(-2, -2, 2, 0));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
            tlp.leftMargin = ui.dp(10);
            row.addView(txt, tlp);

            TextView del = ui.text("✕", 15f, Ui.FAINT);
            del.setPadding(ui.dp(12), ui.dp(4), ui.dp(10), ui.dp(4));
            attachTap(del, Haptics.HEAVY);
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    stages.remove(idx);
                    save();
                    buildStages();
                }
            });
            row.addView(del);

            attachTap(row, Haptics.LIGHT);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    editStage(idx);
                }
            });

            stageRow.addView(row, ui.lp(-1, ui.dp(52), 0, 6));
        }
    }

    private void editStage(int index) {
        final Stage st = stages.get(index);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ui.dp(20), ui.dp(18), ui.dp(20), ui.dp(10));
        box.setBackground(ui.round(0xFF121216, 24));

        TextView title = ui.title("第 " + (index + 1) + " 段", 17f, Ui.TEXT);
        box.addView(title);

        final TextView modeLab = ui.text("", 13f, Ui.SUB);
        box.addView(modeLab, ui.lp(-1, -2, 14, 0));

        SeekBar ms = ui.slider(EFF_MODE.length - 1, idxOf(st.mode));
        final int[] pick = {idxOf(st.mode)};
        ms.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                pick[0] = progress;
                modeLab.setText("效果  " + EFF_NAME[progress]);
            }
        });
        modeLab.setText("效果  " + EFF_NAME[pick[0]]);
        box.addView(ms, ui.lp(-1, -2, 4, 0));

        final TextView durLab = ui.text("时长  " + String.format("%.1f 秒", st.ms / 1000f), 13f, Ui.SUB);
        box.addView(durLab, ui.lp(-1, -2, 12, 0));

        final int[] dur = {st.ms};
        SeekBar ds = ui.slider(29500, Math.max(0, Math.min(29500, st.ms - 500)));
        ds.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                dur[0] = progress + 500;
                durLab.setText("时长  " + String.format("%.1f 秒", dur[0] / 1000f));
            }
        });
        box.addView(ds, ui.lp(-1, -2, 4, 0));

        final int[] color = {st.color};
        TextView cbtn = ui.chip("改这一段颜色", false);
        cbtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new ColorPicker(MainActivity.this, color[0], new ColorPicker.OnPick() {
                    @Override
                    public void onPick(int c) {
                        color[0] = c;
                    }
                }).show();
            }
        });
        box.addView(cbtn, ui.lp(-1, ui.dp(42), 14, 0));

        new AlertDialog.Builder(this)
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        st.mode = EFF_MODE[pick[0]];
                        st.ms = dur[0];
                        st.color = color[0];
                        save();
                        buildStages();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 试听 ----------------

    private void toggleTour() {
        if (tourRunning) {
            stopTour();
            return;
        }
        tourRunning = true;
        pauseStagesForManual();
        workModeOn = false;
        save();
        tourBtn.setText("停止试听");
        styleChip(tourBtn, true);
        tourStep(0);
    }

    private void stopTour() {
        if (tourNext != null) {
            uiThread.removeCallbacks(tourNext);
            tourNext = null;
        }
        if (!tourRunning) return;
        tourRunning = false;
        if (tourBtn != null) {
            tourBtn.setText("试听全部效果");
            styleChip(tourBtn, false);
        }
    }

    /** 手动选效果或开始试听时，先暂停多段，避免界面选了但灯被多段盖住。 */
    private void pauseStagesForManual() {
        if (!stages.isEmpty() && stagesOn) {
            stagesOn = false;
            updateStageOnChip();
            Toast.makeText(this, "多段已暂停，点「多段 · 开」恢复", Toast.LENGTH_SHORT).show();
        }
    }

    private void updateStageOnChip() {
        if (stageOnChip != null) stageOnChip.setText(stagesOn ? "多段 · 开" : "多段 · 关");
    }

    private void styleChip(TextView t, boolean primary) {
        if (primary) {
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT, new int[]{Ui.PINK, Ui.PURPLE});
            g.setCornerRadius(ui.dp(24));
            t.setBackground(g);
            t.setTextColor(0xFFFFFFFF);
        } else {
            GradientDrawable g = new GradientDrawable();
            g.setColor(Ui.CARD_HI);
            g.setCornerRadius(ui.dp(24));
            g.setStroke(ui.dp(1), Ui.LINE);
            t.setBackground(g);
            t.setTextColor(Ui.TEXT);
        }
    }

    private void tourStep(final int n) {
        if (!tourRunning) return;
        mode = EFF_MODE[n % EFF_MODE.length];
        if (mode != 11) lastMode = mode;
        save();
        refreshAll();
        if (tourNext != null) uiThread.removeCallbacks(tourNext);
        tourNext = new Runnable() {
            @Override
            public void run() {
                tourNext = null;
                tourStep(n + 1);
            }
        };
        uiThread.postDelayed(tourNext, 3500L);
    }

    // ---------------- 状态 ----------------

    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            updateStatusUi();
            uiThread.postDelayed(this, 2000L);
        }
    };

    /** 状态点：未连接灰；旧执行器/下发失败为琥珀；新执行器接管且成功为绿。 */
    private void updateStatusUi() {
        boolean live = statusLive();
        boolean verified = live && statusHasAttach();
        boolean applied = verified && statusApplyOk();
        int color = !live ? 0xFF6B6B75 : (!verified ? 0xFFFFA000 : (applied ? Ui.GREEN : 0xFFFFA000));
        setDotColor(color);
        if (statusText != null) {
            if (!live) {
                statusText.setText("未连接");
                statusText.setTextColor(Ui.FAINT);
            } else if (!verified) {
                statusText.setText("旧执行器 · 未验证");
                statusText.setTextColor(0xFFFFA000);
            } else if (applied) {
                statusText.setText("已连接");
                statusText.setTextColor(Ui.GREEN);
            } else {
                statusText.setText("已连接 · 未生效");
                statusText.setTextColor(0xFFFFA000);
            }
        }
        if (connectRow != null) {
            connectRow.setVisibility(live ? View.GONE : View.VISIBLE);
        }
    }

    private void setDotColor(int c) {
        if (statusDot == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(c);
        statusDot.setBackground(g);
    }

    private File statusFile() {
        File d = getExternalFilesDir(null);
        return d == null ? null : new File(d, "halo_status.json");
    }

    private long statusAgeMs() {
        File f = statusFile();
        if (f == null || !f.exists()) return Long.MAX_VALUE;
        return System.currentTimeMillis() - f.lastModified();
    }

    /** 状态新鲜 + 执行器确实拿到 ptrace 才叫“已连接”；老执行器没有 attached 字段时只能按新鲜度判断。 */
    private boolean statusLive() {
        if (statusAgeMs() >= 8000) return false;
        File f = statusFile();
        if (f == null) return false;
        try {
            byte[] b = new byte[512];
            FileInputStream in = new FileInputStream(f);
            int n = in.read(b);
            in.close();
            if (n <= 0) return false;
            String s = new String(b, 0, n);
            int i = s.indexOf("\"attached\":");
            if (i < 0) return true;
            int j = i + 11;
            while (j < s.length() && s.charAt(j) == ' ') j++;
            return j < s.length() && s.charAt(j) == '1';
        } catch (Throwable t) {
            return false;
        }
    }

    /** 状态文件里有没有 attached 字段（区分新/老执行器）。 */
    private boolean statusHasAttach() {
        File f = statusFile();
        if (f == null) return false;
        try {
            byte[] b = new byte[512];
            FileInputStream in = new FileInputStream(f);
            int n = in.read(b);
            in.close();
            if (n <= 0) return false;
            return new String(b, 0, n).indexOf("\"attached\":") >= 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 最近一次效果下发是否成功；老执行器没有 apply_ok 字段时按成功处理。 */
    private boolean statusApplyOk() {
        File f = statusFile();
        if (f == null) return true;
        try {
            byte[] b = new byte[512];
            FileInputStream in = new FileInputStream(f);
            int n = in.read(b);
            in.close();
            if (n <= 0) return true;
            String s = new String(b, 0, n);
            int i = s.indexOf("\"apply_ok\":");
            if (i < 0) return true;
            int j = i + 11;
            while (j < s.length() && s.charAt(j) == ' ') j++;
            return j < s.length() && s.charAt(j) == '1';
        } catch (Throwable t) {
            return true;
        }
    }

    // ---------------- 数据 ----------------

    private int readInt(String k, int def) {
        return sp.getInt(k, def);
    }

    private void load() {
        initWorkTimingDefaults();
        mode = readInt("mode", 0);
        boolean ok = false;
        for (int m : EFF_MODE) if (m == mode) ok = true;
        if (!ok) mode = 0;
        lastMode = readInt("last_mode", 0);
        if (lastMode == 11) lastMode = 0;

        periodMs = readInt("speed_ms", 2000);
        if (periodMs < 300) periodMs = 2000;
        if (periodMs > 10000) periodMs = 10000;

        amp = Math.max(0, Math.min(100, readInt("amp", 100)));
        brightAll = readInt("bright", 100);
        brightAll = Math.max(1, Math.min(100, brightAll));
        u18ms = Math.max(0, Math.min(3000, readInt("u18", 0)));

        workModeOn = readInt("work_mode_on", 0) != 0;
        workMode = Math.max(0, Math.min(10, readInt("work_mode", 0)));
        for (int i = 0; i <= 10; i++) {
            String n = sp.getString("work_mode_name_" + i, "");
            if (n == null) continue;
            n = n.trim();
            if (n.length() == 0) continue;
            if (n.length() > 20) n = n.substring(0, 20);
            workModeNames[i] = n;
        }
        int[][] parsedTiming = new int[4][5];
        for (int i = 0; i <= 10; i++) {
            if (!parseWorkTiming(sp.getString("work_timing_" + i, ""), parsedTiming)) continue;
            for (int lamp = 0; lamp < 4; lamp++) {
                System.arraycopy(parsedTiming[lamp], 0, workTiming[i][lamp], 0, 5);
            }
            workTimingOn[i] = true;
        }
        loadModuleOrder();

        for (int i = 0; i < 4; i++) {
            cols[i] = readInt("p" + i, cols[i]);
            bright[i] = Math.max(1, Math.min(100, readInt("b" + i, brightAll)));
        }

        stageLoop = readInt("stage_loop", 1) != 0;
        stagesOn = readInt("stage_on", 1) != 0;

        stages.clear();
        String s = sp.getString("stages", "");
        if (s != null && s.length() > 0) {
            for (String part : s.split(";")) {
                String[] f = part.split(":");
                if (f.length != 3) continue;
                try {
                    stages.add(new Stage(Integer.parseInt(f[0]),
                            (Integer.parseInt(f[1], 16) & 0xFFFFFF) | 0xFF000000,
                            Integer.parseInt(f[2])));
                } catch (Exception ignored) {
                }
            }
        }
    }

    private final Runnable saveTask = new Runnable() {
        @Override
        public void run() {
            doSave();
        }
    };

    private void save() {
        savePending = true;
        uiThread.removeCallbacks(saveTask);
        uiThread.postDelayed(saveTask, 250L);
    }

    private void flushSave() {
        if (!savePending) return;
        uiThread.removeCallbacks(saveTask);
        doSave();
    }

    private void doSave() {
        savePending = false;
        SharedPreferences.Editor e = sp.edit();
        e.putInt("mode", mode);
        e.putInt("last_mode", lastMode);
        e.putInt("speed_ms", periodMs);
        e.putInt("t1", periodMs);
        e.putInt("t3", periodMs);
        e.putInt("amp", amp);
        e.putInt("bright", brightAll);
        e.putInt("u18", u18ms);
        e.putInt("work_mode_on", workModeOn ? 1 : 0);
        e.putInt("work_mode", workMode);
        for (int i = 0; i <= 10; i++) {
            e.putString("work_mode_name_" + i, workModeName(i));
            if (workTimingOn[i]) {
                e.putString("work_timing_" + i, formatWorkTiming(i));
            } else {
                e.remove("work_timing_" + i);
            }
        }
        StringBuilder order = new StringBuilder();
        for (int i = 0; i < moduleOrder.size(); i++) {
            if (i > 0) order.append(',');
            order.append(moduleOrder.get(i));
        }
        e.putString("module_order", order.toString());
        e.putInt("p0", cols[0]);
        e.putInt("p1", cols[1]);
        e.putInt("p2", cols[2]);
        e.putInt("p3", cols[3]);
        e.putInt("b0", bright[0]);
        e.putInt("b1", bright[1]);
        e.putInt("b2", bright[2]);
        e.putInt("b3", bright[3]);

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stages.size(); i++) {
            Stage st = stages.get(i);
            if (i > 0) sb.append(';');
            sb.append(st.mode).append(':')
              .append(String.format("%06X", st.color & 0xFFFFFF)).append(':')
              .append(st.ms);
        }
        e.putString("stages", sb.toString());
        e.putInt("stage_loop", stageLoop ? 1 : 0);
        e.putInt("stage_on", stagesOn ? 1 : 0);
        e.commit();
    }

    // ---------------- 刷新 ----------------

    private void refreshAll() {
        if (preview != null) preview.setState(cols, bright, mode, periodMs);
        if (power != null && power.isChecked() != (mode != 11)) {
            power.setChecked(mode != 11);
        }
        if (previewCap != null) previewCap.setText(capText());
        buildEffects();
        refreshLamps();
        if (speedVal != null) speedVal.setText(speedLabel());
        if (brightVal != null) brightVal.setText(brightAll + "%");
        updateStageOnChip();
        buildStages();
    }

    private String capText() {
        if (mode == 11) return "已关闭 · 光环熄灭";
        if (workModeOn && workTimingOn[workMode]) {
            return workModeLabel() + " · 自定义时序（预览沿用原模式）";
        }
        if (workModeOn) return "官方 " + workModeLabel() + " · 预览沿用原模式";
        return EFF_NAME[idxOf(mode)] + " · " + speedText();
    }

    private String speedText() {
        if (workModeOn && workTimingOn[workMode]) return "自定义时序";
        if (mode == 2) return "心跳 1.2 秒";
        if (mode == 3) return "脉冲 0.9 秒";
        if (mode == 4) return "闪烁 0.5 秒";
        if (mode == 0) return "恒亮";
        if (mode == 5 || mode == 6) return "一圈 " + fmtSec(periodMs);
        return "一轮 " + fmtSec(periodMs);
    }

    private String fmtSec(int ms) {
        return String.format("%.1f 秒", ms / 1000f);
    }

    private String speedLabel() {
        if (workModeOn && workTimingOn[workMode]) return "自定义时序";
        if (mode == 2) return "1.2 秒（定速）";
        if (mode == 3) return "0.9 秒（定速）";
        if (mode == 4) return "0.5 秒（定速）";
        if (mode == 0) return "恒亮";
        return "一圈 " + fmtSec(periodMs);
    }

    private int idxOf(int m) {
        for (int i = 0; i < EFF_MODE.length; i++) {
            if (EFF_MODE[i] == m) return i;
        }
        return 0;
    }

    // ---------------- 便捷 SeekBar ----------------

    private abstract static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar s) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar s) {
        }
    }
}
