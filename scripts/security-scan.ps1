# Runs the scanner-based security checks against the image, the working tree and the running
# Compose stack, and writes the results to reports\security. Everything runs in containers;
# nothing is installed on the host. Requires the stack to be up for the dynamic scan.
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
$out = Join-Path $root 'reports\security'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$trivy = 'ghcr.io/aquasecurity/trivy:latest'
$zap = 'ghcr.io/zaproxy/zaproxy:stable'
Push-Location $root
try {
    Write-Host 'Image scan: operating-system packages and Java libraries inside loyalty-points:local'
    & docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v loyalty-points-trivy-cache:/root/.cache/ `
        $trivy image --quiet --scanners vuln --format table loyalty-points:local 2>&1 |
        Out-File -Encoding utf8 (Join-Path $out 'trivy-image.txt')

    Write-Host 'Working tree scan: committed-looking secrets, Dockerfile and Compose misconfiguration'
    # .\secrets is excluded on purpose: it is the git-ignored local secret store.
    # --offline-scan and skipping the build files keep the scanner from querying Maven Central,
    # which rate-limits; library vulnerabilities are covered by the image scan above.
    & docker run --rm -v "${root}:/src:ro" -v loyalty-points-trivy-cache:/root/.cache/ `
        $trivy fs --quiet --offline-scan --scanners secret,misconfig --skip-dirs target --skip-dirs perf/target `
        --skip-dirs reports --skip-dirs secrets --skip-files pom.xml --skip-files perf/pom.xml `
        --format table /src 2>&1 |
        Out-File -Encoding utf8 (Join-Path $out 'trivy-tree.txt')

    Write-Host 'Dynamic scan: OWASP ZAP API scan of the running service, over the stack network only'
    $work = Join-Path $out 'zap'
    New-Item -ItemType Directory -Force -Path $work | Out-Null
    # Point the scanner's copy of the API description at the service inside the stack network.
    # The first server entry is relative to the Swagger UI page and means nothing to a scanner; drop it.
    # The scanner sends the example values, so it gets ids of its own: the ones in the
    # description stay unused for whoever tries the API from the Swagger UI page.
    $spec = (Get-Content (Join-Path $root 'docs\openapi.yaml') -Raw) -replace 'http://127\.0\.0\.1:18080', 'http://app:8080' `
        -replace '(?m)^  - url: /\r?\n    description: [^\r\n]*\r?\n', '' `
        -replace '\bdemo-1\b', 'scan-1' -replace '\b(order|refund|redeem)-5001\b', '$1-scan-1'
    [System.IO.File]::WriteAllText((Join-Path $work 'openapi.yaml'), $spec, (New-Object System.Text.UTF8Encoding($false)))
    & docker run --rm --network loyalty-points_edge -v "${work}:/zap/wrk/:rw" `
        $zap zap-api-scan.py -t openapi.yaml -f openapi -r zap-report.html -J zap-report.json -I 2>&1 |
        Out-File -Encoding utf8 (Join-Path $out 'zap-console.txt')

    Write-Host "Done. Results in $out"
} finally { Pop-Location }
