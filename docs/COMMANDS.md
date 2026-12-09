# Команды автомобиля

Справочник по командному слою Q05 Cloud для изучения исходников. Это не инструкция по установке и не руководство по управлению автомобилем: команды выполняет Android-приложение на головном устройстве, а не серверный Worker.

Публичный снимок собран под одну проверенную конфигурацию — Changan Qiyuan Q05, ГУ C281MCA2, `SWC.5446.RC281MCA203`. ID свойств и последовательности зависят от прошивки; на другой машине их нужно проверять отдельно.

## Кто выполняет команды

```text
Браузер / PWA
   │ POST /api/command
   ▼
Cloudflare Worker / workerd: проверка роли и белого списка
   │ очередь
   ▼
Android-клиент: Remote.exec()
   ▼
Body / BodyExact / Climate / Poly / VCar
   ▼
Штатные свойства и сервисы прошивки
```

Worker только ставит команду в очередь. Автомобильные команды выполняются в Android-клиенте; серверный белый список ограничивает то, что можно отправить из браузера.

## Системные условия

Для выполнения команд нужны все условия сразу:

- системный UID `android.uid.system` и подпись, совместимая с прошивкой;
- пакет `ru.q05cloud.app` в `/system/etc/car_white_list.json`;
- root/ADB и доступ к вендорным сервисам `polymeric_service`, `virtualcar_service`;
- включённый и разбуженный MCU для большинства команд кузова;
- совместимая прошивка. В публичном снимке `Protocol.java` содержит жёстко зашитые ID, а не профиль `CarParams`.

Без системных прав и whitelist команды возвращают ошибку доступа к свойствам, даже если код вызван правильно.

## Формат команды

`Remote.exec()` принимает строку. Первое слово — команда, остаток — аргументы:

```text
lock
windows 50
window 0 100
climate on 22.5
climate fan 4
chargelimit 80
pulse_preheat start
```

Команды без распознавания игнорируются и возвращают `null`; ответ уходит в журнал и в канал ntfy/облако.

## Команды кузова и салона

| Команда | Аргументы | Обработчик | Что делает | Ключевые ID |
|---|---|---|---|---|
| `lock`, `doors_lock` | — | `BodyExact.lockDoors` | Закрывает двери, складывает зеркала, отключает климат | `DOOR_LOCK`, `DOOR_VIRT`, `LOCK_PROP2`, `LOCK_VIRT2`, `MIRROR_VIRT`, `MIRROR_PROP`, `CLIMATE_OFF_VIRT` |
| `unlock`, `doors_unlock` | — | `BodyExact.unlockDoors` | Открывает двери и зеркала; `MIRROR_PROP` меняется только при закрытии | те же, значения инвертированы |
| `windows` | `off`, `close`, `15`, `100`, `0..100` | `BodyExact.windows` | Все стёкла в процентах | `WINDOW_VIRT`, `WINDOW_PROP`, `WINDOW_ALL` |
| `window` | `<0..3> <0..100>` | `BodyExact.windowSingle` | Одно стекло; зоны 0–3 | `WINDOW_VIRT`, `WINDOW_PROP` |
| `window_set` | `<fl\|fr\|rl\|rr\|all> <0..100>` | `BodyExact.windowSingle` / `windows` | Одно стекло по имени или все | `WINDOW_AREAS`, `WINDOW_ALL` |
| `windows_close` | — | `BodyExact.windows(0)` | Закрыть все | `WINDOW_ALL` |
| `windows_open` | — | `BodyExact.windows(100)` | Открыть все | `WINDOW_ALL` |
| `windows_vent` | — | `BodyExact.windows(15)` | Проветривание | `WINDOW_ALL` |
| `trunk`, `trunk_open` | `get`, `open`, `close` | `BodyExact.trunkState` | Открыть/закрыть/прочитать багажник | `TRUNK_VIRT`, `TRUNK_PROP`, `TRUNK_ALT_VIRT` |
| `trunk_toggle` | — | `BodyExact.trunkState` | Инвертировать положение | те же |
| `sunroof`, `sunroof_set` | `0..100` | `BodyExact.sunroof` | Люк в процентах | `SUNROOF_VIRT`, `SUNROOF_PROP` |
| `sunshade`, `sunshade_set` | `0..100` | `BodyExact.sunshade` | Шторка в процентах | `SUNSHADE_VIRT`, `SUNSHADE_PROP` |
| `dome`, `dome_light` | `on`, `off` | `BodyExact.dome` | Плафон | `DOME_VIRT`, `DOME_PROP` |
| `mirror`, `mirrors_fold` | `fold`, `unfold` | `Body.mirrors` | Складывание зеркал | `MIRROR_VIRT`, `MIRROR_PROP` |
| `seatctl` | `<driver\|passenger> <heat\|vent> <0..3>` | `BodyExact.seatHeat` / `Body.controlSeat` | Подогрев/вентиляция сиденья | `SEAT_VIRT`, `SEAT_PROP` |
| `seat_heat_fl`, `seat_heat_fr` | `0..3` | `BodyExact.seatHeat` | Подогрев переднего сиденья | `SEAT_VIRT`, `SEAT_PROP` |
| `seat` | `<1\|2> <0..3>` | `Body.seat` | Уровень сиденья | `SEAT_PROP` |
| `sentry` | `off` | `Body.sentry` | Охрана | `persist.gard.mode`, `vswidget.to.sentinelmode` |
| `sentry_mode_toggle` | `off` | `Body.sentry` | Алиас охраны | те же |
| `volume`, `set_volume` | `0..100` | `BodyExact.volume` | Громкость медиа | `AudioManager` |
| `screen` | `on`, `off` | `BodyExact.screen` | Экран ГУ | `sys.hu.screen`, `/proc/fayctrl` |

### Замки: что именно отправляется

`BodyExact.sendDoorActuators(close)` использует несколько независимых каналов:

1. broadcast `vswidget.to.doorlock`: `2` — закрыть, `1` — открыть;
2. `VCar.setInt(DOOR_VIRT, 0, 2|1)`;
3. `Body.setBool(DOOR_LOCK, area, close)` для площадок `85, 1, 4, 16, 64`;
4. `Body.setInt(LOCK_PROP2, 0, 1|2)`;
5. `VCar.setInt(LOCK_VIRT2, 0, 2|1)`;
6. зеркала: broadcast `vswidget.to.foldmirror`, `MIRROR_VIRT`, а при закрытии — `MIRROR_PROP` (area `7`).

При закрытии дополнительно вызывается `CLIMATE_OFF_VIRT` (area `4`, значение `0`). Это не «одна команда», а набор записей; часть может не подтвердиться, если MCU спит.

### Стёкла: зоны и подтверждение

- `WINDOW_ALL = 1360` — все четыре стекла.
- Зоны: `16` — переднее левое, `64` — переднее правое, `256` — заднее левое, `1024` — заднее правое.
- `BodyExact.sendWindow` пишет в `WINDOW_VIRT` и `WINDOW_PROP`, а также в два дополнительных ID, которых нет в `Protocol`: `0x21403437` (значения `3`/`4`) и `0x2140F398` (значения `1`/`2`).
- `windows` до 10 раз читает `WINDOW_PROP` и считает команду подтверждённой, если совпали хотя бы 3 зоны.

## Свет, поиск и сигналы

| Команда | Аргументы | Обработчик | Что делает | Режим/ID |
|---|---|---|---|---|
| `lightmode` | `off`, `position`, `auto` | `BodyExact.headlightMode` | Режим света | `1` off, `2` position, `4` auto |
| `lights_auto` | — | `BodyExact.headlightMode(4)` | Автосвет | `LIGHT_VIRT`, `LIGHT_PROP` |
| `lights_lowbeam`, `lights_on` | — | `BodyExact.headlightMode(3)` | Ближний свет | `LIGHT_AUX`, `LAMP_IDS` |
| `lights_off`, `lightsalloff` | — | `BodyExact.headlightMode(1)` | Выключить свет | `LIGHT_VIRT`, `LIGHT_PROP` |
| `headlights` | `on`, `off` | `BodyExact.headlightMode` | Включить/выключить с проверкой | `3` / `1` |
| `find`, `find_car` | — | `BodyExact.flashLights(false)` | Моргание без гудка | `HAZARD_VIRT`, `LAMP_A/B`, `LIGHT_AUX` |
| `lights_flash`, `flash` | — | `BodyExact.flashLights(false)` | Моргание | те же |
| `horn`, `horn_beep` | — | `BodyExact.hornOnly` | Один гудок | `HORN_A`, `HORN_B` |
| `lights_honk`, `find_flash_horn` | — | `BodyExact.flashLights(true)` | Моргание и гудок | `HORN_A/B`, `LAMP_A/B` |
| `hazard_flash` | — | `BodyExact.hazardFlashOnly` | 4 моргания аварийкой | `HAZARD_VIRT`, `LIGHT_PROP` area `4` |

Режимы `headlightMode`: `1` выключен, `2` габариты, `3` ближний, `4` авто. Для режимов 2/3 включается `LIGHT_AUX`, затем `LIGHT_VIRT` и `LIGHT_PROP` (area `11`); для 1/4 дополнительно сбрасывается аварийка.

## Климат

В сборке 507 запуск климата вынесен в `ClimateSession`; публичный Android-снимок 430 содержит более старую реализацию. Подробно — [CLIMATE.md](CLIMATE.md).

| Команда | Аргументы | Обработчик | Что делает |
|---|---|---|---|
| `climate` | `on <temp> [minutes]`, `off`, `temp <C>`, `fan <1..8>`, `airflow <1..7>`, `recirc on\|off`, `ac\|auto\|defrost\|rearheat on\|off` | `ClimateSession` / `Climate` / `Body` | Основная команда климата; длительность 5–180 минут, по умолчанию 20 |
| `climate` без аргументов | — | `Climate.isOn` | Вернуть состояние, температуру и сессию |
| `climate_power`, `hvac_power` | `on`, `off` | `ClimateSession.start` / `cancel` | Включение/остановка через сессию |
| `climate_temp`, `climate_set_temp`, `hvac_temp` | `<C>` | `Climate.applyTempAsync` | Температура; требует включённого климата |
| `climate_ac`, `hvac_ac` | `off` | `Body.setClimateMode("ac")` | Кондиционер |
| `climate_auto`, `hvac_auto` | `off` | `Body.setClimateMode("auto")` | Авторежим |
| `climate_recirc`, `hvac_recirc` | `off` | `Body.setClimateRecirc` | Рециркуляция |
| `climate_fan`, `hvac_fan` | `1..8` | `Body.setClimateFan` | Вентилятор |
| `climate_airflow`, `climate_airflow_mode`, `climate_airflow_toggle` | `1..7` | `Body.setClimateAirflow` | Направление воздуха |
| `climate_defrost`, `hvac_defrost`, `climate_defrost_rear` | `off` | `Climate.defrost` | Обогрев стекла |
| `climate_rear_defrost`, `climate_mirror_heat` | `off` | `Climate.mirrorHeat` | Обогрев зеркал |
| `climate_preset` | — | `Booker.bookDirect` | Запуск климата по брони |
| `climate_schedule_set` | `HH:MM` | `Booker.saveDepartureHHmm` | Задать время |
| `climate_schedule` | — | `Reserve.get` | Прочитать расписание |
| `timer` | `<1\|2> <HH:MM> [days] [temp] [min]`, `<1\|2> off` | `Timers` | Таймеры климата |
| `book` | `time HH:MM`, `cancel`, `get` | `Booker` | Бронь/расписание |

Климатические ID: `HVAC_POWER`, `HVAC_AC`, `HVAC_AUTO`, `HVAC_AIRFLOW`, `HVAC_RECIRC`, `HVAC_FAN`, `HVAC_TEMP`, `HVAC_AREA`, плюс `DEFROST_VIRT`, `DEFROST_PROP`, `COMF_*`.

Браузерный whitelist разрешает `climate on <temp>` без длительности; `climate on <temp> <minutes>` доступен администратору/внутреннему каналу. В отчёт 507 добавлено поле `climateSession`.

## Батарея и заряд

| Команда | Аргументы | Обработчик | Что делает |
|---|---|---|---|
| `battery_preheat` | `state`, `init`, `on`, `off`, `on HH:MM`, `off HH:MM` | `BatteryPreheat` | Штатный подогрев АКБ по расписанию |
| `support12v`, `12v` | `on <5..30>`, `start <5..30>`, `off`, `state`, `<5..30>` | `Support12v.request` | Подзарядка АКБ 12 В; нужны P, SOC ≥ 20% и совместимая прошивка |
| `battery_preheat_schedule` | `[HH:MM]` | `BatteryPreheat.schedule` | Расписание подогрева |
| `pulse_preheat` | `start`, `stop` | `PulsePreheat.request` | Импульсный подогрев; только `SWC.5446.RC281MCA203` |
| `chargelimit`, `set_charge_limit` | `50..100` | `Poly.setChargeLimit` | Лимит заряда |
| `health`, `battery_health` | — | `Health.report` | Диагностика АКБ |
| `trips`, `trip_energy` | — | `TripInfo.report` | Поездки и расход |
| `gps` | — | `Gps.requestFix` | Координаты |

`pulse_preheat start` дополнительно проверяет: режим P, скорость 0, стояночный тормоз, отсутствие зарядки, SOC 20–100. Команда отправляет `vc_alias_pls_heat_set` через `polymeric_service` (ability `1101`, method `1004`) и ждёт подтверждения `vc_alias_bat_heat_sts_fb` до 5 секунд.

`support12v` пишет минуты в `V12_TARGET` (`0x314003F5`, area `4`), ставит локальный таймер и по истечении снимает `0` и пробуждающие сигналы. В отчёт добавляется объект `v12` с напряжением, историей `s24`/`s7` и таймером. Подробнее — [12V.md](12V.md).

## Что разрешено из браузера

Белый список находится в `server/worker.js` (`isUserCommand`). Администратор может отправить любую команду, поэтому его ключ считается корневым.

Из веб-интерфейса разрешены, в частности:

- `lock`, `unlock`, `trunk`, `trunk close`, `find`, `sentry`, `sentry off`;
- `headlights on|off`, `lightmode off|position|auto`, `lightsalloff`, `lights_flash`, `lights_honk`, `hazard_flash`, `horn`, `horn_beep`, `find_flash_horn`;
- `windows off|15|100`, `window <0..3> <pct>`;
- `climate on|off|temp|fan|airflow|recirc|ac|auto|defrost|rearheat`;
- `battery_preheat`, `battery_preheat_schedule`, `pulse_preheat start|stop`;
- `chargelimit`, `timer 1|2 off`, `book time|cancel`;
- `health`, `battery_health`, `trips`, `trip_energy`, `gps`.

Команды `windows_open`, `sunroof`, `screen`, `lights_auto`, `lights_on`, `lights_lowbeam`, диагностика `shell`/`cprop`/`set_prop`, камеры, OTA и `update` из браузера не разрешены. `dome`, `mirror` и `seatctl` разрешены. Остальные команды доступны администратору или через внутренний канал.

## Диагностические команды

Эти команды не являются пользовательскими и требуют административного доступа:

`shell`, `sh`, `cget`, `cprop`, `get_prop`, `set_prop`, `diag`, `diag_props`, `log`, `settings`, `setting`, `adbtcp`, `fetch`, `evsshot`, `evsstop`, `cambench`, `camshot`, `camids`, `camera_snap`, `ota_update`, `update`, `updatecheck`.

`shell` и `set_prop` дают прямой доступ к системе и свойствам автомобиля; в публичном репозитории они присутствуют как часть исследования, но не должны использоваться без понимания последствий.

## Ключевые константы протокола

Полная таблица — в [`Protocol.java`](../android/app/src/ru/europecar/warmcfg/Protocol.java). Ниже основные группы.

### Кузов

| Константа | Значение | Назначение |
|---|---|---|
| `DOOR_LOCK` | `0x16200B02` | Замки, boolean по площадкам |
| `DOOR_VIRT` | `0x314003EB` | Виртуальное свойство замков |
| `LOCK_PROP2` | `0x21403625` | Состояние замка: 1 закрыто, 2 открыто |
| `LOCK_VIRT2` | `0x31400603` | Виртуальное состояние замка |
| `MIRROR_VIRT` | `0x31400354` | Зеркала: 1 сложены, 2 разложены |
| `MIRROR_PROP` | `0x294034D5` | Складывание зеркал, area 7 |
| `CLIMATE_OFF_VIRT` | `0x314003F5` | Отключение климата при закрытии |
| `UNLOCK_CLIMATE_VIRT` | `0x31400116` | Связанное свойство климата |
| `DOOR_AREAS` | `85, 1, 4, 16, 64` | Площадки дверей |

### Свет и сигналы

| Константа | Значение | Назначение |
|---|---|---|
| `LIGHT_VIRT` | `0x314003D2` | Виртуальный режим света |
| `LIGHT_PROP` | `0x29403478` | Режим света, area 11 |
| `LIGHT_AUX` | `0x2140416A` | Вспомогательное свойство света |
| `LAMP_IDS` | `0x31400506..09` | Четыре лампы |
| `LAMP_AREAS` | `5, 6, 7, 8` | Площадки ламп |
| `HAZARD_VIRT` | `0x31400505` | Аварийка: 2 вкл, 1 выкл |
| `HAZARD_PROP_AREA` | `4` | Area аварийки в `LIGHT_PROP` |
| `HORN_A` | `0x21404171` | Гудок |
| `HORN_B` | `0x21403613` | Гудок |
| `LAMP_A` | `0x214036F3` | Поиск/моргание |
| `LAMP_B` | `0x21404170` | Поиск/моргание |

### Люк, плафон, сиденья, багажник, окна

| Константа | Значение | Назначение |
|---|---|---|
| `SUNROOF_VIRT` | `0x31400302` | Люк |
| `SUNROOF_PROP` | `0x2140F036` | Люк, значение `pct + 1` |
| `SUNSHADE_VIRT` | `0x31400303` | Шторка |
| `SUNSHADE_PROP` | `0x2140F037` | Шторка, значение `pct + 103` |
| `DOME_VIRT` | `0x314003D5` | Плафон |
| `DOME_PROP` | `0x214034A9` | Плафон |
| `SEAT_VIRT` | `0x35400112` | Сиденья |
| `SEAT_PROP` | `0x2940348C` | Сиденья |
| `TRUNK_VIRT` | `0x31400313` | Багажник |
| `TRUNK_PROP` | `0x2940F038` | Багажник |
| `TRUNK_ALT_VIRT` | `0x36400311` | Багажник без электропривода |
| `WINDOW_PROP` | `0x13400BC0` | Стёкла, area зоны |
| `WINDOW_VIRT` | `0x33400301` | Виртуальное управление стёклами |
| `WINDOW_AREAS` | `16, 64, 256, 1024` | Зоны стёкол |
| `WINDOW_ALL` | `1360` | Все стёкла |

### Климат и пробуждение

| Константа | Значение | Назначение |
|---|---|---|
| `DEFROST_VIRT` | `0x33400103` | Обогрев стекла |
| `DEFROST_PROP` | `0x13400504` | Обогрев стекла |
| `HVAC_POWER` | `0x35400101` | Климат вкл/выкл |
| `HVAC_AC` | `0x35400102` | Кондиционер |
| `HVAC_AUTO` | `0x35400104` | Авто |
| `HVAC_AIRFLOW` | `0x35400107` | Направление воздуха |
| `HVAC_RECIRC` | `0x35400108` | Рециркуляция |
| `HVAC_FAN` | `0x35400109` | Вентилятор |
| `HVAC_TEMP` | `0x35600105` | Температура |
| `HVAC_AREA` | `15` | Area климата |
| `POWER_KEY` | `0x15400510` | Питание/зажигание |
| `STATE` | `0x15400514` | Состояние |
| `TEMP` | `0x15600503` | Температура |
| `FAN` | `0x25401908` | Вентилятор |
| `HVAC_RECIRC_STATE` | `0x15400508` | Состояние рециркуляции |
| `HVAC_AIRFLOW_STATE` | `0x15400501` | Состояние направления воздуха |
| `IGNITION_PROP` | `0x11400400` | Зажигание |
| `WAKE_IPO_EXIT` | `0x21404000` | Выход из IPO |
| `WAKE_A..F` | `0x21403537`, `0x2140F061`, `0x214035B4`, `0x21403698`, `0x2140416A`, `0x29403629` | Пробуждение MCU |
| `COMF_A..H` | `0x294034CA`, `0x21401906`, `0x2140362B`, `0x2140362C`, `0x21403440`, `0x21403626`, `0x21400FA1`, `0x2940367C` | Комфорт-набор климата |
| `COMF_OFF` | `0x294034B7` | Выключение комфорт-набора |

### Сервисы и телеметрия

| Константа | Значение | Назначение |
|---|---|---|
| `POLY_SEAT_ABILITY` | `1102` | Ability сидений |
| `POLY_GET` / `POLY_SET` | `3003` / `3004` | Чтение/запись polymeric |
| `POLY_SEAT_GET` / `POLY_SEAT_SET` | `3103` / `3104` | Сиденья |
| `POLY_SDK` | `1001` | Версия SDK |
| `CHARGE_SOC` | `0x31400364` | Лимит заряда |
| `VC_SOC` | `0x3140057F` | SOC |
| `VC_REMAIN_KM` | `0x214034B4` | Запас хода |
| `VC_CHARGE_STATUS` | `0x31400367` | Статус зарядки |
| `VC_TARGET_SOC` | `0x31400364` | Целевой SOC |
| `VC_BMS_CHRHSTS` | `0x3140051A` | Статус BMS зарядки |
| `VC_CHRGSTS` | `0x3140028A` | Статус зарядки |
| `VC_CHRG_END_REASON` | `0x31400664` | Причина окончания зарядки |
| `VC_AC_GUN` | `0x3140056E` | AC-пистолет |
| `VC_DC_GUN` | `0x31400566` | DC-пистолет |
| `VC_CABLE` | `0x31400517` | Кабель |
| `VC_EXT_PWR` | `0x31400538` | Внешнее питание |
| `VC_CHM_OUT` | `0x31400539` | Выход CHM |
| `VC_ERR_INFO` | `0x3140057D` | Ошибки зарядки |
| `VC_ELOCK` | `0x31400575` | Электрозамок зарядки |
| `VC_CHRG_EDTE` | `0x3140057E` | Время окончания зарядки |
| `VC_CHARGE_TIME` | `0x31600219` | Длительность зарядки |
| `VC_TYRE` | `0x31410605` | Шины |
| `VC_TRUNK` | `0x31400313` | Багажник |
| `EVS_SERVICE` | `native.evsserver` | Камеры EVS |
| `EVS_DESCRIPTOR` | `changan.car.evs.ICarEvsCoreService` | Интерфейс EVS |
| `EVS_TRANSACT` | `4` | Транзакция EVS |
| `EVS_START` / `EVS_STOP` | `1001` / `1002` | Запуск/остановка EVS |

## Где смотреть реализацию

- [`Remote.java`](../android/app/src/ru/europecar/warmcfg/Remote.java) — разбор строк, диспетчер команд, ответы.
- [`BodyExact.java`](../android/app/src/ru/europecar/warmcfg/BodyExact.java) — замки, свет, окна, багажник, люк, сиденья, экран.
- [`Body.java`](../android/app/src/ru/europecar/warmcfg/Body.java) — свойства, климат, пробуждение, охрана, чтение состояния.
- [`Climate.java`](../android/app/src/ru/europecar/warmcfg/Climate.java) — климат и проверки.
- [`PulsePreheat.java`](../android/app/src/ru/europecar/warmcfg/PulsePreheat.java) — импульсный подогрев.
- [`BatteryPreheat.java`](../android/app/src/ru/europecar/warmcfg/BatteryPreheat.java) — штатный подогрев АКБ.
- [`Protocol.java`](../android/app/src/ru/europecar/warmcfg/Protocol.java) — таблица ID.
- [`worker.js`](../server/worker.js) — серверный белый список `isUserCommand`.

## Ограничения

- Команды проверены на одной прошивке; другие версии могут использовать другие ID и последовательности.
- В публичном снимке нет APK, ключей и профиля `car-profile.json`; собрать и установить рабочий клиент из репозитория нельзя.
- Команды выполняются только при системных правах и whitelist; часть из них требует разбуженного MCU.
- Некоторые команды меняют состояние автомобиля необратимо или потенциально опасно. Это техническая документация, а не приглашение к выполнению.
