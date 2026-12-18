# End-to-end smoke test against the running Compose stack:
# health, then purchase -> balance -> redeem -> balance, a retry of each write, and the TLS endpoint.
# Exits non-zero on the first failed expectation. Uses synthetic data only.
param(
    [string]$BaseUrl = 'http://127.0.0.1:18080',
    [string]$TlsUrl = 'https://localhost:18443'
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$script:failures = 0

function Check([string]$name, [bool]$ok, [string]$detail = '') {
    if ($ok) { Write-Host "PASS  $name" } else { Write-Host "FAIL  $name  $detail"; $script:failures++ }
}

function Call([string]$method, [string]$path, $body = $null, [hashtable]$headers = @{}) {
    $req = @{ Method = $method; Uri = "$BaseUrl$path"; Headers = $headers; UseBasicParsing = $true }
    if ($null -ne $body) { $req.Body = ($body | ConvertTo-Json -Compress); $req.ContentType = 'application/json' }
    try {
        $r = Invoke-WebRequest @req
        # Windows PowerShell returns bytes for content types it does not recognise as text.
        $text = [System.Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray())
        return @{ Status = [int]$r.StatusCode; Json = ($text | ConvertFrom-Json) }
    } catch {
        $resp = $_.Exception.Response
        if ($null -eq $resp) { throw }
        $reader = New-Object System.IO.StreamReader($resp.GetResponseStream())
        return @{ Status = [int]$resp.StatusCode; Json = ($reader.ReadToEnd() | ConvertFrom-Json) }
    }
}

$suffix = [Guid]::NewGuid().ToString('N').Substring(0, 10)
$customer = "smoke-$suffix"
$order = "order-$suffix"

$health = Call GET '/actuator/health/readiness'
Check 'service is ready' ($health.Status -eq 200 -and $health.Json.status -eq 'UP')

$rewards = Call GET '/api/v1/rewards'
Check 'catalog lists free-coffee at 50 points' (@($rewards.Json.items | Where-Object { $_.code -eq 'free-coffee' -and $_.costPoints -eq 50 }).Count -eq 1)

$earn = Call POST "/api/v1/customers/$customer/purchases" @{ purchaseId = $order; amount = 120.75; currency = 'USD' }
Check 'purchase of 120.75 earns 120 points' ($earn.Status -eq 201 -and $earn.Json.pointsEarned -eq 120) "status=$($earn.Status)"

$again = Call POST "/api/v1/customers/$customer/purchases" @{ purchaseId = $order; amount = 120.75; currency = 'USD' }
Check 'retried purchase is replayed, not re-earned' ($again.Status -eq 200 -and $again.Json.replayed -eq $true)

$balance = Call GET "/api/v1/customers/$customer/balance"
Check 'balance is 120' ($balance.Json.availablePoints -eq 120) "got=$($balance.Json.availablePoints)"

$redeem = Call POST "/api/v1/customers/$customer/redemptions" @{ rewardCode = 'free-coffee' } @{ 'Idempotency-Key' = "smoke-$suffix" }
Check 'redeeming free-coffee spends 50' ($redeem.Status -eq 201 -and $redeem.Json.pointsSpent -eq 50) "status=$($redeem.Status)"

$redeemAgain = Call POST "/api/v1/customers/$customer/redemptions" @{ rewardCode = 'free-coffee' } @{ 'Idempotency-Key' = "smoke-$suffix" }
Check 'retried redemption is replayed, not re-spent' ($redeemAgain.Status -eq 200 -and $redeemAgain.Json.replayed -eq $true)

$after = Call GET "/api/v1/customers/$customer/balance"
Check 'balance is 70 after redemption' ($after.Json.availablePoints -eq 70) "got=$($after.Json.availablePoints)"

$tooMuch = Call POST "/api/v1/customers/$customer/redemptions" @{ rewardCode = 'tote-bag' } @{ 'Idempotency-Key' = "smoke-big-$suffix" }
Check 'unaffordable reward is refused with INSUFFICIENT_POINTS' ($tooMuch.Status -eq 409 -and $tooMuch.Json.code -eq 'INSUFFICIENT_POINTS')

# TLS: trust only this stack's own certificate authority, exported from the proxy container.
$reports = Join-Path $root 'reports'
New-Item -ItemType Directory -Force -Path $reports | Out-Null
$ca = Join-Path $reports 'local-ca-root.crt'
# Native tools write progress to stderr; that must not abort the script.
$ErrorActionPreference = 'Continue'
Push-Location $root
try {
    & docker compose cp proxy:/data/caddy/pki/authorities/local/root.crt $ca 2>$null | Out-Null
} finally { Pop-Location }
if (Test-Path -LiteralPath $ca) {
    $tlsBody = & curl.exe --silent --show-error --ssl-no-revoke --cacert $ca "$TlsUrl/api/v1/customers/$customer/balance" 2>&1
    Check 'TLS endpoint serves the API with a certificate from the stack CA' ("$tlsBody" -match '"availablePoints":70') "$tlsBody"
    $untrusted = & curl.exe --silent --ssl-no-revoke --output NUL --write-out '%{http_code}' "$TlsUrl/api/v1/rewards" 2>&1
    Check 'TLS certificate is not trusted without that CA' ("$untrusted" -notmatch '200')
    $hidden = & curl.exe --silent --ssl-no-revoke --cacert $ca --output NUL --write-out '%{http_code}' "$TlsUrl/actuator/health" 2>&1
    Check 'management endpoints are not published through the proxy' ("$hidden" -eq '404') "got=$hidden"
} else {
    Check 'stack CA certificate exported from proxy' $false 'docker compose cp failed'
}

if ($script:failures -gt 0) { Write-Host "SMOKE FAILED: $($script:failures) check(s)"; exit 1 }
Write-Host 'SMOKE PASSED'
