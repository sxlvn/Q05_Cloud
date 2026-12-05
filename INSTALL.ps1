param(
  [string] $AccountId,
  [string] $Subdomain,
  [string] $WorkerName,
  [string] $CarId = 'mycar',
  [string] $Timezone,
  [string] $OtaVersionCode = '312',
  [string] $OtaVersionName = '5.66',
  [string] $OtaSha256 = '',
  [switch] $SkipLogin,
  [switch] $Yes,
  [switch] $DryRun,
  [switch] $AcceptCosts
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
Push-Location $root
try {
  Write-Host ''
  Write-Host '=== Q05 Cloud · установка ===' -ForegroundColor Cyan
  Write-Host 'Создаётся собственный Worker, пять Durable Object SQLite и cron в вашем аккаунте Cloudflare.'
  Write-Host 'Секреты генерируются локально и не передаются автору проекта.' -ForegroundColor DarkGray

  # 1. Зависимости.
  $node = Get-Command node -ErrorAction SilentlyContinue
  if (-not $node) { throw 'Не найден Node.js. Установите Node.js 22+ и повторите.' }
  $nodeVersion = (& node --version).Trim()
  Write-Host "Node.js $nodeVersion"
  $pnpm = Get-Command pnpm -ErrorAction SilentlyContinue
  if (-not $pnpm) { throw 'Не найден pnpm. Выполните: corepack enable (или npm install -g pnpm@11), затем повторите.' }
  Write-Host ("pnpm " + ((& pnpm --version).Trim()))
  if (-not (Test-Path (Join-Path $root 'node_modules/wrangler'))) {
    Write-Host 'Устанавливаю зависимости проекта (pnpm install --frozen-lockfile)...'
    & pnpm install --frozen-lockfile
    if ($LASTEXITCODE -ne 0) { throw 'pnpm install завершился с ошибкой.' }
  }
  $wrangler = Join-Path $root 'node_modules/wrangler/bin/wrangler.js'
  if (-not (Test-Path $wrangler)) { throw 'Wrangler не найден в node_modules.' }
  $env:WRANGLER_SEND_METRICS = 'false'

  # 2. Вход в Cloudflare.
  if (-not $SkipLogin) {
    Write-Host ''
    Write-Host 'Откроется браузер для входа в Cloudflare. Выберите ТЕСТОВЫЙ/ЛИЧНЫЙ аккаунт, не production.' -ForegroundColor Yellow
    Read-Host 'Нажмите Enter, чтобы продолжить'
    & node $wrangler login
    if ($LASTEXITCODE -ne 0) { throw 'wrangler login не удался.' }
  }

  # 3. Доступные аккаунты.
  $whoami = & node $wrangler whoami 2>&1 | Out-String
  Write-Host $whoami
  $accounts = @()
  $name = $null
  foreach ($line in ($whoami -split "`r?`n")) {
    if ($line -match 'Account Name:\s*(.+)$') { $name = $Matches[1].Trim() }
    if ($line -match 'Account ID:\s*([a-f0-9]{32})') {
      $accounts += [pscustomobject]@{ Name = $name; Id = $Matches[1] }
    }
  }
  $accounts = $accounts | Sort-Object Id -Unique
  if (-not $AccountId) {
    if ($accounts.Count -eq 0) { throw 'Не удалось определить Account ID. Укажите -AccountId вручную.' }
    if ($accounts.Count -eq 1) {
      $AccountId = $accounts[0].Id
      Write-Host ("Аккаунт: " + $accounts[0].Name + " / " + $AccountId)
    } else {
      Write-Host 'Доступные аккаунты:'
      for ($i = 0; $i -lt $accounts.Count; $i++) { Write-Host ("  [" + ($i + 1) + "] " + $accounts[$i].Name + " / " + $accounts[$i].Id) }
      $choice = Read-Host ('Выберите номер аккаунта [1-' + $accounts.Count + ']')
      $index = [int]$choice - 1
      if ($index -lt 0 -or $index -ge $accounts.Count) { throw 'Неверный выбор аккаунта.' }
      $AccountId = $accounts[$index].Id
    }
  }
  if ($AccountId -notmatch '^[a-f0-9]{32}$') { throw 'Account ID должен быть 32 hex.' }
  Write-Host ''
  Write-Host ("Целевой аккаунт: " + $AccountId) -ForegroundColor Green
  if (-not $Yes) {
    $confirm = Read-Host 'Подтвердите аккаунт (yes)'
    if ($confirm -ne 'yes') { throw 'Установка отменена.' }
  }

  # 4. Параметры Worker.
  if (-not $Subdomain) {
    $Subdomain = Read-Host 'Поддомен workers.dev (часть перед .workers.dev)'
  }
  if (-not $Subdomain) { throw 'Поддомен обязателен.' }
  if (-not $WorkerName) {
    $WorkerName = Read-Host 'Имя Worker (q05-…)'
  }
  if (-not $WorkerName) { throw 'Имя Worker обязательно.' }
  if ($WorkerName -notmatch '^q05-[a-z0-9-]+$') { throw 'Имя Worker: q05- и строчные латинские буквы/цифры/дефис.' }
  if (-not $Timezone) {
    $Timezone = Read-Host 'Часовой пояс IANA для расписания (например, Asia/Irkutsk)'
    if (-not $Timezone) { $Timezone = 'Asia/Irkutsk' }
  }
  try { & node -e "new Intl.DateTimeFormat('en-US',{timeZone:process.argv[1]}).format(new Date())" $Timezone; if ($LASTEXITCODE -ne 0) { throw '' } }
  catch { throw 'Неизвестный часовой пояс IANA.' }
  if (-not $CarId) { $CarId = 'mycar' }
  if ($OtaSha256 -and $OtaSha256 -notmatch '^[a-fA-F0-9]{64}$') { throw 'OTA SHA-256 должен быть 64 hex.' }
  if (-not $OtaSha256) {
    Write-Host 'OTA отключена: без подтверждённого SHA-256 APK приложение не принимает обновления.' -ForegroundColor Yellow
  }

  # 5. Предупреждение о ресурсах и стоимости.
  Write-Host ''
  Write-Host 'Будут созданы: Worker, 5 Durable Object (SQLite), cron раз в минуту, статические assets.' -ForegroundColor Yellow
  Write-Host 'На Free-плане это укладывается в лимиты при обычном использовании; превышение лимитов может тарифицироваться.' -ForegroundColor Yellow
  Write-Host 'Платные ресурсы (R2, D1, платные тарифы) не создаются.' -ForegroundColor Yellow
  if (-not $AcceptCosts -and -not $Yes) {
    $cost = Read-Host 'Продолжить с этими ресурсами? (yes)'
    if ($cost -ne 'yes') { throw 'Установка отменена.' }
  }

  # 6. Конфигурация и секреты.
  $setupArgs = @('scripts/setup-selfhosted.mjs', $AccountId, $Subdomain, $WorkerName, $CarId, $OtaVersionCode, $OtaVersionName, $Timezone, $OtaSha256)
  & node @setupArgs
  if ($LASTEXITCODE -ne 0) { throw 'Не удалось подготовить конфигурацию.' }
  $config = 'server/wrangler.selfhosted.toml'
  $secrets = 'server/.env.selfhosted-secrets.json'

  # 7. Dry-run.
  Write-Host ''
  Write-Host 'Проверка сборки (dry-run)...'
  & pnpm exec wrangler deploy --config $config --dry-run --outdir dist-selfhosted
  if ($LASTEXITCODE -ne 0) { throw 'Dry-run завершился с ошибкой. Деплой не выполнен.' }
  if ($DryRun) {
    Write-Host 'Dry-run пройден. Конфигурация и секреты созданы, Worker не опубликован.' -ForegroundColor Green
    return
  }

  # 8. Подтверждение деплоя.
  Write-Host ''
  Write-Host ("Публикация Worker " + $WorkerName + " в аккаунте " + $AccountId) -ForegroundColor Yellow
  if (-not $Yes) {
    $deploy = Read-Host 'Развернуть сейчас? (yes)'
    if ($deploy -ne 'yes') { throw 'Деплой отменён; конфигурация сохранена локально.' }
  }
  & pnpm exec wrangler deploy --config $config --secrets-file $secrets
  if ($LASTEXITCODE -ne 0) { throw 'Деплой завершился с ошибкой.' }

  # 9. Проверка.
  Write-Host ''
  Write-Host 'Проверка маршрутов и ролей...'
  & node scripts/selfhosted-client.mjs check
  if ($LASTEXITCODE -ne 0) { throw 'Проверка после деплоя не прошла. Сохраните Version ID и выполните откат при необходимости.' }

  $origin = 'https://' + $WorkerName + '.' + $Subdomain + '.workers.dev'
  Write-Host ''
  Write-Host '=== Готово ===' -ForegroundColor Green
  Write-Host ("Адрес вашего экземпляра: " + $origin) -ForegroundColor Green
  Write-Host ''
  Write-Host 'Дальше:'
  Write-Host ('1. Откройте ' + $origin + ' и войдите паролем из ' + $secrets + '.')
  Write-Host '2. Привяжите телефон: node scripts/selfhosted-client.mjs invite'
  Write-Host ('3. Подключите ГУ: в /data/local/tmp/remote-conf укажите cloud=' + $origin + ' и cloudtoken=<Q05_DEVICE_TOKEN>.')
  Write-Host '4. Камеры включаются в приложении ГУ; для OTA положите APK в server/web/warmcfg.apk и укажите версию.'
  Write-Host '5. Подробно: docs/OPERATIONS.md. Резервная копия и обновление — там же.'
  Write-Host ''
  Write-Host 'Секреты хранятся только локально: server/.env.selfhosted-secrets.json (не публикуйте).' -ForegroundColor DarkGray
}
finally {
  Pop-Location
}

