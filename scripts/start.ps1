# Builds and starts the whole stack, waits until it is healthy, and shows where everything is.
# Needs only Docker (with Compose v2). No JDK, no build step of your own.
#
#   powershell -ExecutionPolicy Bypass -File scripts\start.ps1              start, then open the Swagger UI page
#   powershell -ExecutionPolicy Bypass -File scripts\start.ps1 -NoBrowser   start without opening a browser
#
# Safe to run again: secrets are created once, and a container is replaced only if its image or
# settings changed. Data is kept either way.
param([switch]$NoBrowser)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

function Fail([string]$message) { [Console]::Error.WriteLine("start: $message"); exit 1 }
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { Fail 'Docker is required. See https://docs.docker.com/get-docker/' }
# Native tools write progress to stderr; that must not abort the script.
$ErrorActionPreference = 'Continue'
& docker compose version *> $null
if ($LASTEXITCODE -ne 0) { Fail "Docker Compose v2 is required (the 'docker compose' command)." }
& docker info *> $null
if ($LASTEXITCODE -ne 0) { Fail 'Docker is installed but not running.' }

& (Join-Path $PSScriptRoot 'init-local-secrets.ps1')
# Without this the builder attaches a build record to the image, the image id changes on every
# build, and Compose restarts the service each time even when nothing has changed.
$env:BUILDX_NO_DEFAULT_ATTESTATIONS = '1'
& docker compose up --build -d --wait
if ($LASTEXITCODE -ne 0) { Fail 'the stack did not start. See the output above, and: docker compose logs' }

# Ask Compose where the ports ended up, so an override in .env is reported correctly.
function Address([string]$service, [int]$port) { (& docker compose port $service $port 2>$null | Select-Object -First 1) }
$api = 'http://' + (Address app 8080)
$page = 'http://' + (Address proxy 8081)
$tls = 'https://localhost:' + ((Address proxy 8443) -replace '.*:', '')

Write-Host @"

The stack is up.

  Try it in a browser    $page
                         Swagger UI. Press Execute on each operation, top to bottom.
  Sample customers       sample-ava  sample-ben  sample-cara  sample-dev  sample-eli
                         Already recorded, to look at. Listed under Customers on that page.
  API, plain HTTP        $api
  API, TLS               $tls   (certificate from the stack's own authority)
  Developer console      Press F12 on that page. The calls to paste are in docs\demo.md
  Stop, keep the data    docker compose down
  Stop, delete the data  docker compose down -v
  Everything else        README.md

"@
if (-not $NoBrowser) { Start-Process $page }
exit 0
