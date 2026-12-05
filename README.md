<p align="center">
  <img src="assets/screenshots/project-logo.png" width="160" alt="Q05 Cloud">
</p>

<h1 align="center">Q05 Cloud</h1>

Q05 Cloud — бесплатное приложение для удалённого управления Changan Qiyuan Q05 со смартфона и компьютера. Климат, заряд, диагностика батареи, камеры и другие функции автомобиля собраны в одном интерфейсе. Этот репозиторий содержит серверную часть и веб-приложение. Для подключения автомобиля потребуется совместимый клиент для головного устройства.

<p align="center">
  <img src="https://img.shields.io/badge/status-beta-orange" alt="Beta">
  <img src="https://img.shields.io/badge/deploy-self--hosted-blue" alt="Self-hosted">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-green" alt="MIT"></a>
</p>

<p align="center">
  <a href="https://cloud.q05.workers.dev/demo"><b>Попробовать демо</b></a>
  ·
  <a href="docs/INSTALL.md">Установка</a>
  ·
  <a href="docs/SCREENSHOTS.md">Все скриншоты</a>
</p>

## Преимущества

- Бесплатное использование без обязательной абонентской платы за Q05 Cloud.
- Сервер и данные в вашем аккаунте Cloudflare.
- Веб-приложение для iPhone, Android и компьютера.
- Вход в веб-приложение и привязка телефона к собственному серверу.
- Штатное подключение через головное устройство без дополнительного OBD-II адаптера.
- Возможность дорабатывать сервер и веб-интерфейс самостоятельно.

## Интерфейс приложения

<table>
  <tr>
    <td align="center"><a href="assets/screenshots/mobile/01-overview.png"><img src="assets/screenshots/mobile/01-overview.png" width="260" alt="Главный экран"></a><br><sub>Главный экран</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/03-climate-schedule.png"><img src="assets/screenshots/mobile/03-climate-schedule.png" width="260" alt="Расписание климата"></a><br><sub>Расписание климата</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/12-battery-diagnostics.png"><img src="assets/screenshots/mobile/12-battery-diagnostics.png" width="260" alt="Диагностика батареи"></a><br><sub>Диагностика батареи</sub></td>
  </tr>
  <tr>
    <td align="center"><a href="assets/screenshots/mobile/14-trips.png"><img src="assets/screenshots/mobile/14-trips.png" width="260" alt="Поездки"></a><br><sub>Поездки</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/20-lights.png"><img src="assets/screenshots/mobile/20-lights.png" width="260" alt="Управление светом"></a><br><sub>Управление светом</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/07-windows.png"><img src="assets/screenshots/mobile/07-windows.png" width="260" alt="Стёкла"></a><br><sub>Стёкла</sub></td>
  </tr>
</table>

В демо можно открыть разделы, посмотреть показания и попробовать элементы управления. Данные вымышленные, команды автомобилю не отправляются. [Полная галерея](docs/SCREENSHOTS.md)

### Интерфейс головного устройства

Снимки действующего Q05 Cloud 427 на Changan Qiyuan Q05.

<table>
  <tr>
    <td align="center"><a href="assets/screenshots/head-unit/01-home.png"><img src="assets/screenshots/head-unit/01-home.png" width="260" alt="Главный экран Q05 Cloud на головном устройстве"></a></td>
    <td align="center"><a href="assets/screenshots/head-unit/02-battery-preheat.png"><img src="assets/screenshots/head-unit/02-battery-preheat.png" width="260" alt="Подогрев АКБ на головном устройстве"></a></td>
    <td align="center"><a href="assets/screenshots/head-unit/08-event-log.png"><img src="assets/screenshots/head-unit/08-event-log.png" width="260" alt="Журнал событий на головном устройстве"></a></td>
  </tr>
</table>

[Все снимки ГУ](docs/SCREENSHOTS.md#снимки-с-гу)

## Возможности приложения

Для работы с автомобилем требуется совместимое приложение головного устройства (ГУ). Возможности зависят от прошивки и доступных разрешений.

| Со смартфона или компьютера | Что доступно в интерфейсе |
|---|---|
| Климат и сиденья | Температура, расписание климата, подогрев и вентиляция сидений |
| Батарея и зарядка | Заряд, запас хода, лимит зарядки, диагностика АКБ и история её состояния |
| Автомобиль | Замки, стёкла, зеркала, свет и багажник на совместимом ГУ |
| Камеры | Просмотр с совместимым ГУ. Видеопоток требует отдельной проверки |
| Поездки и обслуживание | Пробег, расход, расчёт стоимости по тарифу и отметки о техобслуживании |
| Геолокация | Положение автомобиля на карте и открытие маршрута в навигаторе |
| Уведомления | Настройка событий и Web Push. Доставка зависит от браузера и требует проверки |

**На головном устройстве** предусмотрены применение выбранного режима движения при запуске и озвучивание событий. Штатное расписание подогрева АКБ зависит от интерфейса прошивки. Исходный голосовой пакет в поставку не входит. [Подробности функций](docs/FUNCTIONS.md) · [Свой голосовой пакет](docs/VOICE_PACK.md)

## Принцип работы

**Браузер ↔ ваш сервер Cloudflare ↔ приложение ГУ ↔ автомобиль**

ГУ передаёт показания на ваш сервер и выполняет доступные команды. Телефон подключается по HTTPS. Сервер автора для этого не нужен.

## Совместимость

Q05 Cloud 427 проверялся на одном Changan Qiyuan Q05 с ГУ C281MCA2. В настройках ГУ отображается **SDA OS-N 1.2.1**. Android через ADB сообщает полный идентификатор сборки **`SWC.5446.RC281MCA203`** (`ro.build.display.id`). Для проверки установки на другом ГУ нужно сверить сборку и подпись платформы. Установка у другого владельца пока не подтверждена. [Требования к ГУ](docs/ANDROID.md)

## Установка

Для установки сервера на Windows запустите `INSTALL.cmd`, войдите в свой аккаунт Cloudflare и следуйте подсказкам. Установщик проверит программы, подготовит сервер и попросит подтвердить развёртывание. После этого откройте выданный HTTPS-адрес. Телефон можно привязать одноразовой ссылкой. [Пошаговая инструкция](docs/INSTALL.md)

## Текущий статус

Бета обслуживает один автомобиль на сервер. APK 427 доступен в [пилотном релизе](https://github.com/sxlvn/Q05_Cloud/releases/tag/pilot-427). В комплекте есть инструкция и контрольная сумма. Исходники Android в репозитории отсутствуют. Самостоятельная установка на чистое ГУ пока не подтверждена. [Ограничения выпуска](docs/ANDROID.md)

## Документация

[Эксплуатация и обновления](docs/OPERATIONS.md) · [Разработка и проверки](docs/DEVELOPMENT.md) · [Сторонние материалы](NOTICE.md)

## Лицензия и условия использования

[MIT](LICENSE) применяется к собственному коду в пределах подтверждённых прав. Проект предоставляется бесплатно «как есть», без обещаний индивидуальной поддержки, совместимости и дальнейших обновлений.
