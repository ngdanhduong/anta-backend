param(
    [Parameter(Position = 0)]
    [ValidateSet("start", "stop-yard1", "start-yard1", "stop-all", "status")]
    [string]$Action = "status"
)

$Root = Split-Path -Parent $PSScriptRoot
$DataDir = Join-Path $Root ".anta-data"
if (-not (Test-Path $DataDir)) { New-Item -ItemType Directory -Path $DataDir | Out-Null }

function Wait-Port($Port, $TimeoutSec = 30) {
    for ($i = 0; $i -lt $TimeoutSec; $i++) {
        $conn = netstat -ano | Select-String ":$Port\s+.*LISTENING"
        if ($conn) { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}

function Start-JarWindow($Title, $JarRel, $ArgsStr) {
    $jarPath = Join-Path $Root $JarRel
    $cmd = "title $Title; Write-Host '=== $Title ===' -ForegroundColor Cyan; java -jar `"$jarPath`" $ArgsStr"
    Start-Process powershell -ArgumentList "-NoExit", "-Command", $cmd -WorkingDirectory $Root
}

function Stop-ByPort($Port) {
    $lines = netstat -ano | Select-String ":$Port\s+.*LISTENING"
    foreach ($l in $lines) {
        $parts = ($l.ToString().Trim() -split "\s+")
        $procId = $parts[-1]
        if ($procId -match "^\d+$") {
            Stop-Process -Id ([int]$procId) -Force -ErrorAction SilentlyContinue
            Write-Host "Stopped PID $procId on port $Port" -ForegroundColor Yellow
        }
    }
}

$yardDb = "--spring.datasource.url=jdbc:h2:file:$($DataDir -replace '\\','/')/anta_yard;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;AUTO_SERVER=TRUE"
$authDb = "--spring.datasource.url=jdbc:h2:file:$($DataDir -replace '\\','/')/anta_auth;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;AUTO_SERVER=TRUE"
$bookDb = "--spring.datasource.url=jdbc:h2:file:$($DataDir -replace '\\','/')/anta_booking;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;AUTO_SERVER=TRUE"
$payDb  = "--spring.datasource.url=jdbc:h2:file:$($DataDir -replace '\\','/')/anta_payment;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;AUTO_SERVER=TRUE"

switch ($Action) {
    "start" {
        Write-Host "1. Khoi dong SERVICE-REGISTRY (:8761)..." -ForegroundColor Green
        Start-JarWindow "SERVICE-REGISTRY :8761" "service-registry\target\service-registry-0.0.1-SNAPSHOT.jar" ""
        if (-not (Wait-Port 8761 35)) {
            Write-Host "Khong thay port 8761 mo kip thoi!" -ForegroundColor Red
            exit 1
        }
        Write-Host "2. Khoi dong 6 Microservices con lai (4 DB doc lap)..." -ForegroundColor Green
        Start-JarWindow "AUTH-SERVICE :8085" "auth-service\target\auth-service-0.0.1-SNAPSHOT.jar" "--server.port=8085 `"$authDb`""
        Start-JarWindow "YARD-SERVICE-1 :8081" "yard-service\target\yard-service-0.0.1-SNAPSHOT.jar" "--server.port=8081 `"$yardDb`""
        Start-JarWindow "YARD-SERVICE-2 :8082" "yard-service\target\yard-service-0.0.1-SNAPSHOT.jar" "--server.port=8082 `"$yardDb`""
        Start-JarWindow "BOOKING-SERVICE :8083" "booking-service\target\booking-service-0.0.1-SNAPSHOT.jar" "--server.port=8083 `"$bookDb`""
        Start-JarWindow "PAYMENT-SERVICE :8084" "payment-service\target\payment-service-0.0.1-SNAPSHOT.jar" "--server.port=8084 `"$payDb`""
        Start-JarWindow "API-GATEWAY :8080" "api-gateway\target\api-gateway-0.0.1-SNAPSHOT.jar" "--server.port=8080"
        Write-Host "Doi ~15s de cac service dang ky vao http://localhost:8761/" -ForegroundColor Cyan
    }
    "stop-yard1" { Stop-ByPort 8081 }
    "start-yard1" { Start-JarWindow "YARD-SERVICE-1 :8081" "yard-service\target\yard-service-0.0.1-SNAPSHOT.jar" "--server.port=8081 `"$yardDb`"" }
    "stop-all" {
        foreach ($p in @(8080, 8081, 8082, 8083, 8084, 8085, 8761)) { Stop-ByPort $p }
    }
    "status" {
        netstat -ano | Select-String ":(8761|8080|8081|8082|8083|8084|8085)\s+.*LISTENING"
    }
}
