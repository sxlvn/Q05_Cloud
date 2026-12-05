param(
  [Parameter(Mandatory)] [ValidatePattern('^[a-f0-9]{32}$')] [string] $AccountId,
  [Parameter(Mandatory)] [ValidatePattern('^[a-z0-9][a-z0-9-]*$')] [string] $Subdomain,
  [Parameter(Mandatory)] [ValidatePattern('^q05-[a-z0-9-]+$')] [string] $WorkerName,
  [ValidatePattern('^[a-zA-Z0-9_-]{1,32}$')] [string] $CarId = 'mycar',
  [ValidatePattern('^[1-9][0-9]{0,9}$')] [string] $OtaVersionCode = '312',
  [ValidatePattern('^[0-9][A-Za-z0-9._-]{0,47}$')] [string] $OtaVersionName = '5.66',
  [string] $Timezone = 'Asia/Irkutsk',
  [ValidatePattern('^([a-fA-F0-9]{64})?$')] [string] $OtaSha256 = '',
  [string] $ApplyTo
)
$ErrorActionPreference = 'Stop'
if ($ApplyTo -and $ApplyTo -cne "$AccountId/$WorkerName") {
    throw 'ApplyTo must match AccountId/WorkerName exactly.'
}
if ($env:CLOUDFLARE_ACCOUNT_ID -and $env:CLOUDFLARE_ACCOUNT_ID -cne $AccountId) {
    throw 'CLOUDFLARE_ACCOUNT_ID selects a different account.'
}
$root = Split-Path $PSScriptRoot -Parent
Push-Location $root
try {
    & node scripts/setup-selfhosted.mjs $AccountId $Subdomain $WorkerName $CarId $OtaVersionCode $OtaVersionName $Timezone $OtaSha256
    if ($LASTEXITCODE -ne 0) { throw 'Self-hosted configuration failed.' }
    $config = 'server/wrangler.selfhosted.toml'
    & pnpm exec wrangler deploy --config $config --dry-run --outdir dist-selfhosted
    if ($LASTEXITCODE -ne 0) { throw 'Self-hosted dry-run failed.' }
    if (-not $ApplyTo) {
        Write-Host "Dry-run passed. Re-run with -ApplyTo `"$AccountId/$WorkerName`" to deploy."
        exit 0
    }
    & pnpm exec wrangler deploy --config $config --secrets-file server/.env.selfhosted-secrets.json
    if ($LASTEXITCODE -ne 0) { throw 'Self-hosted deployment failed.' }
    & node scripts/selfhosted-client.mjs check
    if ($LASTEXITCODE -ne 0) { throw 'Post-deployment route check failed.' }
} finally {
    Pop-Location
}
