package ru.q05cloud.app;

import android.os.IBinder;
import android.os.Parcel;

/**
 * Чтение «виртуальных» автомобильных свойств (virtualcar_service) — того же
 * источника, из которого берёт данные лаунчер (заряд 76 %, остаток км).
 * Через CarPropertyManager эти id недоступны, а через этот binder — да.
 *
 *   virtualcar_service : com.openos.virtualcar.IVirtualCar
 *     getVirtualCarService("virtualcar_property_service") -> IBinder
 *       IVirturalCarProperty.getValue(id, area) -> VirtualCarValue
 */
public final class VCar {

    private static final String SVC = "virtualcar_service";
    private static final String DESC = "com.openos.virtualcar.IVirtualCar";
    private static final String PROP = "virtualcar_property_service";
    private static final String PROP_DESC = "com.openos.virtualcar.IVirturalCarProperty";

    public static final int SOC = Protocol.VC_SOC;           // ID_PCU_SOC_DSP — реальный процент (76)
    public static final int BMS_CHRHSTS = Protocol.VC_BMS_CHRHSTS;
    public static final int CHRGSTS = Protocol.VC_CHRGSTS;
    public static final int CHRG_END_REASON = Protocol.VC_CHRG_END_REASON;
    public static final int REMAIN_KM = Protocol.VC_REMAIN_KM;     // SENSOR_TYPE_EV_REMAINING
    public static final int AC_GUN = Protocol.VC_AC_GUN;        // ID_PHEV_AC_CHRG_CNCTR_STS
    public static final int DC_GUN = Protocol.VC_DC_GUN;        // ID_PHEV_DC_CHRG_CNCTR_STS
    public static final int CHARGE_STATUS = Protocol.VC_CHARGE_STATUS; // ID_CHARGE_STATUS (area 0/1)
    public static final int TARGET_SOC = Protocol.VC_TARGET_SOC;    // ID_CHARGE_SOC_PERCENT
    public static final int CABLE = Protocol.VC_CABLE;         // ID_PHEV_CHRG_CBL_CONNTD
    public static final int EXT_PWR = Protocol.VC_EXT_PWR;       // ID_EXT_CHARGE_PWR
    public static final int CHM_OUT = Protocol.VC_CHM_OUT;       // ID_CHM_OUTPUT_STATUS
    public static final int ERR_INFO = Protocol.VC_ERR_INFO;      // ID_BMS_CHRG_ERR_INFO
    public static final int ELOCK = Protocol.VC_ELOCK;         // ID_ELOCK_UNCLSD_CHRGN
    public static final int CHRG_EDTE = Protocol.VC_CHRG_EDTE;     // ID_PCU_CHRG_EXTEND_EDTE (это +км, не время!)
    /** Оставшееся время зарядки, минуты — area 6 (vc_alias_charge_time). */
    public static final int CHARGE_TIME = Protocol.VC_CHARGE_TIME;   // ID_PHEV_STATUS_FEEDBACK
    /** Давление в шинах: area 0 — значения, area 1 — флаги предупреждений по колёсам. */
    public static final int TYRE = Protocol.VC_TYRE;          // ID_IP_TYRE_PRESSURE
    /** Багажник: area 0 — положение (2 = закрыт), area 1 — служебный флаг. */
    public static final int TRUNK = Protocol.VC_TRUNK;         // ID_DOOR_TRUNK_POS

    private static IBinder sProp;

    private VCar() { }

    private static IBinder prop() {
        if (sProp != null && sProp.isBinderAlive()) return sProp;
        try {
            Class<?> sm = Refl.forName("android.os.ServiceManager");
            IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, SVC);
            if (b == null) return null;
            Parcel d = Parcel.obtain();
            Parcel r = Parcel.obtain();
            try {
                d.writeInterfaceToken(DESC);
                d.writeString(PROP);
                b.transact(2, d, r, 0);
                r.readException();
                sProp = r.readStrongBinder();
            } finally {
                r.recycle();
                d.recycle();
            }
        } catch (Throwable t) {
            sProp = null;
        }
        return sProp;
    }

    private static Object propertyManager;

    static synchronized boolean setInt(android.content.Context ctx, int id, int area, int value) {
        if (propertyManager == null) {
            for (String pkg : new String[]{"com.wt.tinnovecoreservice", "com.wt.vehiclecenter"}) {
                try {
                    String path = ctx.getPackageManager().getApplicationInfo(pkg, 0).sourceDir;
                    ClassLoader loader = new dalvik.system.PathClassLoader(path, ClassLoader.getSystemClassLoader());
                    Class<?> cls = loader.loadClass("com.openos.virtualcar.VirtualCar");
                    Object car = cls.getMethod("createVirtualCar").invoke(null);
                    propertyManager = cls.getMethod("getVirtualCarManager", String.class).invoke(car, PROP);
                    if (propertyManager != null) break;
                } catch (Exception ignored) { }
            }
        }
        if (propertyManager == null) return false;
        try {
            Object result = propertyManager.getClass().getMethod("setValue", int.class, int.class, Object.class)
                    .invoke(propertyManager, id, area, value);
            return !(result instanceof Number && ((Number) result).intValue() < 0)
                    && !Boolean.FALSE.equals(result);
        } catch (Exception e) {
            propertyManager = null;
            return false;
        }
    }

    /** Значение свойства или null. */
    public static Object get(int id) {
        return get(id, 0);
    }

    public static Object get(int id, int area) {
        try {
            IBinder b = prop();
            if (b == null) return null;
            Parcel d = Parcel.obtain();
            Parcel r = Parcel.obtain();
            try {
                d.writeInterfaceToken(PROP_DESC);
                d.writeInt(id);
                d.writeInt(area);
                b.transact(3, d, r, 0);
                r.readException();
                if (r.readInt() == 0) return null;
                r.readInt();                 // categoryId
                r.readInt();                 // funcId
                r.readInt();                 // areaId
                r.readInt();                 // code
                r.readLong();                // timestamp
                r.readString();              // тип значения
                return r.readValue(VCar.class.getClassLoader());
            } finally {
                r.recycle();
                d.recycle();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /** Поддерживает ли сервис свойство (isSupport). */
    public static boolean support(int id) {
        try {
            IBinder b = prop();
            if (b == null) return false;
            Parcel d = Parcel.obtain();
            Parcel r = Parcel.obtain();
            try {
                d.writeInterfaceToken(PROP_DESC);
                d.writeInt(id);
                d.writeInt(0);
                b.transact(4, d, r, 0);
                r.readException();
                return r.readInt() != 0;
            } finally {
                r.recycle();
                d.recycle();
            }
        } catch (Throwable t) {
            return false;
        }
    }

    public static String supportList() {
        StringBuilder sb = new StringBuilder();
        int[] ids = {SOC, BMS_CHRHSTS, CHRGSTS, CHRG_END_REASON, REMAIN_KM,
                0x31400253, 0x31400254, 0x31400259};
        for (int id : ids) {
            sb.append(String.format("0x%08x:%s ", id, support(id) ? "да" : "нет"));
        }
        return sb.toString().trim();
    }

    /** Значение как int или null. */
    public static Integer intValue(int id) {
        return intValue(id, 0);
    }

    public static Integer intValue(int id, int area) {
        Object v = get(id, area);
        return v instanceof Number ? Integer.valueOf(((Number) v).intValue()) : null;
    }

    /** Оставшееся время до лимита зарядки, минуты; -1 если неизвестно. */
    public static int chargeMinutes() {
        Integer v = intValue(CHARGE_TIME, 6);
        // 8191 (0x1FFF) и подобные — служебное «нет данных», а не 5 часов.
        // 960 минут (16 ч) и выше для этой машины тоже нереальны: это мусор.
        if (v == null || v <= 0 || v >= 960) return -1;
        return v.intValue();
    }

    /** Процент заряда 0..100 или -1. */
    public static int soc() {
        Object v = get(SOC);
        if (v instanceof Number) {
            float f = ((Number) v).floatValue();
            if (f >= 0f && f <= 100f) return Math.round(f);
            if (f > 100f && f <= 10000f) return Math.round(f / 100f);   // если пришло в сотых
        }
        return -1;
    }

    public static String probe() {
        StringBuilder sb = new StringBuilder();
        sb.append("SOC=").append(get(SOC)).append(' ');
        sb.append("ACgun=").append(get(AC_GUN)).append(' ');
        sb.append("DCgun=").append(get(DC_GUN)).append(' ');
        sb.append("CBL=").append(get(CABLE)).append(' ');
        sb.append("CHR0=").append(get(CHARGE_STATUS, 0)).append(' ');
        sb.append("CHR1=").append(get(CHARGE_STATUS, 1)).append(' ');
        sb.append("PWR=").append(get(EXT_PWR)).append(' ');
        sb.append("CHM=").append(get(CHM_OUT)).append(' ');
        sb.append("ERR=").append(get(ERR_INFO)).append(' ');
        sb.append("LCK=").append(get(ELOCK)).append(' ');
        sb.append("EDTE=").append(get(CHRG_EDTE)).append(' ');
        sb.append("CHTIME=").append(get(CHARGE_TIME, 6)).append(' ');
        sb.append("LIMIT=").append(get(0x314006FE)).append(' ');
        sb.append("MACSET=").append(get(0x31400730)).append(' ');
        sb.append("SOCPCT=").append(get(0x31400364));
        return sb.toString().trim();
    }
}
