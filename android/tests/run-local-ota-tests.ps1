# Локальные OTA-тесты без записи .class на диск (текущая среда).
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$java = Join-Path $root 'tools\jdk\bin\java.exe'
if (-not (Test-Path $java)) { throw "JDK not found: $java" }
& $java (Join-Path $root 'tests\InMemoryTestRunner.java') $root
if ($LASTEXITCODE -ne 0) { throw "OTA tests failed: $LASTEXITCODE" }
& $java (Join-Path $root 'tests\CompileAllRunner.java') $root
if ($LASTEXITCODE -ne 0) { throw "compile check failed: $LASTEXITCODE" }
