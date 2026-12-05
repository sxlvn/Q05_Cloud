param(
    [Parameter(Mandatory)]
    [string]$LogoPath,
    [string]$WebRoot
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$logo = [System.Drawing.Image]::FromFile((Resolve-Path -LiteralPath $LogoPath).Path)

function Save-LauncherIcon([int]$Size, [string]$Destination) {
    $bitmap = [System.Drawing.Bitmap]::new($Size, $Size)
    $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
    $bounds = [System.Drawing.Rectangle]::new(0, 0, $Size, $Size)
    $background = [System.Drawing.Drawing2D.LinearGradientBrush]::new(
        $bounds, [System.Drawing.Color]::FromArgb(40, 43, 50),
        [System.Drawing.Color]::FromArgb(14, 15, 19), 90.0)
    try {
        $graphics.FillRectangle($background, $bounds)
        $graphics.InterpolationMode = 'HighQualityBicubic'
        $graphics.PixelOffsetMode = 'HighQuality'
        $width = [int][Math]::Round($Size * 0.82)
        $height = [int][Math]::Round($width * $logo.Height / $logo.Width)
        $mark = [System.Drawing.Rectangle]::new(
            [int][Math]::Floor(($Size - $width) / 2),
            [int][Math]::Floor(($Size - $height) / 2),
            $width, $height)
        $graphics.DrawImage($logo, $mark)
        $bitmap.Save($Destination, [System.Drawing.Imaging.ImageFormat]::Png)
    } finally {
        $background.Dispose()
        $graphics.Dispose()
        $bitmap.Dispose()
    }
}

try {
    $sizes = [ordered]@{ mdpi = 48; hdpi = 72; xhdpi = 96; xxhdpi = 144; xxxhdpi = 192 }
    foreach ($entry in $sizes.GetEnumerator()) {
        $directory = Join-Path $PSScriptRoot ("res/mipmap-" + $entry.Key)
        Save-LauncherIcon $entry.Value (Join-Path $directory 'ic_launcher.png')
    }
    if ($WebRoot) {
        Save-LauncherIcon 180 (Join-Path $WebRoot 'apple-touch-icon.png')
        Save-LauncherIcon 192 (Join-Path $WebRoot 'app-icon-192.png')
        Save-LauncherIcon 512 (Join-Path $WebRoot 'app-icon-512.png')
    }
} finally {
    $logo.Dispose()
}
