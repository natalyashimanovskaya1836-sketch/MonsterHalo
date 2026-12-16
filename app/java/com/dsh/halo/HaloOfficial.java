package com.dsh.halo;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;

/** 以 App 身份调用 vivo 官方灯效服务（IVivoLightManager），不走任何寄存器。 */
public class HaloOfficial {
    public static final String SVC = "vivo_light_service";
    public static final String DESC = "vivo.app.vivolight.IVivoLightManager";

    public static final String DEFAULT_CFG =
        "{\"count\":1,\"anima\":[{\"effectType\":255,\"repeatCount\":3,\"colors\":[16777215,16777215,16777215,16777215]}]}";

    static IBinder svc() {
        try {
            Class<?> c = Class.forName("android.os.ServiceManager");
            return (IBinder) c.getMethod("getService", String.class).invoke(null, SVC);
        } catch (Throwable t) {
            return null;
        }
    }

    /** startLightJson(token, pkg, jsonStr) -> code 5 */
    public static int startJson(String pkg, String json) {
        IBinder b = svc();
        if (b == null) return -99;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC);
            d.writeStrongBinder(new Binder());
            d.writeString(pkg);
            d.writeString(json);
            b.transact(5, d, r, 0);
            r.readException();
            return r.readInt();
        } catch (Throwable t) {
            return -98;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    /** getAnimationInfo(type) -> code 36 */
    public static String animationInfo(int type) {
        IBinder b = svc();
        if (b == null) return null;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC);
            d.writeInt(type);
            b.transact(36, d, r, 0);
            r.readException();
            return r.readString();
        } catch (Throwable t) {
            return null;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    /** stopLightAllFromUser() -> code 10 */
    public static int stopAll() {
        IBinder b = svc();
        if (b == null) return -99;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESC);
            b.transact(10, d, r, 0);
            r.readException();
            return 0;
        } catch (Throwable t) {
            return -98;
        } finally {
            d.recycle();
            r.recycle();
        }
    }
}
