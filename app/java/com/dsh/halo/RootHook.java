package com.dsh.halo;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * 对外版的一键部署：把 APK 内置的 halo_hook_pub 落到 /data/adb/monster_halo_pub
 * 并用 root 启动。和自用版（halo_hook17 / monster_halo）完全分开，互不干扰。
 *
 * 注意：不能直接 exec("su")——某些 KernelSU 环境里 App 的 PATH 里没有 su，
 * 或者 /system/bin/su 对 untrusted_app 不可执行。这里先探测几个常见路径，
 * 用绝对路径调用，失败时把排查信息带出来。
 */
public final class RootHook {

    private RootHook() {
    }

    private static final String[] SU_PATHS = {
            "/system/bin/su",
            "/system/xbin/su",
            "/su/bin/su",
            "/data/adb/ksu/bin/su",
            "/debug_ramdisk/su",
            "/data/adb/magisk/su",
    };

    private static String findSu() {
        for (String p : SU_PATHS) {
            File f = new File(p);
            if (f.exists() && f.canExecute()) return p;
        }
        return null;
    }

    /** su 是否可用，并且真的拿到了 root。 */
    public static boolean hasRoot() {
        String su = findSu();
        if (su == null) return false;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{su, "-c", "id"});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line = r.readLine();
            r.close();
            p.waitFor();
            return line != null && line.contains("uid=0");
        } catch (Throwable t) {
            return false;
        }
    }

    /** 用单引号包住一段 shell 参数，并把内部的单引号转义掉。 */
    private static String sq(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** 把 assets 里的执行器解到 App 私有目录。 */
    private static File extract(Context c) throws Exception {
        File f = new File(c.getFilesDir(), "halo_hook_pub");
        InputStream in = c.getAssets().open("halo_hook_pub");
        FileOutputStream out = new FileOutputStream(f);
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.close();
        in.close();
        return f;
    }

    /** 部署 + 启动。返回结果文本，给 UI 做提示。 */
    public static String start(Context c) {
        String su = findSu();
        if (su == null) {
            return "未授权：请打开面具，给本应用 root 权限后再点一次";
        }
        try {
            File bin = extract(c);
            String cmd = "if pidof halo_hook17 >/dev/null 2>&1; then echo OTHER_HOOK; exit 0; fi; "
                    + "mkdir -p /data/adb/monster_halo_pub; "
                    + "for p in $(pidof halo_hook_pub); do kill $p; done; "
                    + "sleep 2; "
                    + "for p in $(pidof halo_hook_pub); do kill -9 $p; done; "
                    + "sleep 1; "
                    + "cp " + sq(bin.getAbsolutePath()) + " /data/adb/monster_halo_pub/halo_hook_pub; "
                    + "chmod 755 /data/adb/monster_halo_pub/halo_hook_pub; "
                    + "if [ ! -f /data/adb/monster_halo_pub/filter ]; then echo pass-system > /data/adb/monster_halo_pub/filter; fi; "
                    + "cd /data/adb/monster_halo_pub && setsid ./halo_hook_pub >hook17.log 2>&1 </dev/null & "
                    + "sleep 3; "
                    + "P=$(pidof halo_hook_pub 2>/dev/null | awk '{print $1}'); "
                    + "if [ -z \"$P\" ]; then echo \"DEPLOY_FAIL\"; tail -5 /data/adb/monster_halo_pub/hook17.log 2>/dev/null; "
                    + "elif grep -q '\"attached\":1' /storage/emulated/0/Android/data/com.dsh.halo.pub/files/halo_status.json 2>/dev/null "
                    + "&& grep -q '\"pid\":'$P /storage/emulated/0/Android/data/com.dsh.halo.pub/files/halo_status.json 2>/dev/null; then echo \"DEPLOY_OK pid=$P\"; "
                    + "else echo \"DEPLOY_WARN pid=$P\"; fi";
            Process p = Runtime.getRuntime().exec(new String[]{su, "-c", cmd});
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                p.destroy();
                return "启动超时：可能在等 root 授权，或执行器卡住";
            }
            StringBuilder out = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) out.append(line).append('\n');
            r.close();
            BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            while ((line = er.readLine()) != null) out.append(line).append('\n');
            er.close();
            String text = out.toString().trim();
            if (text.contains("OTHER_HOOK")) return "另一个执行器（halo_hook17）正在运行，请先停止它";
            if (text.contains("DEPLOY_OK")) return "已启动（su=" + su + "）";
            if (text.contains("DEPLOY_WARN")) return "执行器已启动，但还没确认接管灯光服务（可能被另一个版本占着）";
            return "启动失败：" + text;
        } catch (Throwable t) {
            return "启动失败：" + t.getMessage();
        }
    }

    /** 停止执行器，归还系统控制（不强制 kill -9；停不掉就报告）。 */
    public static String stop() {
        String su = findSu();
        if (su == null) {
            return "未授权：请打开面具，给本应用 root 权限后再点一次";
        }
        try {
            String cmd = "P=$(pidof halo_hook_pub 2>/dev/null); "
                    + "if [ -z \"$P\" ]; then echo STOP_OK; else "
                    + "for p in $P; do kill $p; done; sleep 2; "
                    + "if [ -n \"$(pidof halo_hook_pub 2>/dev/null)\" ]; then echo STOP_TIMEOUT; else echo STOP_OK; fi; fi";
            Process p = Runtime.getRuntime().exec(new String[]{su, "-c", cmd});
            if (!p.waitFor(20, TimeUnit.SECONDS)) {
                p.destroy();
                return "停止超时：可能还在等 root 授权";
            }
            StringBuilder out = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) out.append(line).append('\n');
            r.close();
            BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            while ((line = er.readLine()) != null) out.append(line).append('\n');
            er.close();
            String text = out.toString().trim();
            if (text.contains("STOP_OK")) return "已停止执行器，系统控制已归还";
            if (text.contains("STOP_TIMEOUT")) return "停止超时：执行器还在运行，请再试一次";
            return "停止失败：" + text;
        } catch (Throwable t) {
            return "停止失败：" + t.getMessage();
        }
    }

    /** 诊断：把设备、节点、执行器日志抓成一屏，给用户截图反馈。 */
    public static String diag(Context c) {
        String su = findSu();
        if (su == null) {
            return "没有找到 su：请先在面具里给本应用授权。";
        }
        try {
            String cmd = "echo '== 机型 =='; getprop ro.product.model; getprop ro.build.display.id; getprop ro.build.version.release; "
                    + "echo '== 进程 =='; ps -A -o PID,NAME | grep -E 'halo_hook_pub|vlight-service'; "
                    + "echo '== 灯节点 =='; ls -l /dev/vlight 2>&1; ls /sys/class/leds/aw22xxx_led/ 2>&1; "
                    + "cat /sys/class/leds/aw22xxx_led/effect 2>&1; cat /sys/class/leds/aw22xxx_led/brightness 2>&1; "
                    + "echo '== filter =='; cat /data/adb/monster_halo_pub/filter 2>&1; "
                    + "echo '== selinux =='; getenforce; cat /proc/$(pidof halo_hook_pub)/attr/current 2>&1; "
                    + "grep -E '^(Uid|Gid|Cap)' /proc/$(pidof halo_hook_pub)/status 2>&1; "
                    + "ls -lZ /dev/vlight 2>&1; dmesg | grep -i avc | tail -12 2>&1; "
                    + "echo '== 日志头 =='; head -20 /data/adb/monster_halo_pub/hook17.log 2>&1; "
                    + "echo '== 日志尾 =='; tail -60 /data/adb/monster_halo_pub/hook17.log 2>&1; "
                    + "echo '== aw22驱动 =='; dmesg | grep -i aw22 | tail -8 2>&1; "
                    + "echo '== prefs =='; cat /data/user/0/com.dsh.halo.pub/shared_prefs/halo.xml 2>&1; "
                    + "echo '== 状态文件 =='; ls -l /storage/emulated/0/Android/data/com.dsh.halo.pub/files/halo_status.json 2>&1; "
                    + "cat /storage/emulated/0/Android/data/com.dsh.halo.pub/files/halo_status.json 2>&1";
            Process p = Runtime.getRuntime().exec(new String[]{su, "-c", cmd});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            BufferedReader ex = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            while ((line = ex.readLine()) != null) sb.append(line).append('\n');
            ex.close();
            p.waitFor();
            return sb.toString();
        } catch (Throwable t) {
            return "诊断失败：" + t.getMessage();
        }
    }
}
