package com.dsh.halo;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/**
 * 内核直发通道：通过 su 执行 APK 内置的 halo_push（312 字节 0xc1387612 结构）。
 * 这条路不需要 vlight-service / binder token，亮度按灯位自然均匀，type=0 为常亮。
 * 失败时调用方回退到 HaloController 的 binder 方案。
 */
public final class RootHalo {

    private static final String NEW_BIN = "/data/local/tmp/halo_push";
    private static Boolean hasRoot;

    private RootHalo() {}

    /** root 是否可用（su 能执行 id 且返回 uid=0）。会缓存结果。 */
    public static boolean available(Context c) {
        if (hasRoot != null) return hasRoot;
        hasRoot = false;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            if (!p.waitFor(6, TimeUnit.SECONDS)) { p.destroy(); return false; }
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            String line = r.readLine();
            r.close();
            hasRoot = line != null && line.contains("uid=0");
            android.util.Log.e("HALODIAG", "root check: " + line + " code=" + p.exitValue());
        } catch (Throwable t) {
            android.util.Log.e("HALODIAG", "root check fail " + t);
            hasRoot = false;
        }
        return hasRoot;
    }

    /** 从 assets 释放 halo_push 到私有目录，返回路径。 */
    private static String ensureBin(Context c) {
        File f = new File(c.getFilesDir(), "halo_push");
        try {
            InputStream is = c.getAssets().open("halo_push");
            FileOutputStream os = new FileOutputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            os.close();
            is.close();
            f.setExecutable(true, false);
            return f.getAbsolutePath();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 下发四色常亮（type=0）。
     * @return 0 成功；-2 超时；-3 异常；其它为 shell 退出码
     */
    public static int push(Context c, int[] colors) {
        if (colors == null || colors.length < 4) return -4;
        String local = ensureBin(c);
        StringBuilder sb = new StringBuilder();
        // 优先用 /data/local/tmp 下的副本（SELinux 对 app 私有目录执行可能有限制）
        sb.append("B=").append(NEW_BIN).append("; ");
        if (local != null) {
            sb.append("[ -x $B ] || cp ").append(local).append(" $B; ");
        }
        sb.append("chmod 755 $B 2>/dev/null; ");
        sb.append("$B --type 0 --idx 0,0,0,0 --colors ");
        for (int i = 0; i < 4; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format("%06X", colors[i] & 0xFFFFFF));
        }
        String cmd = sb.toString();
        android.util.Log.e("HALODIAG", "root push: " + cmd);
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            if (!p.waitFor(12, TimeUnit.SECONDS)) {
                p.destroy();
                android.util.Log.e("HALODIAG", "root push timeout");
                return -2;
            }
            int code = p.exitValue();
            android.util.Log.e("HALODIAG", "root push exit=" + code);
            return code == 0 ? 0 : code;
        } catch (Throwable t) {
            android.util.Log.e("HALODIAG", "root push fail " + t);
            return -3;
        }
    }
}
