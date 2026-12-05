package ru.q05cloud.app;

/**
 * Единая таблица протокола: все ID свойств, области и значения команд.
 *
 * Сведено из дизассемблера стороннего приложения (PROVENANCE.md,
 * PROVENANCE.md). Держим в одном месте, чтобы позже без
 * переделки всего проекта вынести таблицы в native и закрыть от чтения.
 */
final class Protocol {

    private Protocol() { }

    // ---------- Замки и двери ----------
    public static final int DOOR_LOCK = 0x16200B02;
    public static final int DOOR_VIRT = 0x314003EB;
    public static final int LOCK_PROP2 = 0x21403625;
    public static final int LOCK_VIRT2 = 0x31400603;
    public static final int MIRROR_VIRT = 0x31400354;
    public static final int MIRROR_PROP = 0x294034D5;
    public static final int CLIMATE_OFF_VIRT = 0x314003F5;
    public static final int UNLOCK_CLIMATE_VIRT = 0x31400116;
    public static final int[] DOOR_AREAS = {85, 1, 4, 16, 64};

    // ---------- Свет ----------
    public static final int LIGHT_VIRT = 0x314003D2;
    public static final int LIGHT_PROP = 0x29403478;
    public static final int LIGHT_AUX = 0x2140416A;
    public static final int[] LAMP_IDS = {0x31400506, 0x31400507, 0x31400508, 0x31400509};
    public static final int[] LAMP_AREAS = {5, 6, 7, 8};

    // ---------- Аварийка, гудок, «найти авто» ----------
    public static final int HAZARD_VIRT = 0x31400505;
    public static final int HAZARD_PROP_AREA = 4;
    public static final int HORN_A = 0x21404171;
    public static final int HORN_B = 0x21403613;
    public static final int LAMP_A = 0x214036F3;
    public static final int LAMP_B = 0x21404170;

    // ---------- Люк и шторка ----------
    public static final int SUNROOF_VIRT = 0x31400302;
    public static final int SUNROOF_PROP = 0x2140F036;
    public static final int SUNSHADE_VIRT = 0x31400303;
    public static final int SUNSHADE_PROP = 0x2140F037;

    // ---------- Плафон и сиденья ----------
    public static final int DOME_VIRT = 0x314003D5;
    public static final int DOME_PROP = 0x214034A9;
    public static final int SEAT_VIRT = 0x35400112;
    public static final int SEAT_PROP = 0x2940348C;

    // ---------- Багажник ----------
    public static final int TRUNK_VIRT = 0x31400313;
    public static final int TRUNK_PROP = 0x2940F038;
    public static final int TRUNK_ALT_VIRT = 0x36400311;

    // ---------- Окна ----------
    public static final int WINDOW_PROP = 0x13400BC0;
    public static final int WINDOW_VIRT = 0x33400301;
    public static final int[] WINDOW_AREAS = {16, 64, 256, 1024};
    public static final int WINDOW_ALL = 1360;

    // ---------- Стекло, климат ----------
    public static final int DEFROST_VIRT = 0x33400103;
    public static final int DEFROST_PROP = 0x13400504;
    public static final int HVAC_POWER = 0x35400101;
    public static final int HVAC_AC = 0x35400102;
    public static final int HVAC_AUTO = 0x35400104;
    public static final int HVAC_AIRFLOW = 0x35400107;
    public static final int HVAC_RECIRC = 0x35400108;
    public static final int HVAC_FAN = 0x35400109;
    public static final int HVAC_TEMP = 0x35600105;
    public static final int POWER_KEY = 0x15400510;
    public static final int STATE = 0x15400514;
    public static final int TEMP = 0x15600503;
    public static final int FAN = 0x25401908;

    // ---------- Пробуждение (как wakeUpVehicleMcuIfNeeded) ----------
    public static final int WAKE_IPO_EXIT = 0x21404000;
    public static final int WAKE_A = 0x21403537;
    public static final int WAKE_B = 0x2140F061;
    public static final int WAKE_C = 0x214035B4;
    public static final int WAKE_D = 0x21403698;
    public static final int WAKE_E = 0x2140416A;
    public static final int WAKE_F = 0x29403629;


    // ---------- Дополнительные свойства из Body/Climate/VCar ----------
    public static final int IGNITION_PROP = 0x11400400;
    public static final int HVAC_AREA = 15;
    public static final int HVAC_RECIRC_STATE = 0x15400508;
    public static final int HVAC_AIRFLOW_STATE = 0x15400501;
    public static final int CHARGE_SOC = 0x31400364;

    // Комфорт-набор (пробуждение климата)
    public static final int COMF_A = 0x294034CA;
    public static final int COMF_B = 0x21401906;
    public static final int COMF_C = 0x2140362B;
    public static final int COMF_D = 0x2140362C;
    public static final int COMF_E = 0x21403440;
    public static final int COMF_F = 0x21403626;
    public static final int COMF_G = 0x21400FA1;
    public static final int COMF_H = 0x2940367C;
    public static final int COMF_OFF = 0x294034B7;

    // Коды polymeric/seat сервиса (Air)
    public static final int POLY_SEAT_ABILITY = 1102;
    public static final int POLY_GET = 3003;
    public static final int POLY_SET = 3004;
    public static final int POLY_SEAT_GET = 3103;
    public static final int POLY_SEAT_SET = 3104;
    public static final int POLY_SDK = 1001;

    // ---------- Телеметрия заряда/шин (VCar) ----------
    public static final int VC_SOC = 0x3140057F;
    public static final int VC_BMS_CHRHSTS = 0x3140051A;
    public static final int VC_CHRGSTS = 0x3140028A;
    public static final int VC_CHRG_END_REASON = 0x31400664;
    public static final int VC_REMAIN_KM = 0x214034B4;
    public static final int VC_AC_GUN = 0x3140056E;
    public static final int VC_DC_GUN = 0x31400566;
    public static final int VC_CHARGE_STATUS = 0x31400367;
    public static final int VC_TARGET_SOC = 0x31400364;
    public static final int VC_CABLE = 0x31400517;
    public static final int VC_EXT_PWR = 0x31400538;
    public static final int VC_CHM_OUT = 0x31400539;
    public static final int VC_ERR_INFO = 0x3140057D;
    public static final int VC_ELOCK = 0x31400575;
    public static final int VC_CHRG_EDTE = 0x3140057E;
    public static final int VC_CHARGE_TIME = 0x31600219;
    public static final int VC_TYRE = 0x31410605;
    public static final int VC_TRUNK = 0x31400313;

    // ---------- EVS ----------
    public static final String EVS_SERVICE = "native.evsserver";
    public static final String EVS_DESCRIPTOR = "changan.car.evs.ICarEvsCoreService";
    public static final int EVS_TRANSACT = 4;
    public static final int EVS_START = 1001;
    public static final int EVS_STOP = 1002;
}
