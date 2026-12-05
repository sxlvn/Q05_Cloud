package ru.q05cloud.app;

/**
 * Единая точка рефлексии. Нужна для будущей обфускации (R8): правила keep
 * достаточно описать один раз здесь, а не искать Class.forName по всему проекту.
 */
final class Refl {

    private Refl() { }

    /** Class.forName через один вход, чтобы R8 не терял динамически загружаемые классы. */
    static Class<?> forName(String name) throws ClassNotFoundException {
        return Class.forName(name);
    }


    /** Class.forName с явным загрузчиком (используется в TboxHal). */
    static Class<?> forName(String name, boolean initialize, ClassLoader loader)
            throws ClassNotFoundException {
        return Class.forName(name, initialize, loader);
    }

    /** Class.forName без исключения: null, если класса нет. */
    static Class<?> forNameQuiet(String name) {
        try {
            return Class.forName(name);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Класс android.os.ServiceManager (единственное место, где он грузится). */
    static Class<?> serviceManagerClass() throws ClassNotFoundException {
        return Class.forName("android.os.ServiceManager");
    }

    /** IBinder сервиса по имени. */
    static android.os.IBinder binder(String name) {
        try {
            Class<?> sm = serviceManagerClass();
            java.lang.reflect.Method get = sm.getDeclaredMethod("getService", String.class);
            get.setAccessible(true);
            Object o = get.invoke(null, name);
            return o instanceof android.os.IBinder ? (android.os.IBinder) o : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Значение системного свойства. */
    static String prop(String key) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method get = cls.getMethod("get", String.class);
            Object v = get.invoke(null, key);
            return v == null ? null : v.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Установка системного свойства. */
    static boolean setProp(String key, String value) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method set = cls.getMethod("set", String.class, String.class);
            set.invoke(null, key, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Вызов метода по имени (для вендорских API). */
    static Object call(Object target, String method, Class<?>[] types, Object[] args) {
        try {
            java.lang.reflect.Method m = target.getClass().getMethod(method, types);
            return m.invoke(target, args);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Статический вызов в классе по имени. */
    static Object callStatic(String className, String method, Class<?>[] types, Object[] args) {
        try {
            Class<?> cls = Class.forName(className);
            java.lang.reflect.Method m = cls.getMethod(method, types);
            return m.invoke(null, args);
        } catch (Throwable t) {
            return null;
        }
    }
}
