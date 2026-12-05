# Автозапуск климата по таймеру: как это делают другие (поиск 19.11.2026, ~21:40)

Задача: прогрев салона к выезду без облака производителя. Искали, как реализован «таймер»
у вендора и что делает сообщество. Ниже — только то, что подтверждается источниками.

## 1. Архитектура вендора: таймер живёт в T-Box, не в Android

Патент Changan `CN116668477A` «车端服务编排执行方法» (сцены/«智能出行»), суть:

1. Приложение → облако: сцена (напр. «включить климат 20 °C + подогрев сиденья») + время.
2. Облако присваивает `sceneCode` и шлёт **задачу с временем в T-Box**; отдельно кладёт
   правило в контроллер машины.
3. **T-Box в назначенное время рассылает broadcast со `sceneCode`** (устройство живёт
   на 4G и не зависит от ГУ).
4. Контроллер по правилу проверяет день (рабочий/праздник), тянет актуальное правило
   из облака и выполняет действия.

Вывод: штатный «автозапуск по таймеру» — это **задача внутри T-Box + исполнитель на
контроллере**, а не будильник Android. Наш прошлый вывод («ГУ спит — Android-таймеры
мертвы») согласуется с этим.

В патенте же — формат времени `минуты/часы/день_недели/признак/повтор`, напр. `30/08/1/1/1`.
**Внимание:** это формат подсистемы сцен, а не того канала, который мы используем.

## 2. Что реально в кадре T-Box (наш замер, для сверки)

Снятый рабочий кадр брони (`tmp/vc/prev_heat.bin`) содержит строку расписания
`30 8 20 11 *` — то есть **min hour day-of-month month dow** (08:30, 20 ноября).
`tmp/vc/mkjson2.py` пишет ровно такой формат — его и надо сохранять; формат из патента
сюда не подходит (разные подсистемы).

## 3. Что умеет официальное приложение

- **Deepal «智能出行» (Smart Travel)**: два плана (A/B), время выезда, повтор по дням
  недели (Пн–Пт), температура климата, подогрев водителя/пассажира, подогрев батареи.
  В назначенное время машина сама всё включает.
  <https://club.autohome.com.cn/bbs/thread/8222e0a185b0e6a2/116701130-1.html>
- **MyChangan (Changan Europe)**: «Schedule a trip», **два расписания** (выезд и возврат),
  повтор по дням; подогрев батареи **только за ≥1 час** до выезда, иначе переносится.
  Это ровно то, что мы намерили (60 мин).
  <https://www.changaneurope.com/Portals/3/adam/ContentBlocks/fxBqj5MwcUSF5ivSBgfGcQ/Path/MyChangan%20Application-v2.pdf>
- Q05 (кит. Qiyuan): бронь подогрева батареи ставится и из приложения, и **с ГУ**
  («Энергия → Подогрев батареи»), т.е. наш `Booker` повторяет штатный путь.
  <https://www.yiche.com/zhai/1645360>

## 4. Что делает сообщество

- **ha-deepal** — реверс облачного API Deepal для Home Assistant: климат, сиденья, руль,
  замки, окна; расписаний в машине нет — таймеры делают автоматизациями HA.
  <https://github.com/danperks/ha-deepal>
- Китайский бэкенд — **другая система**: `app-api.deepal.com.cn`, JWT + подпись
  (`x-deepal-crypto-signature/timestamp/noncestr`), часть ответов в `encStr`; международный
  проект туда не переносится.
  <https://bbs.hassbian.com/thread-32942-1-1.html>
- Публичных проектов, лезущих в T-Box **локально** (наш путь), не нашлось. Мы на переднем
  крае; готового формата carPrepare-кадра в сети нет.

## 5. Платные обходные пути в РФ

- Разблокировка SIM/активация модуля TCAM + телематика у сторонних сервисов (~18 000 ₽).
- Сторонние CAN-комплексы: у StarLine прошивка под Qiyuan Q05 **есть**, но дистанционный
  подогрев батареи/климат владелец только просит добавить (запрос передан разработчикам).
  <https://support.starline.ru/communities/80/topics/131764-changan-qiyuan-nevo-q05-2025-2026>
- «Автозапуск по расписанию с климатом» продают установщики (Cesar Satellite и др.), но
  поддержку именно Q05 надо уточнять по VIN.

## 5а. Разбор `core/libwtremotecontrol.so` (19.11, 21:50–22:20)

ELF32 ARM (Thumb-2), полный `.symtab` (31 336 символов) — можно опираться на имена функций.
Инструменты: `capstone` + `pyelftools` (поставлены в miniconda), скрипты в `tmp/vc/so_*.py`,
дампы `tmp/vc/dis_*.txt`, `_refs2.json` (строка → функции, которые её адресуют).

### Как читается задание

- `cmdcarPrepare::getParameters()` / `extractJsonParams()` берут объект **`params`**
  (строка `'params'` — единственная ссылка в `extractJsonParams`).
- Верхний уровень (по `saveCarPrepareInfo`): `service_code=CarPrepareService`,
  `strategy_code=carPrepare`, `strategy_id`, `taskName`, `params`.
- Внутри `params` — подобъекты, по логу
  `airConditioning=%s,seatHeatVentilation=%s,reservBatteryHeating=%s,sendToCar = %s`:
  `airConditioning`, `seatHeatVentilation`, `steeringWheelHeating`, `fragrance`,
  `reservBatteryHeating`, `send2Car`, плюс `oprationType`, `taskId`, `CardStatus`,
  `departureTime`, `lockOrUnlock`, `reserveCycleFlag`, `singleTask`/`isSingleTask`.

### Реальные ключи исполнителей

| Подобъект | Ключи (строки из .so) |
|---|---|
| `airConditioning` | `airOption`, `airTemperature`, `airWind`, `frontDefrostStatus`, `airPurifierOpenOrClose`, `airRunTime` |
| `seatHeatVentilation` | `lfSeatSet`, `rfSeatSet` (уставки), `lfSeatStatus`, `rfSeatStatus`, `SeatStatus1` (отчёт) |
| `steeringWheelHeating` | `engineRunTime` |
| `fragrance` | `fragranceOpenOrClose`, `fragranceConcentration`, `fragranceRunTime` |
| `reservBatteryHeating` | `reservBatteryHeatingSet`, `reservBatteryHeatingTime`, `reservBatteryHeatingControl` |
| `send2Car` | `command_code`, `orderTime`, `task_id` |

Лог-строка `cmdOpenAir::cmdExcuteCondition`:
`ACtemperture =%d, acRunTime = %d, acRecycleType =%d, airPurifierOpenOrClose=%d, acFrReqWindLevel=%d`.

### Что в нашем `mkjson2.py` не так

| было | на самом деле |
|---|---|
| `acControl` | строка в .so есть (0x9b15f), но **ни одна функция её не адресует** — вероятно, чужой/устаревший ключ |
| `temp` | такого ключа нет (`'temp'` адресует только `sqlite3_complete`); температура — `airTemperature` |
| `lfSeatStatus` | уставка — `lfSeatSet`/`rfSeatSet`; `lfSeatStatus` это поле **отчёта** |
| `fontwindheat` | строки-ключа нет вообще; есть только лог `fontwindheat is already closed` |
| `HeatingOrVentilationRunTime` | строка реальная и используется (`cmdcarPrepare::cmdAction`, `cmdCarPrepareCallback::getParameters/cmdAction`), но это runtime «старого» канала прогрева, а не температура климата |
| плоский JSON | нужны вложенные подобъекты внутри `params` |

Уточнение по `airConditioning`: `airWind`, `airOption`, `frontDefrostStatus`, `airPurifierOpenOrClose`,
`airRunTime` читает `cmdremoteACOpen::startACE`; `airTemperature` встречается в
`cmdOpenAir::cmdExcuteCondition` (старый «резервный» исполнитель) — набор ключей одного объекта,
но какие именно поля обязательны, покажет только живой кадр.

Готовая заготовка: `tmp/vc/carprepare-template.json` (значения — заглушки).

### Где T-Box хранит задания: Redis, db 9

Обёртки в .so: `getCarPrepareTask` / `setCarPrepareTask` / `getCarPrepareEndEvent` /
`setCarPrepare*Runing` — все начинаются с `movs r0, #9` (номер БД) и работают с ключами
`CAR_PREPARE_TASK`, `CAR_PREPARE_END_EVENT`, `CAR_PREPARE_AIR_RUNNING`,
`CAR_PREPARE_SEAT_RUNNING`, `CAR_PREPARE_BATTERY_RUNNING`, `CAR_PREPARE_FRAGRANCE_RUNNING`,
`CAR_PREPARE_STEERWHEEL_RUNNING`. Сокет уже известен:
`/tbox/oemdata/changan/redis/redis.sock`, пароль `WtTBox1225!` (`tmp/vc/*.sh`).

Запись задания (`prev_heat.bin`, 1756 байт) — фиксированный struct, не JSON:

| Смещение | Что |
|---|---|
| 0 | `0x01` — версия/тип записи |
| 4 | `0x000A4FCE` (675278) — не расшифровано |
| 8..55 | `strategy_id`, ASCII |
| 72..84 | правило `MM HH DD MO *` (`30 8 20 11 *`), поле 20 байт |
| 92..585 | 493 байта, у брони подогрева **всё нули** — вероятно, место под параметры |
| 585..600 | имя задания (`prevbattery_hot`) |
| 721 | `0x02` — тип задачи (подогрев батареи) |
| 728..734 | время выезда BCD: `07 EA` год, месяц, день, час, мин (`09:30`) |
| 744 | `0x01` — флаг |

Вывод: `mkjson2.py` кладёт JSON в поле 92..585 — место правдоподобное, но **не подтверждено**,
что T-Box разбирает его как JSON, и ключи в нём были неверные.

## 5б. Проверка на живой машине (19.11, 22:10–22:16): Redis — только зеркало

Устройство было онлайн (`uptime 18:18`), root через `su` есть, `redis-cli` в `/system/bin`.

Что в db 9 (7 ключей): `CAR_PREPARE_TASK` (пустая строка), `CAR_PREPARE_END_EVENT` (205 Б JSON),
`prevbattery_hot` (list → `1prevbattery_hot`), `1prevbattery_hot` (**hex-строка 3512 симв. = 1756 Б**),
`RESERVE_STRATEGYID`, `Charge_Sending`, `BATTERY_HEAT_Sending`.

`CAR_PREPARE_END_EVENT` — живое подтверждение схемы из .so:

```json
{"service_code":"CarPrepareService","strategy_code":"carPrepare",
 "strategy_id":"40001001251113480000012903240881_17907863675790",
 "strategy_operate":2,"params":{"taskId":"","CardStatus":2,"oprationType":2}}
```

Лог `wtremotecontrol.log` (12 МБ) показывает механику: `TIMED_ANALYSER` раз в минуту проверяет
правило `30 8 20 11 *, order_name: prevbattery_hot`; при изменении — `CreatTimerTask`
(`db_modulename = prevbattery_hot`) и `[TIMED_DB] update to redis key: 1prevbattery_hot`
(«dirty node save»). То есть Redis — **write-behind зеркало**, а не источник задач.

**Эксперимент.** Собрали безвредную запись `prevtest` (rule = +3 мин, имя `prevtest`, тип как у
подогрева), положили `SET 1prevtest` + `RPUSH prevtest 1prevtest`. Через 3 минуты в логе —
**ни одного упоминания `prevtest`**: анализатор перебирает только свои модули. Ключи удалены
(`DEL 1prevtest prevtest`, db 9 снова 7 ключей).

**Вывод:** инъекция в Redis задачу не создаёт. Нужен штатный путь создания задачи.

Ещё факты из .so: имена модулей задач — `prevbattery_hot`, `prevcar_prepare`, `prevchrge`,
`prevstop_charge`, `prevupgrade`, `prevreport_event`. Локальные заказы (с ГУ) есть только для
`upgrade`, `Charging`, `BatteryHeating`, `CloseDischarging` — **`LocalOrderCarPrepare` отсутствует**,
значит задача `prevcar_prepare` создаётся только командой из облака (TSP), локального API нет.

## 5в. Побочный эффект: adb-подключение запускает «старт»

При каждом `adb connect` приложение `warmcfg` видит USB-событие и выполняет `onBootActions`:
`22:10:27 ADB включён` → режим `было 2; set 0x294034b7 = 1` (режим переключён!), климат,
и заново ставит бронь. Для диагностики это надо гейтить по состоянию машины, а не по ADB.

## 6. Что из этого следует для нас

1. **Ключевой вопрос — не «как», а «кто исполнитель»**. По патенту T-Box только рассылает
   broadcast; действие выполняет контроллер по правилу. Если для carPrepare-задачи правила
   на стороне машины нет, T-Box разбудит шину, но климат не включится.
2. **Проверяемо локально**: что T-Box пишет в `wtremotecontrol.log` в момент срабатывания
   `prevbattery_hot`; парсит ли `rule`, вызывает ли `carPrepareTimedHandler`; какой `cmdTag`
   уходит. Скрипты уже есть: `tmp/vc/db9.sh`, `tmp/vc/tb.sh`, `tmp/vc/tb6.sh`.
3. **Сверить поля carPrepare** в `libwtremotecontrol.so` с нашим JSON
   (`acControl`, `temp`, `lfSeatStatus`, `fontwindheat`, `HeatingOrVentilationRunTime`):
   какие из них реально читает `setCarPrepareAirRuning` и т.п.
4. **Открытый факт**: 18.11 ГУ поднялось в 20:12 — через 12 мин после расчётного старта
   прогрева. Позже (22:55) задача сработала, а ГУ не поднялось. Пока не объяснено; это и есть
   развилка «T-Box будит машину / не будит».
