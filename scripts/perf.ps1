# Runs the performance baseline against the local Compose stack and writes everything to
# reports\perf: the Gatling console summary, PostgreSQL per-statement timings, query plans
# and the environment it ran on. Targets only this stack, on loopback. Sets no pass/fail target.
param(
    [int]$Users = 16,
    [int]$DurationSeconds = 60,
    [int]$Customers = 5000,
    [int]$PurchasesPerCustomer = 20,
    [string]$BaseUrl = 'http://127.0.0.1:18080'
)
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root 'reports\perf'
New-Item -ItemType Directory -Force -Path $out | Out-Null
Push-Location $root
try {
    & docker compose -f compose.yaml -f compose.perf.yaml up -d --wait 2>$null | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'stack did not start' }

    Write-Host "Seeding $Customers customers x $PurchasesPerCustomer purchases"
    Get-Content perf\sql\seed.sql -Raw | & docker compose exec -T db psql -q -U loyalty_owner -d loyalty `
        -v "customers=$Customers" -v "per=$PurchasesPerCustomer" | Out-File -Encoding utf8 (Join-Path $out 'dataset.txt')
    Get-Content (Join-Path $out 'dataset.txt') | Select-Object -Last 5

    'CREATE EXTENSION IF NOT EXISTS pg_stat_statements; SELECT pg_stat_statements_reset();' |
        & docker compose exec -T db psql -q -U postgres -d loyalty | Out-Null

    Write-Host "Running Gatling: $Users concurrent callers for $DurationSeconds s"
    & .\mvnw.cmd -B -f perf\pom.xml gatling:test "-Dperf.baseUrl=$BaseUrl" "-Dperf.users=$Users" `
        "-Dperf.durationSeconds=$DurationSeconds" "-Dperf.customers=$Customers" 2>&1 |
        Out-File -Encoding utf8 (Join-Path $out 'gatling-console.log')
    $gatlingExit = $LASTEXITCODE

    @'
\pset pager off
SELECT calls,
       round(mean_exec_time::numeric, 3)   AS mean_ms,
       round(stddev_exec_time::numeric, 3) AS stddev_ms,
       round(max_exec_time::numeric, 3)    AS max_ms,
       round(total_exec_time::numeric, 0)  AS total_ms,
       rows,
       left(regexp_replace(query, '\s+', ' ', 'g'), 110) AS statement
FROM pg_stat_statements s JOIN pg_roles r ON r.oid = s.userid
WHERE r.rolname = 'loyalty_app'
ORDER BY total_exec_time DESC LIMIT 15;
'@ | & docker compose exec -T db psql -q -U postgres -d loyalty | Out-File -Encoding utf8 (Join-Path $out 'pg-stat-statements.txt')

    Get-Content perf\sql\explain.sql -Raw | & docker compose exec -T db psql -q -U loyalty_owner -d loyalty |
        Out-File -Encoding utf8 (Join-Path $out 'query-plans.txt')

    $cs = Get-CimInstance Win32_ComputerSystem
    $cpu = (Get-CimInstance Win32_Processor | Select-Object -First 1).Name
    @(
        "date_utc=$([DateTime]::UtcNow.ToString('s'))Z",
        "host_cpu=$cpu",
        "host_logical_cpus=$($cs.NumberOfLogicalProcessors)",
        "host_ram_gb=$([Math]::Round($cs.TotalPhysicalMemory / 1GB, 1))",
        "docker=$(& docker version --format '{{.Server.Version}}')",
        "docker_vm=$(& docker info --format 'cpus={{.NCPU}} mem_bytes={{.MemTotal}}')",
        "app_limits=$(& docker inspect loyalty-points-app-1 --format 'nano_cpus={{.HostConfig.NanoCpus}} mem_bytes={{.HostConfig.Memory}}')",
        "db_limits=$(& docker inspect loyalty-points-db-1 --format 'nano_cpus={{.HostConfig.NanoCpus}} mem_bytes={{.HostConfig.Memory}}')",
        "app_image=$(& docker inspect loyalty-points-app-1 --format '{{.Image}}')",
        "db_image=$(& docker inspect loyalty-points-db-1 --format '{{.Config.Image}}')",
        "users=$Users duration_s=$DurationSeconds customers=$Customers purchases_per_customer=$PurchasesPerCustomer",
        "load_generator=same host as the stack (competes for CPU)"
    ) | Out-File -Encoding utf8 (Join-Path $out 'environment.txt')

    Write-Host "Gatling exit code: $gatlingExit. Results in $out"
    exit $gatlingExit
} finally { Pop-Location }
