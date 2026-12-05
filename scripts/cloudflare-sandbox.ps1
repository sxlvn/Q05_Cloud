param(
  [Parameter(Mandatory)] [ValidatePattern('^[a-f0-9]{32}$')] [string] $AccountId,
  [Parameter(Mandatory)] [ValidatePattern('^[a-z0-9][a-z0-9-]*$')] [string] $Subdomain,
  [Parameter(Mandatory)] [ValidatePattern('^q05-sandbox-[a-z0-9-]+$')] [string] $WorkerName,
  [ValidateSet("https-sandbox", "https-vehicle")] [string] $Profile = "https-sandbox",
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
    & node scripts/setup-sandbox.mjs $AccountId $Subdomain $WorkerName $Profile
    if ($LASTEXITCODE -ne 0) { throw 'Sandbox configuration failed.' }
    $config = 'server/wrangler.sandbox.toml'
    & pnpm exec wrangler deploy --config $config --dry-run --outdir dist-sandbox
    if ($LASTEXITCODE -ne 0) { throw 'Sandbox dry-run failed.' }
    if ($ApplyTo) {
        & pnpm exec wrangler deploy --config $config --secrets-file server/.env.sandbox-secrets.json
        if ($LASTEXITCODE -ne 0) { throw 'Sandbox deployment failed.' }
        & node scripts/sandbox-client.mjs check
        if ($LASTEXITCODE -ne 0) { throw 'Public and private route check failed after deployment.' }
    }
} finally {
    Pop-Location
}
