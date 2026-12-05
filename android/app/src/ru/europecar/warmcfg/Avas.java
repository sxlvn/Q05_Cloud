package ru.q05cloud.app;

import java.util.HashMap;

/**
 * Низкоскоростной звук (AVAS) через polymeric_service.
 *
 * Коды методов взяты из com.wt.vehiclecenter (VehicleCenterMethod):
 *   2413 METHOD_VEHICLE_CENTER_SET_LOW_SPEED_PROMPT_TONE  {request_params_value: 1|0}
 *   2414 METHOD_VEHICLE_CENTER_GET_LOW_SPEED_PROMPT_TONE
 * Ability и транспорт — те же, что у брони (Reserve.call, ability 1101).
 */
public final class Avas {

    public static final int M_SET = 2413;
    public static final int M_GET = 2414;

    private Avas() { }

    /** true — звук включён, false — выключен. */
    public static String set(boolean on) {
        HashMap<String, Object> p = new HashMap<>();
        p.put("request_params_value", Integer.valueOf(on ? 1 : 0));
        return Reserve.call(M_SET, p);
    }

    public static String get() {
        return Reserve.call(M_GET, new HashMap<String, Object>());
    }
}
