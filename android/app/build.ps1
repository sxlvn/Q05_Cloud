param([switch]$R8, [switch]$Preview)
$ErrorActionPreference = 'Stop'
$ws = Split-Path $PSScriptRoot -Parent
$tools = Join-Path $ws 'tools'
$app = $PSScriptRoot
$build = Join-Path $app 'build'

function Step($msg) { Write-Host "== $msg" }

# ---- СЂР°СЃРїР°РєРѕРІРєР° С‚СѓР»С‡РµР№РЅР° (РѕРґРёРЅ СЂР°Р·)
if (-not (Test-Path (Join-Path $tools 'jdk\bin\javac.exe'))) {
    Step 'unzip JDK'
    $tmp = Join-Path $tools 'jdk-tmp'
    if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
    Expand-Archive -Path (Join-Path $tools 'jdk.zip') -DestinationPath $tmp -Force
    $inner = Get-ChildItem $tmp -Directory | Select-Object -First 1
    Move-Item $inner.FullName (Join-Path $tools 'jdk')
    Remove-Item -Recurse -Force $tmp
}
$jdk = Join-Path $tools 'jdk'
$javac = Join-Path $jdk 'bin\javac.exe'
$jar = Join-Path $jdk 'bin\jar.exe'
$keytool = Join-Path $jdk 'bin\keytool.exe'

if (-not (Test-Path (Join-Path $tools 'bt'))) {
    Step 'unzip build-tools'
    $tmp = Join-Path $tools 'bt-tmp'
    if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
    Expand-Archive -Path (Join-Path $tools 'build-tools_r34-windows.zip') -DestinationPath $tmp -Force
    $inner = Get-ChildItem $tmp -Directory | Select-Object -First 1
    Move-Item $inner.FullName (Join-Path $tools 'bt')
    Remove-Item -Recurse -Force $tmp
}

if (-not (Test-Path (Join-Path $tools 'platform\android.jar'))) {
    Step 'unzip platform'
    $tmp = Join-Path $tools 'plat-tmp'
    if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
    Expand-Archive -Path (Join-Path $tools 'platform-33_r02.zip') -DestinationPath $tmp -Force
    $inner = Get-ChildItem $tmp -Directory | Select-Object -First 1
    Move-Item $inner.FullName (Join-Path $tools 'platform')
    Remove-Item -Recurse -Force $tmp
}

$androidJar = Join-Path $tools 'platform\android.jar'
$aapt2 = Join-Path $tools 'bt\aapt2.exe'
$d8 = Join-Path $tools 'bt\d8.bat'
$zipalign = Join-Path $tools 'bt\zipalign.exe'
$apksigner = Join-Path $tools 'bt\apksigner.bat'
$manifestPath = Join-Path $app ($(if ($Preview) { 'AndroidManifest.preview.xml' } else { 'AndroidManifest.xml' }))
$manifestText = Get-Content $manifestPath -Raw
$versionCode = [regex]::Match($manifestText, 'android:versionCode="(\d+)"').Groups[1].Value
$versionName = [regex]::Match($manifestText, 'android:versionName="([^"]+)"').Groups[1].Value
if (-not $versionCode -or -not $versionName) { throw 'manifest versionCode/versionName missing' }
$outName = if ($Preview) { 'Q05Cloud-preview.apk' } else { "Q05Cloud-v$versionName.apk" }
$outApk = Join-Path $app $outName
foreach ($p in @($javac, $jar, $androidJar, $aapt2, $d8, $zipalign, $apksigner, $manifestPath)) {
    if (-not (Test-Path $p)) { throw "missing tool/config: $p" }
}
if (-not $Preview) {
    $prodText = $manifestText
    foreach ($required in @('android:sharedUserId="android.uid.system"', 'android:persistent="true"', 'android:process="com.wt.funbox"')) {
        if ($prodText -notmatch [regex]::Escape($required)) { throw "production manifest missing $required" }
    }
}

function Validate-ProductionApk([string]$apk) {
    $tree = (($(& $aapt2 dump xmltree $apk --file AndroidManifest.xml 2>&1) -join "`n") -replace "\s+", " ")
    $badging = (($(& $aapt2 dump badging $apk 2>&1) -join "`n") -replace "\s+", " ")
    $certs = (($(& $apksigner verify --print-certs $apk 2>&1) -join "`n") -replace "\s+", " ")
    foreach ($needle in @('android.uid.system', 'persistent', 'ru.q05cloud.app', '.BookService', '.VoiceService', '.RemoteService', '.ShutdownReceiver', '.CmdReceiver', '.WatchReceiver', '.BookReceiver')) {
        if ($tree -notmatch [regex]::Escape($needle)) { throw "production APK validation failed: missing $needle" }
    }
    if ($badging -notmatch [regex]::Escape("package: name='ru.q05cloud.app' versionCode='$versionCode' versionName='$versionName'")) { throw 'production APK validation failed: package/version' }
    if ($badging -notmatch [regex]::Escape("launchable-activity: name='ru.q05cloud.app.HmiV4Activity'")) { throw 'production APK validation failed: launcher' }
    if ($certs -notmatch 'c8a2e9bccf597c2fb6dc66bee293fc13f2fc47ec77bc6b2b0d52c11f51192ab8') { throw 'production APK validation failed: platform signature' }
    if ($tree -notmatch [regex]::Escape('.ShutdownReceiver')) { throw 'production APK validation failed: ShutdownReceiver' }
    Write-Host '== production APK validation: PASS'
}

# ---- СЃР±РѕСЂРєР°
if (Test-Path $build) { Remove-Item -Recurse -Force $build }
New-Item -ItemType Directory -Force (Join-Path $build 'classes') | Out-Null
New-Item -ItemType Directory -Force (Join-Path $build 'dex') | Out-Null

Step 'aapt2 compile'
& $aapt2 compile --dir (Join-Path $app 'res') -o (Join-Path $build 'res.zip')
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

Step 'aapt2 link'
& $aapt2 link -o (Join-Path $build 'base.apk') `
    --manifest $manifestPath `
    -I $androidJar -R (Join-Path $build 'res.zip') --auto-add-overlay `
    --min-sdk-version 28 --target-sdk-version 30
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

Step 'javac'
$srcs = Get-ChildItem -Recurse -Filter *.java (Join-Path $app 'src') | ForEach-Object { $_.FullName }
$eap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
& $javac -source 8 -target 8 -nowarn -encoding UTF-8 -bootclasspath $androidJar `
    -d (Join-Path $build 'classes') @srcs
$javacCode = $LASTEXITCODE
$ErrorActionPreference = $eap
if ($javacCode -ne 0) { throw 'javac failed' }

$classesForDex = Join-Path $build 'classes'
if ($R8) {
    Step 'R8 (release)'
    $r8Jar = Join-Path $tools 'r8.jar'
    if (-not (Test-Path $r8Jar)) {
        throw "R8 не найден: $r8Jar`nСкачайте его, например:`n  Invoke-WebRequest https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.5.34/r8-9.5.34.jar -OutFile tools\r8.jar"
    }
    $r8Out = Join-Path $build 'r8-classes'
    New-Item -ItemType Directory -Force $r8Out | Out-Null
    $inJar = Join-Path $build 'r8-input.jar'
    if (Test-Path $inJar) { Remove-Item $inJar -Force }
    & $jar cf $inJar -C (Join-Path $build 'classes') .
    & (Join-Path $jdk 'bin\java.exe') -cp $r8Jar com.android.tools.r8.R8 --release `
        --lib $androidJar --pg-conf (Join-Path $app 'proguard-rules.pro') `
        --output $r8Out $inJar
    if ($LASTEXITCODE -ne 0) { throw 'r8 failed' }
    $classesForDex = $r8Out
    Step 'R8 готов (obfuscated classes)'
}

Step 'd8'
# Один jar вместо сотни путей: иначе командная строка Windows упирается в лимит 32 КБ.
$classesJar = Join-Path $build 'classes.jar'
if (Test-Path $classesJar) { Remove-Item $classesJar -Force }
& $jar cf $classesJar -C $classesForDex .
if ($LASTEXITCODE -ne 0) { throw 'jar failed' }
& $d8 --release --lib $androidJar --min-api 26 --output (Join-Path $build 'dex') $classesJar
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

Step 'pack classes.dex'
Copy-Item (Join-Path $build 'base.apk') (Join-Path $build 'packed.apk') -Force
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open((Join-Path $build 'packed.apk'), 'Update')
$dexPath = Join-Path $build 'dex\classes.dex'
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dexPath, 'classes.dex') | Out-Null

# assets кладём сами: aapt2 -A на Windows пишет имена с обратными слэшами
$assetsDir = Join-Path $app 'assets'
if (Test-Path $assetsDir) {
    $rootLen = $assetsDir.Length + 1
    Get-ChildItem -Recurse -File $assetsDir | Where-Object { $_.FullName.Substring($rootLen) -notmatch '^tts[\\/]' } | ForEach-Object {
        $rel = 'assets/' + $_.FullName.Substring($rootLen).Replace('\', '/')
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $_.FullName, $rel,
            [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
}
$zip.Dispose()

Step 'zipalign'
& $zipalign -f 4 (Join-Path $build 'packed.apk') (Join-Path $build 'aligned.apk')
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

Step 'keystore + sign'
$ks = Join-Path $app 'debug.keystore'
if (-not (Test-Path $ks)) {
    & $keytool -genkeypair -keystore $ks -alias androiddebugkey -keyalg RSA -keysize 2048 `
        -validity 10000 -storepass android -keypass android `
        -dname 'CN=Android Debug,O=Android,C=US' | Out-Null
}
# ключи: сначала tools/platform.*, иначе keys/platform.* из репозитория
$pk8 = Join-Path $tools 'platform.pk8.der'
$x509 = Join-Path $tools 'platform.x509.pem'
if (-not (Test-Path $pk8)) { $pk8 = Join-Path $ws 'keys\platform.pk8.der' }
if (-not (Test-Path $x509)) { $x509 = Join-Path $ws 'keys\platform.x509.pem' }
$signedNew = $outApk + '.new'
& $apksigner sign --key $pk8 --cert $x509 --out $signedNew (Join-Path $build 'aligned.apk')
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }
Move-Item $signedNew $outApk -Force
if ($Preview) {
    Write-Host '== preview APK built (system attributes intentionally absent)'
} else {
    Validate-ProductionApk $outApk
    Copy-Item $outApk (Join-Path $app 'warmcfg.apk') -Force
}
Step 'done'
Get-Item $outApk | Select-Object FullName, Length

