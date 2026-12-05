@echo off
setlocal
where powershell.exe >nul 2>nul
if errorlevel 1 (
  echo Не найден powershell.exe. Запустите INSTALL.ps1 вручную.
  pause
  exit /b 1
)
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0INSTALL.ps1" %*
set code=%errorlevel%
if not "%code%"=="0" (
  echo.
  echo Установка завершилась с кодом %code%. Прочитайте сообщение выше.
  pause
)
exit /b %code%
