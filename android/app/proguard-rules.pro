# Правила R8 для release-сборки (сейчас НЕ включены).
#
# Включаются только явным флагом: app\build.ps1 -R8
# Включать в самом конце, когда код перестанет часто меняться.
#
# ВАЖНО: сборка идёт через javac + d8, без AGP, поэтому R8 не читает
# AndroidManifest автоматически. Все компоненты нужно перечислить правилами.

# --- общие атрибуты ---
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# --- единая точка рефлексии ---
# Через Refl грузятся только внешние классы (фреймворк и вендор), но сам
# хелпер и таблица протокола должны остаться, чтобы правила были понятны R8.
-keep class ru.q05cloud.app.Refl { *; }
-keep class ru.q05cloud.app.Protocol { *; }

# --- компоненты приложения (перечислены из AndroidManifest) ---
-keep class ru.q05cloud.app.MainActivity { *; }
-keep class ru.q05cloud.app.BookService { *; }
-keep class ru.q05cloud.app.VoiceService { *; }
-keep class ru.q05cloud.app.RemoteService { *; }
-keep class ru.q05cloud.app.ShutdownReceiver { *; }
-keep class ru.q05cloud.app.CmdReceiver { *; }
-keep class ru.q05cloud.app.SeatOffReceiver { *; }
-keep class ru.q05cloud.app.WakeReceiver { *; }
-keep class ru.q05cloud.app.PulseReceiver { *; }
-keep class ru.q05cloud.app.WatchReceiver { *; }
-keep class ru.q05cloud.app.BookReceiver { *; }

# --- подстраховка для любых компонентов, добавленных позже ---
-keep class * extends android.app.Activity { *; }
-keep class * extends android.app.Service { *; }
-keep class * extends android.content.BroadcastReceiver { *; }
-keep class * extends android.content.ContentProvider { *; }

# --- вендорские и фреймворковые классы грузятся по имени ---
# R8 не должен на них ругаться: их нет в APK, они в системе/других пакетах.
-dontwarn android.car.**
-dontwarn com.openos.**
-dontwarn com.incall.**
-dontwarn com.tinnove.**
-dontwarn com.wt.**
-dontwarn vendor.**

# --- логи в release убираем (меньше информации для анализа копирайтеров) ---
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}

# --- не трогаем метаданные отражения для JSON/сериализации ---
-keepnames class org.json.**
