$ErrorActionPreference = "Stop"

$baseUrl = "http://127.0.0.1:8080"
$mysqlExe = "D:\mysql-9.5.0-winx64\bin\mysql.exe"
$stressRoot = "D:\rilixiangmu01\stress-repos"

function Invoke-MySqlQuery([string]$db, [string]$sql) {
    $out = & $mysqlExe -u root -h 127.0.0.1 -P 3306 --batch --skip-column-names $db -e $sql 2>$null
    return $out
}

Write-Host "=== [1/6] Checking Cluster Readiness (expect control>=1, coding>=3) ===" -ForegroundColor Cyan
$loginBody = '{"username":"alice","password":"123456"}'
$token = $null
for ($i = 0; $i -lt 30; $i++) {
    try {
        $loginResp = Invoke-RestMethod -Uri "$baseUrl/api/v1/auth/login" -Method Post -ContentType "application/json" -Body $loginBody
        $token = $loginResp.data.token
        if ($token) { break }
    } catch {
        Start-Sleep -Seconds 2
    }
}
if (-not $token) { throw "Server 8080 failed to become ready for login!" }
$headers = @{ Authorization = "Bearer $token" }

$ready = $false
for ($i = 0; $i -lt 30; $i++) {
    try {
        $ov = (Invoke-RestMethod -Uri "$baseUrl/api/v1/cluster/overview" -Headers $headers -Method Get).data
        $ctrlCnt = @($ov.controlWorkers).Count
        $codeCnt = @($ov.codingWorkers).Count
        Write-Host ("  [{0}s] controlWorkers={1}, codingWorkers={2}" -f ($i*2), $ctrlCnt, $codeCnt)
        if ($ctrlCnt -ge 1 -and $codeCnt -ge 3) {
            $ready = $true
            break
        }
    } catch {
        Write-Host "  Waiting for server... $_"
    }
    Start-Sleep -Seconds 2
}
if (-not $ready) {
    throw "Cluster did not reach control>=1 and coding>=3 within 60s!"
}

Write-Host "`n=== [2/6] Initializing 5 Isolated Git Repos & 5 Projects ===" -ForegroundColor Cyan
New-Item -ItemType Directory -Force -Path $stressRoot | Out-Null
$existingProjects = (Invoke-RestMethod -Uri "$baseUrl/api/v1/projects" -Headers $headers -Method Get).data
$projectIds = @()

for ($p = 1; $p -le 5; $p++) {
    $repoDir = Join-Path $stressRoot "repo-$p"
    if (-not (Test-Path (Join-Path $repoDir ".git"))) {
        New-Item -ItemType Directory -Force -Path $repoDir | Out-Null
        Push-Location $repoDir
        git init -b main | Out-Null
        git config user.name "AgentFlow Stress"
        git config user.email "stress@agentflow.local"
        New-Item -ItemType Directory -Force -Path "src","tests" | Out-Null
        "# Chaos Benchmark Repo $p" | Out-File -FilePath "README.md" -Encoding utf8
        "" | Out-File -FilePath "src\__init__.py" -Encoding utf8
        git add . | Out-Null
        git commit -m "chore: init stress repo $p" | Out-Null
        Pop-Location
    }

    $projName = "Chaos-Benchmark-P$p"
    $found = $existingProjects | Where-Object { $_.name -eq $projName } | Select-Object -First 1
    if ($null -ne $found) {
        $projectIds += [long]$found.id
        Write-Host "  Reusing project $projName (id=$($found.id))"
    } else {
        $pBody = @{
            name = $projName
            repoPath = $repoDir
            defaultBranch = "main"
            sandboxImage = "agentflow-sandbox:latest"
            maxConcurrentRuns = 8
            dailyTokenLimit = 5000000
        } | ConvertTo-Json -Compress
        $created = (Invoke-RestMethod -Uri "$baseUrl/api/v1/projects" -Headers $headers -Method Post -ContentType "application/json" -Body $pBody).data
        $projectIds += [long]$created.id
        Write-Host "  Created project $projName (id=$($created.id), maxConcurrent=8)"
    }
}

Write-Host "`n=== [3/6] Creating 100 Tasks (20 per project x 5 projects) ===" -ForegroundColor Cyan
$batchTag = (Get-Date).ToString("HHmmss")
$taskIds = New-Object System.Collections.Generic.List[long]
$schedTime = (Get-Date).AddHours(2).ToString("yyyy-MM-ddTHH:mm:ss")
$endTime = (Get-Date).AddHours(2).AddMinutes(30).ToString("yyyy-MM-ddTHH:mm:ss")

Add-Type -AssemblyName System.Net.Http
$httpClient = New-Object System.Net.Http.HttpClient
$httpClient.Timeout = [TimeSpan]::FromSeconds(30)
$httpClient.DefaultRequestHeaders.Authorization = New-Object System.Net.Http.Headers.AuthenticationHeaderValue("Bearer", $token)

$createSw = [System.Diagnostics.Stopwatch]::StartNew()
for ($pIdx = 0; $pIdx -lt 5; $pIdx++) {
    $pidVal = $projectIds[$pIdx]
    for ($k = 1; $k -le 20; $k++) {
        $idx = $pIdx * 20 + $k
        $tObj = @{
            title = "Chaos-$batchTag-T$idx"
            prompt = "Implement benchmark module #$idx with unit test and summary report."
            scheduledAt = $schedTime
            endAt = $endTime
            scheduleType = "ONCE"
            dependsOn = @()
            priority = 5
            tokenBudget = 50000
        } | ConvertTo-Json -Compress
        $content = New-Object System.Net.Http.StringContent($tObj, [System.Text.Encoding]::UTF8, "application/json")
        $resp = $httpClient.PostAsync("$baseUrl/api/v1/projects/$pidVal/tasks", $content).GetAwaiter().GetResult()
        $respStr = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        if (-not $resp.IsSuccessStatusCode) {
            throw "Failed creating task $idx : $($resp.StatusCode) $respStr"
        }
        $parsed = $respStr | ConvertFrom-Json
        $taskIds.Add([long]$parsed.data.id)
    }
}
$createSw.Stop()
Write-Host ("  Created {0} tasks in {1:N2}s (taskIds: {2}..{3})" -f $taskIds.Count, $createSw.Elapsed.TotalSeconds, $taskIds[0], $taskIds[$taskIds.Count-1])

$taskIdCsv = ($taskIds -join ",")

Write-Host "`n=== [4/6] Firing 100-Task Concurrent Burst Trigger ===" -ForegroundColor Cyan
$burstStart = Get-Date
$totalSw = [System.Diagnostics.Stopwatch]::StartNew()

$triggerTasks = New-Object System.Collections.Generic.List[System.Threading.Tasks.Task[System.Net.Http.HttpResponseMessage]]
foreach ($tid in $taskIds) {
    $emptyContent = New-Object System.Net.Http.StringContent("", [System.Text.Encoding]::UTF8, "application/json")
    $triggerTasks.Add($httpClient.PostAsync("$baseUrl/api/v1/tasks/$tid/trigger-now", $emptyContent))
}
[System.Threading.Tasks.Task]::WaitAll($triggerTasks.ToArray())
$triggerOk = 0
foreach ($tt in $triggerTasks) {
    if ($tt.Result.IsSuccessStatusCode) { $triggerOk++ }
}
$burstMs = $totalSw.ElapsedMilliseconds
Write-Host ("  Triggered {0}/100 tasks concurrently in {1} ms!" -f $triggerOk, $burstMs) -ForegroundColor Green

Write-Host "`n=== [5/6] Monitoring & Injecting Real Worker Kill (kill -9 on port 8084) ===" -ForegroundColor Cyan
$killedWorker = $false
$killTimestamp = $null
$victimRunIds = @()
$peakRunning = 0
$maxWaitSec = 240

while ($totalSw.Elapsed.TotalSeconds -lt $maxWaitSec) {
    $statusRows = Invoke-MySqlQuery "agentflow" "SELECT status, COUNT(*) FROM af_run WHERE task_id IN ($taskIdCsv) GROUP BY status;"
    $counts = @{ READY = 0; RUNNING = 0; WAITING_APPROVAL = 0; FAILED = 0; CANCELLED = 0 }
    foreach ($row in $statusRows) {
        if (-not [string]::IsNullOrWhiteSpace($row)) {
            $parts = $row -split "`t"
            if ($parts.Length -ge 2) {
                $counts[$parts[0]] = [int]$parts[1]
            }
        }
    }

    if ($counts["RUNNING"] -gt $peakRunning) {
        $peakRunning = $counts["RUNNING"]
    }

    # Inject real kill -9 on coding-worker:8084 as soon as it owns running tasks
    if (-not $killedWorker -and $counts["RUNNING"] -ge 6) {
        $victimRows = Invoke-MySqlQuery "agentflow" "SELECT id FROM af_run WHERE task_id IN ($taskIdCsv) AND status='RUNNING' AND lease_owner LIKE 'coding-worker:8084%';"
        $victims = @($victimRows | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
        if ($victims.Count -ge 1) {
            $conn = Get-NetTCPConnection -LocalPort 8084 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
            if ($null -ne $conn) {
                $pid8084 = $conn.OwningProcess
                $victimRunIds = $victims
                $killTimestamp = Get-Date
                Write-Host ("  [CHAOS INJECTION @ {0:N2}s] Force-killing coding-worker:8084 (PID={1}) while it holds {2} active RUNNING tasks: [{3}]" -f $totalSw.Elapsed.TotalSeconds, $pid8084, $victims.Count, ($victims -join ",")) -ForegroundColor Red
                Stop-Process -Id $pid8084 -Force
                $killedWorker = $true
            }
        }
    }

    $done = $counts["WAITING_APPROVAL"] + $counts["FAILED"] + $counts["CANCELLED"]
    Write-Host ("  [{0,5:N1}s] READY={1,3}  RUNNING={2,2}  WAITING_APPROVAL={3,3}  FAILED={4}  (peakRunning={5}, killed8084={6})" -f $totalSw.Elapsed.TotalSeconds, $counts["READY"], $counts["RUNNING"], $counts["WAITING_APPROVAL"], $counts["FAILED"], $peakRunning, $killedWorker)

    if ($done -ge 100) {
        break
    }
    Start-Sleep -Milliseconds 1000
}

$totalSw.Stop()
$httpClient.Dispose()

Write-Host "`n=== [6/6] Collecting Exact Audit Metrics from MySQL ===" -ForegroundColor Cyan

$summarySql = @"
SELECT
  COUNT(*) AS total_runs,
  SUM(CASE WHEN status='WAITING_APPROVAL' THEN 1 ELSE 0 END) AS ok_runs,
  SUM(CASE WHEN status='FAILED' THEN 1 ELSE 0 END) AS failed_runs,
  SUM(CASE WHEN attempt_no > 1 THEN 1 ELSE 0 END) AS failover_runs,
  MAX(attempt_no) AS max_attempt,
  MAX(lease_token) AS max_lease_token
FROM af_run
WHERE task_id IN ($taskIdCsv);
"@
$summaryRow = (Invoke-MySqlQuery "agentflow" $summarySql) -split "`t"

$distSql = @"
SELECT
  SUBSTRING_INDEX(lease_owner, '@', 1) AS worker_node,
  COUNT(*) AS cnt
FROM af_run
WHERE task_id IN ($taskIdCsv)
GROUP BY worker_node
ORDER BY worker_node;
"@
$distRows = Invoke-MySqlQuery "agentflow" $distSql

$latSql = @"
SELECT
  TIMESTAMPDIFF(MICROSECOND, created_at, started_at) / 1000.0 AS queue_ms,
  TIMESTAMPDIFF(MICROSECOND, started_at, finished_at) / 1000.0 AS exec_ms,
  TIMESTAMPDIFF(MICROSECOND, created_at, finished_at) / 1000.0 AS e2e_ms,
  attempt_no,
  lease_token,
  id,
  SUBSTRING_INDEX(lease_owner, '@', 1) AS worker_node
FROM af_run
WHERE task_id IN ($taskIdCsv) AND started_at IS NOT NULL AND finished_at IS NOT NULL
ORDER BY id;
"@
$latRows = Invoke-MySqlQuery "agentflow" $latSql

$queueMsList = New-Object System.Collections.Generic.List[double]
$execMsList = New-Object System.Collections.Generic.List[double]
$e2eMsList = New-Object System.Collections.Generic.List[double]
$recoveredList = @()

foreach ($r in $latRows) {
    if ([string]::IsNullOrWhiteSpace($r)) { continue }
    $c = $r -split "`t"
    $qMs = [double]$c[0]
    $xMs = [double]$c[1]
    $eMs = [double]$c[2]
    $att = [int]$c[3]
    $tok = [int]$c[4]
    $rid = $c[5]
    $wnode = $c[6]
    $queueMsList.Add($qMs)
    $execMsList.Add($xMs)
    $e2eMsList.Add($eMs)
    if ($att -gt 1 -or $tok -gt 1) {
        $recoveredList += "run#$rid(attempt=$att,token=$tok,recoveredBy=$wnode,e2e=$([math]::Round($eMs/1000,2))s)"
    }
}

function Get-Percentile([System.Collections.Generic.List[double]]$list, [double]$p) {
    if ($list.Count -eq 0) { return 0 }
    $sorted = $list | Sort-Object
    $idx = [math]::Min($sorted.Count - 1, [math]::Max(0, [int][math]::Ceiling($p * $sorted.Count) - 1))
    return $sorted[$idx]
}

$totalSec = $totalSw.Elapsed.TotalSeconds
$throughput = 100.0 / $totalSec

Write-Host "`n==================== 100-CONCURRENT CHAOS BENCHMARK REPORT ====================" -ForegroundColor Yellow
Write-Host ("Total Tasks / Runs       : {0} (OK={1}, FAILED={2})" -f $summaryRow[0], $summaryRow[1], $summaryRow[2])
Write-Host ("Burst Trigger Time (100) : {0} ms" -f $burstMs)
Write-Host ("Total Wall-Clock Time    : {0:N2} s (including 15s crash lease-expiry failover!)" -f $totalSec)
Write-Host ("Effective Throughput     : {0:N2} tasks/s" -f $throughput)
Write-Host ("Peak Simultaneous RUNNING: {0} active sandboxes across 5 projects" -f $peakRunning)
Write-Host ("Kill -9 Injected?        : {0} (killed worker:8084 holding {1} active runs: [{2}])" -f $killedWorker, $victimRunIds.Count, ($victimRunIds -join ","))
Write-Host ("Failover Recovered Runs  : {0} runs (max_attempt={1}, max_lease_token={2})" -f $summaryRow[3], $summaryRow[4], $summaryRow[5])
if ($recoveredList.Count -gt 0) {
    Write-Host ("Recovered Run Details    : {0}" -f ($recoveredList -join "; "))
}
Write-Host ("Worker Distribution      :")
foreach ($d in $distRows) {
    if (-not [string]::IsNullOrWhiteSpace($d)) {
        $dp = $d -split "`t"
        Write-Host ("   - {0} : {1} tasks" -f $dp[0], $dp[1])
    }
}
Write-Host ("Queue Latency (ms)       : P50={0:N0} ms | P95={1:N0} ms | P99={2:N0} ms" -f (Get-Percentile $queueMsList 0.50), (Get-Percentile $queueMsList 0.95), (Get-Percentile $queueMsList 0.99))
Write-Host ("Exec Latency  (ms)       : P50={0:N0} ms | P95={1:N0} ms | P99={2:N0} ms" -f (Get-Percentile $execMsList 0.50), (Get-Percentile $execMsList 0.95), (Get-Percentile $execMsList 0.99))
Write-Host ("E2E Latency   (ms)       : P50={0:N0} ms | P95={1:N0} ms | P99={2:N0} ms" -f (Get-Percentile $e2eMsList 0.50), (Get-Percentile $e2eMsList 0.95), (Get-Percentile $e2eMsList 0.99))
Write-Host "===============================================================================" -ForegroundColor Yellow

# Also check Disjob sched_instance stats during the burst window
$burstStartStr = $burstStart.AddSeconds(-2).ToString("yyyy-MM-dd HH:mm:ss")
$disjobStats = Invoke-MySqlQuery "disjob" "SELECT job_id, COUNT(*), SUM(CASE WHEN run_type=4 THEN 1 ELSE 0 END) AS manual_event_driven FROM sched_instance WHERE created_at >= '$burstStartStr' GROUP BY job_id;"
Write-Host "`nDisjob sched_instance stats during benchmark:" -ForegroundColor Cyan
foreach ($ds in $disjobStats) {
    if (-not [string]::IsNullOrWhiteSpace($ds)) {
        Write-Host "  $ds"
    }
}

# Strict benchmark pass/fail assertions (prevents silent false-green reports)
$okRuns = [int]$summaryRow[1]
$failedRuns = [int]$summaryRow[2]
$failoverRuns = [int]$summaryRow[3]
if (-not $killedWorker) {
    throw "CHAOS ASSERTION FAILED: Worker kill -9 was never injected!"
}
if ($okRuns -ne 100 -or $failedRuns -ne 0) {
    throw "CHAOS ASSERTION FAILED: Expected 100/100 WAITING_APPROVAL with 0 FAILED, got OK=$okRuns FAILED=$failedRuns"
}
if ($failoverRuns -lt 1) {
    throw "CHAOS ASSERTION FAILED: Expected at least 1 run recovered via lease failover (attempt_no > 1), got $failoverRuns"
}
Write-Host "`n[PASS] All strict chaos assertions passed (OK=100/100, FAILED=0, kill-9 injected, failoverRecovered=$failoverRuns)!" -ForegroundColor Green
