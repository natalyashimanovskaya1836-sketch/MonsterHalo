package com.dsh.halo;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/** am broadcast -a com.dsh.halo.TEST --es cmd start 触发，结果写 external files。 */
public class HaloTestReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent it) {
        String cmd = it.getStringExtra("cmd");
        String json = it.getStringExtra("json");
        if (json == null) {
            try {
                File f = new File(ctx.getExternalFilesDir(null), "cmd.json");
                if (f.exists()) {
                    byte[] b = new byte[(int) f.length()];
                    FileInputStream in = new FileInputStream(f);
                    int n = in.read(b);
                    in.close();
                    if (n > 0) json = new String(b, 0, n).trim();
                }
            } catch (Throwable ignored) {}
        }
        if (json == null) json = HaloOfficial.DEFAULT_CFG;
        int ret = -100;
        String extra = "";
        try {
            if ("start".equals(cmd)) {
                ret = HaloOfficial.startJson("com.dsh.halo", json);
            } else if ("stop".equals(cmd)) {
                ret = HaloOfficial.stopAll();
            } else if ("anim".equals(cmd)) {
                String a = HaloOfficial.animationInfo(1);
                extra = " animlen=" + (a == null ? -1 : a.length());
                ret = 0;
            } else {
                extra = " unknown cmd";
            }
        } catch (Throwable t) {
            extra = " exc=" + t;
        }
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir != null) {
                FileOutputStream o = new FileOutputStream(new File(dir, "official_result.txt"));
                o.write(("cmd=" + cmd + " ret=" + ret + extra
                        + " jsonlen=" + (json == null ? -1 : json.length()) + "\n").getBytes());
                o.close();
            }
        } catch (Throwable ignored) {}
    }
}
