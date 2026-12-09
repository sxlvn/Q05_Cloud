# Сборка Android-клиента

Инструкция для разработчика, который хочет проверить публичный Android-снимок. Это не инструкция по установке на автомобиль: готовый APK не предоставляется, а production-подпись и платформенные ключи в репозиторий не входят.

Публичный снимок соответствует исследовательской сборке 430. Текущая локальная сборка на ГУ — 507 / 5.67.116-q05cloud-app; её исходники и APK в этот репозиторий не входят.

## Что понадобится

`android/app/build.ps1` рассчитан на Windows PowerShell и ожидает локальный каталог `android/tools`:

| Путь | Что это |
|---|---|
| `android/tools/jdk/` | JDK с `javac`, `jar`, `keytool` |
| `android/tools/jdk.zip` | Архив JDK для первичной распаковки |
| `android/tools/build-tools_r34-windows.zip` | Android build-tools 34 |
| `android/tools/platform-33_r02.zip` | Android platform 33 (`android.jar`) |
| `android/tools/r8.jar` | R8 для сборки с `-R8` |
| `android/tools/platform.pk8.der` | Приватный платформенный ключ подписи |
| `android/tools/platform.x509.pem` | Сертификат платформенного ключа |

Альтернативно ключи ищутся в `android/keys/platform.pk8.der` и `android/keys/platform.x509.pem`.

В публичном репозитории `android/tools` и `android/keys` отсутствуют. Скачать build-tools и platform можно из Android SDK, но платформенный ключ AOSP/прошивки — нет: он должен совпадать с ключом конкретного головного устройства. Без него подпись не пройдёт, даже в режиме `-Preview`.

## Режимы сборки

### Preview

```powershell
.\android\app\build.ps1 -Preview
```

- Использует `AndroidManifest.preview.xml`.
- `versionCode=317`, `versionName=5.67.2`.
- Не содержит `android.uid.system`, `android:persistent` и `android:process="com.wt.funbox"`.
- Не выполняет production-проверку сертификата.
- Результат: `android/app/Q05Cloud-preview.apk`.
- Подпись всё равно выполняется платформенным ключом из `tools/` или `keys/`.

### Production

```powershell
.\android\app\build.ps1
```

- Использует `AndroidManifest.xml`.
- `versionCode=430`, `versionName=5.67.38-q05cloud-secure`.
- Проверяет наличие `android:sharedUserId="android.uid.system"`, `android:persistent="true"` и `android:process="com.wt.funbox"`.
- После сборки проверяет package/version, launcher `HmiV4Activity`, список сервисов и сертификат с SHA-256 `c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8`.
- Результат: `android/app/Q05Cloud-v5.67.38-q05cloud-secure.apk`, копируется в `android/app/warmcfg.apk`.

Именно production-сборка требует платформенный ключ, совместимый с прошивкой. Без него `apksigner` завершится ошибкой, а проверка сертификата не пройдёт.

### R8

```powershell
.\android\app\build.ps1 -R8
```

Дополнительно прогоняет R8 с `proguard-rules.pro`. Требуется `android/tools/r8.jar`.

## Что делает build.ps1

1. Распаковывает JDK, build-tools и platform из `android/tools/*.zip`, если каталоги ещё не созданы.
2. Запускает `aapt2 compile` и `aapt2 link` с `--min-sdk-version 28 --target-sdk-version 30`.
3. Компилирует все `.java` из `android/app/src` через `javac -source 8 -target 8`.
4. При `-R8` прогоняет R8, иначе использует обычные классы.
5. Собирает `classes.jar` и прогоняет `d8` с `--min-api 26`.
6. Упаковывает `classes.dex` и assets в APK; каталог `assets/tts` исключается.
7. Выполняет `zipalign` и `apksigner sign`.
8. Для production проверяет APK и копирует его в `warmcfg.apk`.

Скрипт создаёт `debug.keystore`, но для подписи использует платформенные `platform.pk8.der` и `platform.x509.pem`. Заменить их debug-ключом в текущем скрипте нельзя без изменения кода.

## Проверки

### JVM-тесты OTA

```powershell
.\android\tests\run-local-ota-tests.ps1
```

Скрипт ожидает `android/tools/jdk/bin/java.exe` и запускает:

- `InMemoryTestRunner.java` — компилирует OTA-классы и `OtaVerifierTest` в память, генерирует тестовую EC-пару и проверяет манифест/политику;
- `CompileAllRunner.java` — компилирует все Android-исходники с `android/tools/platform/android.jar`.

Без JDK и `android.jar` проверки не запускаются. Успешный вывод `CompileAllRunner` выглядит как `SOURCES <n> ERRORS 0`.

### Серверные тесты

```powershell
pnpm test
```

Проверяют Worker, роли, команды, расписание, OTA-маршруты и лимиты. Android-сборка в них не входит.

## Ограничения

- Публичный Android-снимок не проверялся на воспроизводимую сборку: инструменты и ключи не опубликованы.
- Платформенный ключ AOSP/прошивки не является публичным достоянием; его нельзя добавить в репозиторий.
- `-Preview` не даёт системных прав и не позволяет управлять автомобилем.
- Production-сборка привязана к одной конфигурации: C281MCA2, SDA OS-N 1.2.1, `SWC.5446.RC281MCA203`.
- APK, `warmcfg.apk`, аудио и приватные ключи в репозиторий не входят.
