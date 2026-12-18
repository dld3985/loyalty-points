# Generates random local-only secrets into .\secrets (git-ignored): the three database
# passwords and the key for the customer reference in logs.
# Each file is named for the setting it holds, and has that one name everywhere: on disk, in
# compose.yaml, inside the container and in the application.
# Existing files are left untouched, so running this twice is safe.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$dir = Join-Path $root 'secrets'
New-Item -ItemType Directory -Force -Path $dir | Out-Null

$alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
foreach ($name in 'loyalty.db.superuser-password', 'loyalty.db.owner-password', 'loyalty.db.app-password', 'loyalty.logging.customer-ref-key') {
    $path = Join-Path $dir $name
    if (Test-Path -LiteralPath $path) {
        Write-Host "kept     $name"
        continue
    }
    $bytes = New-Object byte[] 40
    $rng.GetBytes($bytes)
    $value = -join ($bytes | ForEach-Object { $alphabet[$_ % $alphabet.Length] })
    # No trailing newline and no byte-order mark: the file content is exactly the secret.
    [System.IO.File]::WriteAllText($path, $value, (New-Object System.Text.UTF8Encoding($false)))
    Write-Host "created  $name"
}
