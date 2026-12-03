# One-click local startup script for AgentFlow (requires MySQL on 3306 & Redis on 6379)
# Tip: Run `docker compose -f deploy/docker-compose.yml up -d` if Docker Desktop is running.

$jdk17 = Get-ChildItem "C:\Program Files\Eclipse Adoptium" -Directory -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -like "jdk-17*" } |
    Sort-Object Name -Descending |
    Select-Object -First 1 -ExpandProperty FullName

if (-not $jdk17) {
    Write-Error "JDK 17 not found under C:\Program Files\Eclipse Adoptium"
    exit 1
}

$java = "$jdk17\bin\java.exe"
$root = "D:\rilixiangmu01\AgentFlow"

Write-Host "[1/4] Starting agentflow-server (Disjob Supervisor + API + SSE) on :8080..." -ForegroundColor Cyan
Start-Process $java -ArgumentList "-jar", "$root\agentflow\agentflow-server\target\agentflow-server-1.0.0-SNAPSHOT.jar"

Write-Host "[2/4] Starting agentflow-control worker on :8082..." -ForegroundColor Cyan
Start-Process $java -ArgumentList "-jar", "$root\agentflow\agentflow-worker\target\agentflow-worker-1.0.0-SNAPSHOT.jar", "--spring.profiles.active=control", "--server.port=8082"

Write-Host "[3/4] Starting 2x agentflow-coding workers on :8081 and :8083..." -ForegroundColor Cyan
Start-Process $java -ArgumentList "-jar", "$root\agentflow\agentflow-worker\target\agentflow-worker-1.0.0-SNAPSHOT.jar", "--spring.profiles.active=coding", "--server.port=8081"
Start-Process $java -ArgumentList "-jar", "$root\agentflow\agentflow-worker\target\agentflow-worker-1.0.0-SNAPSHOT.jar", "--spring.profiles.active=coding", "--server.port=8083"

Write-Host "[4/4] Starting React frontend (agentflow-web) on :5173..." -ForegroundColor Cyan
Start-Process "cmd.exe" -ArgumentList "/k", "cd /d $root\agentflow\agentflow-web && npm run dev"

Write-Host "`nAll services launched! Open http://localhost:5173 in your browser." -ForegroundColor Green
