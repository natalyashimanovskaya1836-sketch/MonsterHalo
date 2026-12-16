package com.dsh.halo;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Method;

/**
 * 通过 vivo_light_service (vivo.app.vivolight.IVivoLightManager) 驱动 iQOO 光环。
 * 无需 root / ADB / 无障碍 / 签名权限。
 */
public final class HaloController {

    public static final String SERVICE = "vivo_light_service";
    private static final String DESC = "vivo.app.vivolight.IVivoLightManager";

    // 事务码来自 framework.jar classes6.dex 里 Stub.TRANSACTION_* 常量（Android 17 实测）
    public static final int TX_HAS_LIGHT              = 1;
    public static final int TX_GET_LIGHT_CASE         = 2;
    public static final int TX_GET_LIGHT_TYPE         = 3;
    public static final int TX_START_LIGHT            = 4;
    public static final int TX_START_LIGHT_JSON       = 5;
    public static final int TX_START_LIGHT_GAME       = 6;
    public static final int TX_START_LIGHT_GAME_TIMES = 7;
    public static final int TX_STOP_BY_ID             = 8;
    public static final int TX_STOP_BY_LIGHT_TYPE     = 9;
    public static final int TX_STOP_ALL               = 10;
    public static final int TX_UPDATE_BRIGHTNESS      = 11;
    public static final int TX_GET_BREATHING_MODE     = 12;
    public static final int TX_SET_BREATHING_MODE     = 13;
    public static final int TX_GET_ANIMATION_INFO     = 36;
    public static final int TX_GET_DEFAULT_CONFIG     = 37;

    private static IBinder cached;
    private static String lastError = "";

    private HaloController() {}

    public static String lastError() { return lastError; }

    /**
     * 服务端会把 token 注册死亡回调：App 进程一死，它就认为没人要灯，自动停。
     * 所以这里不传自己的 Binder，改传一个系统服务的 Binder（activity），
     * 它全程由 system_server 持有，永远不会因为本 App 被冻/被杀而失效。
     */
    private static IBinder sysToken() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            java.lang.reflect.Method m = sm.getDeclaredMethod("getService", String.class);
            m.setAccessible(true);
            IBinder b = (IBinder) m.invoke(null, "activity");
            if (b != null) return b;
        } catch (Throwable ignored) {}
        return new Binder();
    }

    /** 拿到系统服务 binder。三重回退，绕过 hidden API 限制。 */
    public static synchronized IBinder service() {
        if (cached != null && cached.isBinderAlive()) return cached;

        // 方式一：高阶反射 —— Method.invoke 的调用方是 boot class，可绕过 hidden API 校验
        try {
            Method forName = Class.class.getDeclaredMethod("forName", String.class);
            Method getDeclaredMethod = Class.class.getDeclaredMethod(
                    "getDeclaredMethod", String.class, Class[].class);
            Class<?> smClass = (Class<?>) forName.invoke(null, "android.os.ServiceManager");
            Method getService = (Method) getDeclaredMethod.invoke(
                    smClass, "getService", new Class[]{String.class});
            IBinder b = (IBinder) getService.invoke(null, SERVICE);
            if (b != null) { cached = b; return b; }
        } catch (Throwable t) { lastError = "hi:" + t; }

        // 方式二：直接反射（targetSdk < 28 时不受 hidden API 限制）
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method m = smClass.getDeclaredMethod("getService", String.class);
            m.setAccessible(true);
            IBinder b = (IBinder) m.invoke(null, SERVICE);
            if (b != null) { cached = b; return b; }
        } catch (Throwable t) { lastError = "lo:" + t; }

        // 方式三：遍历所有方法找 getService
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            for (Method m : smClass.getDeclaredMethods()) {
                if (m != null && "getService".equals(m.getName())
                        && m.getParameterTypes().length == 1
                        && m.getParameterTypes()[0] == String.class) {
                    m.setAccessible(true);
                    IBinder b = (IBinder) m.invoke(null, SERVICE);
                    if (b != null) { cached = b; return b; }
                }
            }
        } catch (Throwable t) { lastError = "scan:" + t; }

        return null;
    }

    private static Parcel begin() {
        Parcel d = Parcel.obtain();
        d.writeInterfaceToken(DESC);
        return d;
    }

    public static int txInt(int code) {
        IBinder s = service();
        if (s == null) return -1000;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            s.transact(code, d, r, 0);
            r.readException();
            return r.readInt();
        } catch (Throwable t) {
            lastError = "tx" + code + ":" + t;
            return -1000;
        } finally { d.recycle(); r.recycle(); }
    }

    public static boolean txVoid(int code) {
        IBinder s = service();
        if (s == null) return false;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            s.transact(code, d, r, 0);
            r.readException();
            return true;
        } catch (Throwable t) {
            lastError = "tx" + code + ":" + t;
            return false;
        } finally { d.recycle(); r.recycle(); }
    }

    /** 是否有灯。 */
    public static boolean hasLight() {
        IBinder s = service();
        if (s == null) return false;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            s.transact(TX_HAS_LIGHT, d, r, 0);
            r.readException();
            return r.readInt() != 0;
        } catch (Throwable t) { lastError = "hasLight:" + t; return false; }
        finally { d.recycle(); r.recycle(); }
    }

    public static int lightCase() { return txInt(TX_GET_LIGHT_CASE); }
    public static int lightType() { return txInt(TX_GET_LIGHT_TYPE); }

    /** 核心：点亮。返回句柄 id，>0 表示成功。 */
    public static int start(String pkg, String json) {
        IBinder s = service();
        if (s == null) { lastError = "no binder"; return -1; }
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeStrongBinder(sysToken());
            d.writeString(pkg);
            d.writeString(json);
            s.transact(TX_START_LIGHT_JSON, d, r, 0);
            r.readException();
            return r.readInt();
        } catch (Throwable t) {
            lastError = "start:" + t;
            return -1;
        } finally { d.recycle(); r.recycle(); }
    }

    /** 停止全部（用户态）。 */
    public static boolean stopAll() { return txVoid(TX_STOP_ALL); }

    public static boolean stopById(int id) {
        IBinder s = service();
        if (s == null) return false;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(id);
            s.transact(TX_STOP_BY_ID, d, r, 0);
            r.readException();
            return true;
        } catch (Throwable t) { lastError = "stopById:" + t; return false; }
        finally { d.recycle(); r.recycle(); }
    }

    /** 实时改亮度 1..100。 */
    public static boolean setBrightness(int id, int level) {
        IBinder s = service();
        if (s == null) return false;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(id);
            d.writeInt(level);
            s.transact(TX_UPDATE_BRIGHTNESS, d, r, 0);
            r.readException();
            return r.readInt() != 0;
        } catch (Throwable t) { lastError = "bright:" + t; return false; }
        finally { d.recycle(); r.recycle(); }
    }

    public static int getBreathingMode() { return txInt(TX_GET_BREATHING_MODE); }

    public static String animationInfo(int scene) {
        IBinder s = service();
        if (s == null) return null;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(scene);
            s.transact(TX_GET_ANIMATION_INFO, d, r, 0);
            r.readException();
            return r.readString();
        } catch (Throwable t) { lastError = "anim:" + t; return null; }
        finally { d.recycle(); r.recycle(); }
    }

    /** 自检：把每一步结果写进外部私有目录，便于事后回读。 */
    public static String selfTest(String pkg, java.io.File dir) {
        StringBuilder sb = new StringBuilder();
        try {
            sb.append("time=").append(new java.util.Date()).append("\n");
            IBinder b = service();
            sb.append("binder=").append(b == null ? "null" : "ok").append("\n");
            sb.append("lastError=").append(lastError).append("\n");
            int has = hasLight() ? 1 : 0;
            sb.append("hasLight=").append(has).append("\n");
            sb.append("lightCase=").append(lightCase()).append("\n");
            sb.append("lightType=").append(lightType()).append("\n");
            sb.append("breathingMode=").append(getBreathingMode()).append("\n");

            Effect e = new Effect();
            e.type = Effect.T_STROBE;
            e.subType = -1;
            e.brightness = 100;
            e.period = 2500;
            e.count = 1;
            e.colors = new int[]{0xFFFF2D2D, 0xFFFF2D2D, 0xFFFF2D2D, 0xFFFF2D2D};

            String v1 = e.toJson("probe");
            sb.append("v1.json=").append(v1).append("\n");
            int id1 = start(pkg, v1);
            sb.append("v1.startId=").append(id1).append("\n");
            sb.append("v1.err=").append(lastError).append("\n");
            try { Thread.sleep(300); } catch (InterruptedException ignored) {}
            stopAll();

            String v2 = e.toJsonV2("probe");
            sb.append("v2.json=").append(v2).append("\n");
            int id2 = start(pkg, v2);
            sb.append("v2.startId=").append(id2).append("\n");
            sb.append("v2.err=").append(lastError).append("\n");
            try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
            boolean stopped = stopAll();
            sb.append("stopAll=").append(stopped).append("\n");
            sb.append("stopErr=").append(lastError).append("\n");
        } catch (Throwable t) {
            sb.append("EX ").append(t).append("\n");
        }
        try {
            if (dir != null) {
                if (!dir.exists()) dir.mkdirs();
                java.io.File f = new java.io.File(dir, "halo-probe.txt");
                java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
                out.write(sb.toString().getBytes("UTF-8"));
                out.close();
            }
        } catch (Throwable ignored) {}
        return sb.toString();
    }

    /**
     * 走 startLight(tx=4) 直接下发 VivoLightRecord，用预置灯效编号触发固件内置动画。
     * 官方流光播放时 getLightType() 返回 502，推测即其编号。
     */
    public static String bypassHiddenApi() {
        StringBuilder sb = new StringBuilder();
        try {
            Method forName = Class.class.getDeclaredMethod("forName", String.class);
            Method gdm = Class.class.getDeclaredMethod("getDeclaredMethod", String.class, Class[].class);
            Class<?> vm = (Class<?>) forName.invoke(null, "dalvik.system.VMRuntime");
            Method getRuntime = (Method) gdm.invoke(vm, new Object[]{"getRuntime", new Class[0]});
            Method setEx = (Method) gdm.invoke(vm,
                    new Object[]{"setHiddenApiExemptions", new Class[]{String[].class}});
            sb.append("m=").append(getRuntime != null).append(',').append(setEx != null).append(' ');
            Object rt = getRuntime.invoke(null);
            setEx.invoke(rt, new Object[]{new String[]{"L"}});
            sb.append("bypass=ok ");
        } catch (Throwable t) {
            sb.append("bypassFail=").append(t).append(' ');
        }
        try {
            Class<?> rc = Class.forName("vivo.app.vivolight.VivoLightRecord");
            sb.append("ctors=").append(rc.getDeclaredConstructors().length)
              .append(" fields=").append(rc.getDeclaredFields().length);
        } catch (Throwable t) {
            sb.append("clsFail=").append(t);
        }
        return sb.toString();
    }

    /** 在已解除 hidden api 限制的前提下，用预置编号构造记录并下发，然后回读 getLightType。 */
    /** 用预置灯效编号下发（需先 bypassHiddenApi）。返回 id，>0 成功。 */
    public static int startPreset(String pkg, int lt) { return startPreset(pkg, lt, false, false); }

    /** cycle/loop 打开后，PrebakeSegment 会走 setColorLightEffectAndCycle 的循环通道。 */
    public static int startPreset(String pkg, int lt, boolean cycle, boolean preview) {
        bypassHiddenApi();
        try {
            Class<?> rc = Class.forName("vivo.app.vivolight.VivoLightRecord");
            java.lang.reflect.Constructor<?> target = null;
            for (java.lang.reflect.Constructor<?> c : rc.getDeclaredConstructors()) {
                if (c.getParameterTypes().length == 7) { target = c; break; }
            }
            if (target == null) { lastError = "no7arg"; return -1; }
            target.setAccessible(true);
            Object rec = target.newInstance(0, android.os.Process.myUid(), pkg, lt,
                    preview, cycle, 0);
            java.lang.reflect.Method wtp = rc.getMethod("writeToParcel", Parcel.class, int.class);
            wtp.setAccessible(true);
            IBinder s = service();
            if (s == null) { lastError = "no binder"; return -1; }
            Parcel d = begin(), r = Parcel.obtain();
            try {
                d.writeStrongBinder(sysToken());
                d.writeInt(1);
                wtp.invoke(rec, d, 0);
                s.transact(4, d, r, 0);
                r.readException();
                return r.readInt();
            } finally { d.recycle(); r.recycle(); }
        } catch (Throwable t) {
            lastError = "preset:" + t;
            return -1;
        }
    }

    /** 游戏灯效通道（tx=6）：GameJson 会强制套用游戏颜色表，不检查已有 segments。 */
    public static int startGame(String pkg, String json) {
        IBinder s = service();
        if (s == null) { lastError = "no binder"; return -1; }
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeStrongBinder(sysToken());
            d.writeString(pkg);
            d.writeString(json);
            s.transact(6, d, r, 0);
            r.readException();
            return r.readInt();
        } catch (Throwable t) { lastError = "game:" + t; return -1; }
        finally { d.recycle(); r.recycle(); }
    }

    /** 读 502 当前生效的效果类型（tx=30）。 */
    public static int sceneEffectType(int lt) {
        IBinder s = service();
        if (s == null) return -1;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(lt);
            s.transact(30, d, r, 0);
            r.readException();
            return r.readInt();
        } catch (Throwable t) { lastError = "t30:" + t; return -1; }
        finally { d.recycle(); r.recycle(); }
    }

    /** 读某效果类型下的子类型（tx=31）。 */
    public static int sceneEffectSubType(int lt, int type) {
        IBinder s = service();
        if (s == null) return -1;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(lt);
            d.writeInt(type);
            s.transact(31, d, r, 0);
            r.readException();
            return r.readInt();
        } catch (Throwable t) { lastError = "t31:" + t; return -1; }
        finally { d.recycle(); r.recycle(); }
    }

    /** 读当前选中的颜色索引（tx=32）。 */
    public static int sceneSelectColor(int lt, int type, int subType) {
        IBinder s = service();
        if (s == null) return -1;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(lt);
            d.writeInt(type);
            d.writeInt(subType);
            s.transact(32, d, r, 0);
            r.readException();
            return r.readInt();
        } catch (Throwable t) { lastError = "t32:" + t; return -1; }
        finally { d.recycle(); r.recycle(); }
    }

    /** 场景支持的色号列表（tx=29）。没配置过时返回空数组。 */
    public static int[] sceneSupportColors(int lightType, int type, int subType) {
        IBinder s = service();
        if (s == null) return null;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(lightType);
            d.writeInt(type);
            d.writeInt(subType);
            s.transact(29, d, r, 0);
            r.readException();
            return r.createIntArray();
        } catch (Throwable t) { lastError = "t29:" + t; return null; }
        finally { d.recycle(); r.recycle(); }
    }

    /** 设置场景效果类型（tx=33）。710 要回到 type=0 才命中 constant。 */
    public static boolean setEffectType(int lightType, int type) {
        IBinder s = service();
        if (s == null) return false;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(lightType);
            d.writeInt(type);
            s.transact(33, d, r, 0);
            r.readException();
            return true;
        } catch (Throwable t) { lastError = "t33:" + t; return false; }
        finally { d.recycle(); r.recycle(); }
    }

    /** 设置场景子类型（tx=34）。 */
    public static boolean setEffectSubType(int lightType, int type, int subType) {
        IBinder s = service();
        if (s == null) return false;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(lightType);
            d.writeInt(type);
            d.writeInt(subType);
            s.transact(34, d, r, 0);
            r.readException();
            return true;
        } catch (Throwable t) { lastError = "t34:" + t; return false; }
        finally { d.recycle(); r.recycle(); }
    }

    /** 设置场景灯效的颜色索引（tx=35）。官方流光的配色就是这里改的。 */
    public static boolean setSceneColor(int lightType, int type, int subType, int idx) {
        IBinder s = service();
        if (s == null) return false;
        Parcel d = begin(), r = Parcel.obtain();
        try {
            d.writeInt(lightType);
            d.writeInt(type);
            d.writeInt(subType);
            d.writeInt(idx);
            s.transact(35, d, r, 0);
            r.readException();
            return true;
        } catch (Throwable t) {
            lastError = "setColor:" + t;
            return false;
        } finally { d.recycle(); r.recycle(); }
    }
}
