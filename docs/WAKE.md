# Удержание головного устройства

Справочник по механизмам, которые не дают головному устройству уйти в сон или IPO и поддерживают связь с облаком. Это техническое описание экспериментального Android-клиента, а не инструкция по установке и не гарантия стабильной работы.

## Что именно удерживается

У Q05 несколько разных «снов»:

- Android может усыпить процесс и снять wake lock;
- головное устройство может уйти в **IPO** — глубокий сон платформы;
- T-Box может быть переведён в сон через `sys.tbox.sleep`;
- MCU/автомобиль может спать, и тогда команды кузова не выполняются.

Поэтому «удержание» — это не один флаг, а несколько независимых слоёв: блокировки Android, вендорный `WTPowerManager`, свойства IPO/T-Box, пробуждение MCU и периодические RTC-будильники.

## Слои удержания

| Слой | Класс | Что делает |
|---|---|---|
| Android wake lock | `RemoteService` | Держит `PARTIAL_WAKE_LOCK` без таймаута и `WifiLock` в режиме высокой производительности |
| Вендорное питание | `WtPower` | Вызывает `WTPowerManager` (`transact(10)`) с состоянием «важная задача»; умеет гасить/включать экран (`transact(5)`) |
| IPO | `Hold`, `WtPower` | Отменяет переход в IPO через `power.transact(43, …)` |
| T-Box | `KeepAwake`, `Hold`, `Standby` | Выставляет `sys.tbox.sleep=0` |
| Белый список IPO | `Standby` | Добавляет пакет в `persist.ipo.shutdown.process.wl` |
| MCU | `Body.wakeMcu`, `Body.wakeVehicle` | Импульс в `/proc/fayctrl` и пробуждающие CAN-свойства |
| CAN | `Body.canKeepAlive` | Записывает набор свойств, удерживающих CAN |
| Периодическое подтверждение | `KeepAwake` | Раз в 60 секунд заново утверждает удержание |
| RTC-будильники | `WakeReceiver`, `Pulse`, `Watch` | Поднимают систему по расписанию и страховочному пульсу |
| Сетевой канал | `WakeChannel`, `NetWatch` | Держит WebSocket и переподключает его при смене сети |
| Защита батареи | `SocGuard` | Отпускает удержание и пропускает пробуждения при низком заряде |

## Блокировки Android

`RemoteService.acquireLocks()` создаёт:

- `PowerManager.PARTIAL_WAKE_LOCK` с именем `warmcfg:daemon`, без таймаута;
- `WifiManager.WIFI_MODE_FULL_HIGH_PERF` с именем `warmcfg:wifi`.

Блокировки снимаются при остановке сервиса. Для разового подъёма `startOnce()` дополнительно берётся `PARTIAL_WAKE_LOCK` на 180 секунд (`warmcfg:remote-once`), чтобы успеть выполнить один опрос и команду.

Сам по себе wake lock не мешает системе уйти в IPO. Поэтому он используется вместе с вендорным `WTPowerManager` и свойствами T-Box.

## Вендорный WTPowerManager

`WtPower` обращается к binder-сервису `WTPowerManager`:

```text
service:   WTPowerManager
descriptor: com.incall.serversdk.power.IPowerManager
client:     com.incall.apps.softmanager
```

- `setEssentialTask(1)` — сообщить менеджеру питания, что идёт важная задача; `0` — отпустить.
- `transact(5, …)` — сигнал экрана.

Отдельно, уже не через `WTPowerManager`, а через системный `android.os.IPowerManager`, выполняется `power.transact(43, …)` — выход из IPO (`LowPowerStopIPO`). Этот вызов есть в `Hold` и `WtPower.lowPowerStopIpo()`.

Это неофициальные интерфейсы прошивки. При их отсутствии методы возвращают ошибку, а не падают.

## Удержание при выключении: Hold

`Hold` включается файлом-флагом `/data/local/tmp/q05-hold` (команда `hold on`). Вызывается из `ShutdownReceiver` по `ACTION_SHUTDOWN_HU`.

Последовательность `Hold.apply()`:

1. `sys.tbox.sleep=0`;
2. `power.transact(43, keepHeadless ? 0 : 1)` — отмена перехода в IPO;
3. `WTPowerManager.setEssentialTask(1)`;
4. `Body.keepAliveProps(true)` — CAN-свойства;
5. при `locked=1` в `/data/local/tmp/body-state` дополнительно `sys.request.screen=1`.

Без флага `Hold` ничего не делает: это осознанная защита, чтобы не удерживать машину постоянно.

## Периодическое удержание: KeepAwake

`KeepAwake` включается флагом `/data/local/tmp/q05-keepawake` (команда `keepawake on`) и переживает перезапуск сервиса: `resumeIfEnabled()` проверяет флаг при старте.

Раз в 60 секунд цикл:

1. проверяет заряд через `SocGuard`; при низком заряде останавливается и отпускает блокировки;
2. берёт `PARTIAL_WAKE_LOCK`;
3. выставляет `sys.tbox.sleep=0`;
4. вызывает `WTPowerManager.setEssentialTask(1)`;
5. если включён `Hold` и зажигание выключено — подтверждает `Hold.apply()`;
6. при `keepcan=1` (по умолчанию) пишет CAN-свойства через `Body.keepAliveProps(true)`.

Именно периодичность отличает `KeepAwake` от разового `wakeVehicle()`: система может снять удержание позже, поэтому состояние подтверждается заново.

## Выживание после выключения: Standby

`Standby.apply()` вызывается при старте `RemoteService`:

- добавляет `ru.q05cloud.app` в `persist.ipo.shutdown.process.wl` — системный белый список процессов, переживающих выключение ГУ;
- если `sys.tbox.sleep=1`, сбрасывает его в `0`.

Без записи в белый список вендорский shutdown может погасить процесс, даже если остальные флаги выставлены.

## Пробуждение MCU и автомобиля

### `Body.wakeMcu()`

- читает `/proc/fayctrl`;
- если MCU уже проснулся (`1_…`), ничего не делает;
- иначе пишет `0 1`, ждёт 80 мс, читает состояние и пишет `0 0`;
- при неудаче повторяет импульс один раз;
- ограничивает частоту: не чаще одного раза в 4 секунды.

Это короткий импульс `G4_Wake_MCU`, а не постоянное удержание.

### `Body.wakeVehicle(ctx)`

Полная последовательность перед командой кузова:

1. `wakeMcu()`;
2. `WTPowerManager.setEssentialTask(1)`;
3. если `sys.vehicle.ipo_state` не `0` — выход из IPO через `WAKE_IPO_EXIT`;
4. запись пробуждающих свойств:

| Свойство | Значение |
|---|---|
| `WAKE_A` (`0x21403537`) | `1` |
| `WAKE_B` (`0x2140F061`) | `0` |
| `WAKE_C` (`0x214035B4`) | `1` |
| `WAKE_D` (`0x21403698`) | `1` |
| `WAKE_E` (`0x2140416A`) | `1` |
| `WAKE_F` (`0x29403629`) | `1` |

`wakeVehicle()` вызывается многими командами кузова: замки, окна, багажник, свет, люк, сиденья.

### CAN keep-alive

`Body.canKeepAlive(ctx, true)` записывает:

| ID | Area | Значение |
|---|---|---|
| `557903969` | `0` | `0` |
| `557856055` | `0` | `1` |
| `557856408` | `0` | `1` |
| `557856180` | `0` | `1` |
| `557859178` | `0` | `1` |
| `692074025` | `0` | `1` |

При отключении сбрасываются `557856180` и `557859178`. Эти свойства могут влиять на климат, поэтому `keepcan=0` в `remote-conf` отключает их запись.

`Body.holdCan(ms)` используется для короткого удержания CAN вокруг команды; `canHoldNow()` проверяет, активно ли оно.

## RTC-будильники

### WakeReceiver

Периодический точный будильник `ELAPSED_REALTIME_WAKEUP`. Период задаётся ключом `wake` в `/data/local/tmp/remote-conf` (минуты, `0` — выключено). По срабатыванию:

1. сразу планирует следующий будильник;
2. обновляет заряд;
3. при низком заряде пропускает подъём;
4. иначе поднимает `RemoteService`: при выключенном зажигании — постоянно, иначе — разово.

При низком заряде период увеличивается минимум до 30 минут.

### Pulse

Страховочный RTC-пульс с периодом `pulse` (по умолчанию 5 минут, `0` — выключено). При низком заряде период увеличивается минимум до 60 минут. Дополнительно ставится неточный повторяющийся будильник каждые 5 минут (`scheduleBackup`), который поднимает сервис, если точная цепочка оборвалась.

### Watch

Раз в час проверяет, что `VoiceService` жив, и поднимает его. Это не удержание ГУ, а сторожевой таймер озвучки.

## Сетевой канал

`WakeChannel` открывает WebSocket на `/api/wake/ws` с ключом камеры:

- ping каждые 30 секунд;
- принудительный реконнект каждые 4 минуты;
- повтор подключения через 15 секунд после ошибки;
- `NetWatch` закрывает сокет при появлении/потере сети, чтобы канал переподключился сразу.

Входящее сообщение может инициировать обновление состояния, камеру или подтверждение. Канал помогает сократить задержку, но не заменяет RTC-будильник: если система уже в глубоком сне, открытый сокет может не разбудить её.

## Защита тяговой батареи

`SocGuard` читает последний известный SOC (хранится сутки) и сравнивает с порогом `socguard` из `remote-conf` (по умолчанию 15%, `0` — выключить).

При низком заряде:

- `KeepAwake` останавливается и отпускает блокировки;
- `WakeReceiver` пропускает подъём или увеличивает период;
- `Pulse` увеличивает период;
- `Timers` пропускает прогрев по расписанию.

Это компромисс: удержание ГУ расходует 12-вольтовую батарею, поэтому приоритет отдаётся возможности завести автомобиль.

## Кто что запускает

| Событие | Что происходит |
|---|---|
| `BOOT_COMPLETED` | `BookReceiver` ставит `WakeReceiver`, `Pulse`, `Pulse.scheduleBackup`, запускает `RemoteService` |
| Старт `RemoteService` | `Standby.apply`, `WTPowerManager.setEssentialTask(1)`, `WakeChannel.start`, `KeepAwake.resumeIfEnabled`, `Pulse.scheduleBackup` |
| `ACTION_SHUTDOWN_HU` | `ShutdownReceiver` вызывает `Hold.apply` (если включён флаг) |
| Смена сети | `NetWatch` вызывает `WakeChannel.nudge` |
| RTC `wake` | `WakeReceiver` поднимает сервис и планирует следующий подъём |
| RTC `pulse` | `PulseReceiver` поднимает сервис и канал |
| Низкий заряд | `KeepAwake` останавливается, будильники реже |

## Классы

- [`RemoteService.java`](../android/app/src/ru/europecar/warmcfg/RemoteService.java) — wake lock, WifiLock, watchdog, запуск удержания.
- [`KeepAwake.java`](../android/app/src/ru/europecar/warmcfg/KeepAwake.java) — периодическое подтверждение.
- [`Hold.java`](../android/app/src/ru/europecar/warmcfg/Hold.java) — удержание при выключении и отмена IPO.
- [`Standby.java`](../android/app/src/ru/europecar/warmcfg/Standby.java) — белый список процессов и `sys.tbox.sleep`.
- [`WtPower.java`](../android/app/src/ru/europecar/warmcfg/WtPower.java) — вендорный `WTPowerManager` и выход из IPO.
- [`Body.java`](../android/app/src/ru/europecar/warmcfg/Body.java) — `wakeMcu`, `wakeVehicle`, `canKeepAlive`, `holdCan`.
- [`WakeReceiver.java`](../android/app/src/ru/europecar/warmcfg/WakeReceiver.java), [`Pulse.java`](../android/app/src/ru/europecar/warmcfg/Pulse.java), [`PulseReceiver.java`](../android/app/src/ru/europecar/warmcfg/PulseReceiver.java) — RTC-будильники.
- [`WakeChannel.java`](../android/app/src/ru/europecar/warmcfg/WakeChannel.java), [`NetWatch.java`](../android/app/src/ru/europecar/warmcfg/NetWatch.java) — сетевой канал и его переподключение.
- [`KeepAliveAccessibilityService.java`](../android/app/src/ru/europecar/warmcfg/KeepAliveAccessibilityService.java) — подъём `RemoteService` после kill.
- [`SocGuard.java`](../android/app/src/ru/europecar/warmcfg/SocGuard.java) — защита батареи.

## Ограничения

- Все методы используют неофициальные интерфейсы прошивки: `WTPowerManager`, `/proc/fayctrl`, `sys.tbox.sleep`, `persist.ipo.shutdown.process.wl` и вендорные CAN-свойства.
- Проверялась одна конфигурация: C281MCA2, SDA OS-N 1.2.1, `SWC.5446.RC281MCA203`. На другой прошивке имена сервисов, свойства и поведение могут отличаться.
- Удержание ГУ расходует 12-вольтовую батарею. `SocGuard` снижает риск, но не устраняет его.
- `KeepAwake` и `Hold` по умолчанию выключены и включаются флагами; `wake` по умолчанию `0` (выключен), `pulse` — 5 минут.
- Открытый WebSocket не гарантирует пробуждение из глубокого сна; надёжность зависит от RTC-будильников и поведения прошивки.
- В публичном снимке нет APK и ключей; код опубликован для изучения, а не как готовое средство управления автомобилем.
