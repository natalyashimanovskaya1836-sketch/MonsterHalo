package com.dsh.halo;

import java.util.ArrayList;
import java.util.List;

/** 构造 vivo 灯效 JSON（startLightJson 的第二个参数）。支持多段并发 + 按灯掩码。 */
public final class Effect {

    // segment type
    public static final String T_STROBE = "strobe";
    public static final String T_MARQUEE = "marquee";
    public static final String T_BREATHING = "breathing";

    // marquee subType
    public static final int M_CHASE = 0;
    public static final int M_PAIR_FLIP = 1;
    public static final int M_SLOW_PULSE = 2;
    public static final int M_SQUARE_WAVE = 3;
    public static final int M_COMET = 4;
    public static final int M_ALT_CHASE = 5;

    public String type = T_STROBE;
    public int subType = -1;
    public int brightness = 80;
    public int period = 600;
    public int count = 12;
    public int[] colors = {0xFFFF3B5C, 0xFFFF3B5C, 0xFFFF3B5C, 0xFFFF3B5C};
    public boolean keepOnScreenOff = true;
    public int riseTime = 0, holdTime = 0, fallTime = 0, closeTime = 0;

    /** true 时用 count 当段时长，false 时用 totalTime。 */
    public boolean isCountPriority = true;
    /** 段总时长（isCountPriority=false 时生效）。 */
    public int totalTime = 0;

    /** 根级并发开关：为 true 时多段同时播放。 */
    public boolean concurrent = false;
    /** 段级灯掩码，-1 表示全部灯。 */
    public int ledMask = -1;
    /** true 时颜色按 8 位（AARRGGBB）输出，保留固件高位标记。 */
    public boolean rawColor = false;
    /** 附加段：与本体一起下发给同一 scene。 */
    public List<Effect> extra = null;

    public String hex(int c) {
        return rawColor ? String.format("%08X", c) : String.format("%06X", c & 0xFFFFFF);
    }

    private String color(int[] a, int i) {
        int v = (a != null && a.length > i) ? a[i] : 0xFFFFFF;
        return hex(v);
    }

    public String toJson(String name) { return build(name, "effects"); }

    public String toJsonV2(String name) { return build(name, "segments"); }

    private String build(String name, String arrayKey) {
        StringBuilder sb = new StringBuilder(384);
        sb.append("{\"sceneId\":0")
          .append(",\"keepGoingOnScreenOff\":").append(keepOnScreenOff)
          .append(",\"concurrent\":").append(concurrent)
          .append(",\"repeat\":-1")
          .append(",\"combineName\":\"").append(name).append('"')
          .append(",\"").append(arrayKey).append("\":[");
        sb.append(seg(name));
        if (extra != null) {
            for (Effect e : extra) {
                sb.append(',').append(e.seg(name));
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    /** 单段 JSON。 */
    public String seg(String name) {
        int total = Math.max(period, period * Math.max(1, count));
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"type\":\"").append(type).append('"')
          .append(",\"lightName\":\"").append(name).append('"')
          .append(",\"brightness\":").append(Math.max(1, Math.min(100, brightness)))
          .append(",\"periodTime\":").append(Math.max(1, period))
          .append(",\"period\":").append(Math.max(1, period))
          .append(",\"count\":").append(Math.max(0, count))
          .append(",\"totalTime\":").append(isCountPriority ? total : Math.max(1000, totalTime))
          .append(",\"isCountPriority\":").append(isCountPriority);
        if (subType >= 0) sb.append(",\"subType\":").append(subType);
        if (ledMask > 0) sb.append(",\"ledMask\":").append(ledMask);
        if (T_BREATHING.equals(type)) {
            sb.append(",\"riseTime\":").append(riseTime)
              .append(",\"holdTime\":").append(holdTime)
              .append(",\"fallTime\":").append(fallTime)
              .append(",\"closeTime\":").append(closeTime);
        }
        sb.append(",\"firstLightColor\":\"").append(color(colors, 0)).append('"')
          .append(",\"secondLightColor\":\"").append(color(colors, 1)).append('"')
          .append(",\"thirdLightColor\":\"").append(color(colors, 2)).append('"')
          .append(",\"fourthLightColor\":\"").append(color(colors, 3)).append('"');
        sb.append('}');
        return sb.toString();
    }

    /** 造一个只控单颗灯、单色的呼吸段。 */
    public static Effect ledBreath(int color, int mask, int period, int rise, int hold, int fall, int close) {
        Effect e = new Effect();
        e.type = T_BREATHING;
        e.subType = -1;
        e.ledMask = mask;
        e.period = period;
        e.count = 100;
        e.riseTime = rise;
        e.holdTime = hold;
        e.fallTime = fall;
        e.closeTime = close;
        e.colors = new int[]{color, color, color, color};
        return e;
    }

    public void addExtra(Effect e) {
        if (extra == null) extra = new ArrayList<>();
        extra.add(e);
    }
}
