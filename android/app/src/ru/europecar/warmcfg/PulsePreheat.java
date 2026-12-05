package ru.q05cloud.app;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import java.util.HashMap;
import java.util.Map;

/** Immediate pulse heating contract verified on SWC.5446. */
final class PulsePreheat {
    private static final String REQUEST_ALIAS = "vc_alias_pls_heat_set";

    private PulsePreheat() { }

    static boolean supported() {
        return "SWC.5446.RC281MCA203".equals(Build.DISPLAY);
    }

    static Boolean active(Context ctx) {
        if (!supported()) return null;
        Double state = Poly.numberAlias(ctx, "vc_alias_bat_heat_sts_fb");
        if (state == null) return null;
        if (state == 2) return true;
        if (state == 0 || state == 1 || state == 3) return false;
        return null;
    }

    static String describe(Boolean active) {
        if (active == null) return "Состояние подогрева неизвестно";
        return active ? "Импульсный подогрев включён" : "Импульсный подогрев выключен";
    }

    static synchronized String request(Context ctx, boolean start) {
        if (!supported()) return "Импульсный подогрев недоступен на этой прошивке";
        Boolean before = active(ctx);
        if (before != null && before == start) return describe(before);
        if (start) {
            if (before == null) return describe(null);
            if (!equalsValue(ctx, "vc_alias_vehicle_gear", 4)
                    || !equalsValue(ctx, "vc_alias_vehicle_speed", 0)
                    || !equalsValue(ctx, "vc_alias_parking_brake_status", 1)) {
                return "Запуск доступен на стоянке в P со стояночным тормозом";
            }
            if (!equalsValue(ctx, "vc_alias_alternating_charger_connect_state", 0)
                    || !equalsValue(ctx, "vc_alias_direct_charger_connect_state", 0)) {
                return "Проверьте, что зарядка отключена";
            }
            Double soc = Poly.numberAlias(ctx, "vc_alias_pcu_soc_dsp");
            if (soc == null || soc < 20 || soc > 100) {
                return "Для запуска нужен подтверждённый заряд от 20%";
            }
        }

        Map<String, Object> params = new HashMap<>();
        params.put("request_params_vs_alias", REQUEST_ALIAS);
        params.put("request_params_value", start ? 2 : 1);
        // This firmware can return null even when the request takes effect.
        Poly.call(ctx, 1101, 1004, params);

        long deadline = SystemClock.elapsedRealtime() + 5000L;
        do {
            Boolean current = active(ctx);
            if (current != null && current == start) return describe(current);
            SystemClock.sleep(250L);
        } while (SystemClock.elapsedRealtime() < deadline);
        return start ? "ГУ не подтвердило запуск подогрева" : "ГУ не подтвердило остановку подогрева";
    }

    private static boolean equalsValue(Context ctx, String alias, double expected) {
        Double value = Poly.numberAlias(ctx, alias);
        return value != null && value == expected;
    }
}
