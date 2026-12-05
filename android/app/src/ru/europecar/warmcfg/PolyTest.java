package ru.q05cloud.app;

import android.os.IBinder;
import android.os.Parcel;

import java.util.HashMap;

/** Проверка доступа к сервису машины (работает только как системное приложение). */
public final class PolyTest {
    private PolyTest() { }

    public static String run(int abilityCode, int methodCode, HashMap<String, String> params) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            Class<?> sm = Refl.forName("android.os.ServiceManager");
            java.lang.reflect.Method get = sm.getDeclaredMethod("getService", String.class);
            get.setAccessible(true);
            IBinder b = (IBinder) get.invoke(null, "polymeric_service");
            if (b == null) return "no polymeric_service";
            data.writeInterfaceToken("com.tinnove.polymericservice.IPolymericService");
            data.writeInt(abilityCode);
            data.writeInt(methodCode);
            data.writeMap(params);
            data.writeInt(1001);
            boolean ok = b.transact(1, data, reply, 0);
            StringBuilder sb = new StringBuilder("ok=" + ok + " size=" + reply.dataSize());
            if (reply.dataSize() > 0) {
                reply.readException();
                int has = reply.readInt();
                if (has == 1) {
                    sb.append(" code=").append(reply.readString());
                    sb.append(" msg=").append(reply.readString());
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return "ERR " + t;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
