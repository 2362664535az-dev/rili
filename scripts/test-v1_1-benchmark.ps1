$ErrorActionPreference = "Stop"
$apiBase = "http://127.0.0.1:5176/api/v1"

function Invoke-Api {
    param([string]$Method, [string]$Url, [object]$Body = $null, [string]$Token = "")
    $args = @("-s", "-w", "`n%{http_code}", "-X", $Method, "-H", "Content-Type: application/json")
    if ($Token) {
        $args += @("-H", "Authorization: Bearer $Token")
    }
    if ($null -ne $Body) {
        $json = $Body | ConvertTo-Json -Depth 6 -Compress
        $tmp = [System.IO.Path]::GetTempFileName()
        [System.IO.File]::WriteAllText($tmp, $json, [System.Text.UTF8Encoding]::new($false))
        $args += @("--data-binary", "@$tmp", $Url)
        $raw = & curl.exe @args
        Remove-Item $tmp -Force
    } else {
        $args += @($Url)
        $raw = & curl.exe @args
    }
    $lines = $raw -split "`n"
    $status = [int]$lines[-1].Trim()
    $bodyStr = ($lines[0..($lines.Length - 2)] -join "`n").Trim()
    $parsed = $null
    try { $parsed = $bodyStr | ConvertFrom-Json } catch {}
    return @{ Status = $status; Raw = $bodyStr; Json = $parsed }
}

Start-Sleep -Seconds 3

Write-Host "=== 1. JWT Auth & RBAC Verification ===" -ForegroundColor Cyan
$unauth = Invoke-Api -Method GET -Url "$apiBase/projects"
Write-Host "Unauthenticated GET /projects -> HTTP $($unauth.Status)"
if ($unauth.Status -ne 401) { throw "Expected 401 when unauthenticated!" }

$aliceLogin = Invoke-Api -Method POST -Url "$apiBase/auth/login" -Body @{ username = "alice"; password = "123456" }
$bobLogin = Invoke-Api -Method POST -Url "$apiBase/auth/login" -Body @{ username = "bob"; password = "123456" }
$aliceToken = $aliceLogin.Json.data.token
$bobToken = $bobLogin.Json.data.token
Write-Host "Alice (ADMIN) logged in: HTTP $($aliceLogin.Status), role=$($aliceLogin.Json.data.role)"
Write-Host "Bob (MEMBER) logged in: HTTP $($bobLogin.Status), role=$($bobLogin.Json.data.role)"

Write-Host "`n=== 2. Init Clean Stress Git Repo & Project (maxConcurrentRuns=20) ===" -ForegroundColor Cyan
$stressRepo = "D:\rilixiangmu01\stress-lab-repo"
if (-not (Test-Path "$stressRepo\.git")) {
    powershell -ExecutionPolicy Bypass -File d:\rilixiangmu01\AgentFlow\scripts\init-demo-repo.ps1 -RepoPath $stressRepo
}
$projects = (Invoke-Api -Method GET -Url "$apiBase/projects" -Token $aliceToken).Json.data
$stressProj = $projects | Where-Object { $_.name -eq "Lab-Stress-Benchmark" } | Select-Object -First 1
if (-not $stressProj) {
    $stressProj = (Invoke-Api -Method POST -Url "$apiBase/projects" -Token $aliceToken -Body @{
        name = "Lab-Stress-Benchmark"
        description = "High-concurrency Disjob sharding & Worktree stress benchmark repo"
        repoPath = $stressRepo
        defaultBranch = "main"
        maxConcurrentRuns = 20
        dailyTokenLimit = 5000000
    }).Json.data
}
$pidStress = $stressProj.id
Write-Host "Stress Project ready: id=$pidStress, maxConcurrentRuns=$($stressProj.maxConcurrentRuns)"

Write-Host "`n=== 3. Burst 20 Concurrent Overlapping Tasks (Event-Driven Disjob Sharding!) ===" -ForegroundColor Cyan
$burstCount = 20
$now = (Get-Date).ToString("yyyy-MM-ddTHH:mm:ss")
$end = (Get-Date).AddHours(1).ToString("yyyy-MM-ddTHH:mm:ss")
$burstStart = Get-Date
$taskIds = @()
for ($i = 1; $i -le $burstCount; $i++) {
    $created = (Invoke-Api -Method POST -Url "$apiBase/projects/$pidStress/tasks" -Token $bobToken -Body @{
        title = "并发压测任务 #$i"
        prompt = "Stress test task $i"
        scheduleType = "ONCE"
        scheduledAt = $now
        endAt = $end
        dependsOnTaskIds = @()
        maxBudgetTokens = 200000
    }).Json.data
    $taskIds += $created.id
}
Write-Host "Created $burstCount overlapping tasks in $([Math]::Round(((Get-Date)-$burstStart).TotalSeconds, 2))s. Triggering all immediately..."

$triggerStart = Get-Date
foreach ($tid in $taskIds) {
    $null = Invoke-Api -Method POST -Url "$apiBase/tasks/$tid/trigger-now" -Token $aliceToken
}

$completedCount = 0
for ($tick = 0; $tick -lt 45; $tick++) {
    Start-Sleep -Seconds 2
    $allTasks = (Invoke-Api -Method GET -Url "$apiBase/projects/$pidStress/tasks" -Token $aliceToken).Json.data
    $burstTasks = $allTasks | Where-Object { $taskIds -contains $_.id }
    $waiting = ($burstTasks | Where-Object { $_.status -eq "WAITING_APPROVAL" }).Count
    $running = ($burstTasks | Where-Object { $_.status -eq "RUNNING" }).Count
    $queued = ($burstTasks | Where-Object { $_.status -eq "QUEUED" }).Count
    Write-Host "[$(([int]((Get-Date)-$triggerStart).TotalSeconds))s] WAITING_APPROVAL=$waiting | RUNNING=$running | QUEUED=$queued"
    if ($waiting -eq $burstCount) {
        $completedCount = $waiting
        break
    }
}
$totalBurstSec = [Math]::Round(((Get-Date) - $triggerStart).TotalSeconds, 2)
Write-Host "BURST RESULT: $completedCount / $burstCount tasks completed in ${totalBurstSec}s (throughput=$([Math]::Round($completedCount/$totalBurstSec, 2)) tasks/s)!" -ForegroundColor Green

Write-Host "`n=== 4. Test RBAC Forbidden (Bob 403) vs Allowed Merge (Alice 200 + Redis Distributed Lock) ===" -ForegroundColor Cyan
$sampleTask = ((Invoke-Api -Method GET -Url "$apiBase/projects/$pidStress/tasks" -Token $aliceToken).Json.data | Where-Object { $_.id -eq $taskIds[0] })
$sampleRunId = $sampleTask.currentRunId
$bobApprove = Invoke-Api -Method POST -Url "$apiBase/runs/$sampleRunId/approve" -Token $bobToken -Body @{ comment = "Bob tries to merge" }
Write-Host "Bob (MEMBER) approve attempt -> HTTP $($bobApprove.Status): $($bobApprove.Json.message)"
if ($bobApprove.Status -ne 403) { throw "Expected HTTP 403 for MEMBER approval!" }

$aliceApprove = Invoke-Api -Method POST -Url "$apiBase/runs/$sampleRunId/approve" -Token $aliceToken -Body @{ comment = "Alice ADMIN approves" }
Write-Host "Alice (ADMIN) approve attempt -> HTTP $($aliceApprove.Status), sha=$($aliceApprove.Json.data.mergeCommitSha)"
if ($aliceApprove.Status -ne 200) { throw "Expected HTTP 200 for ADMIN approval!" }

Write-Host "`n=== 5. Test Recurring CRON Task Auto-Advance on Merge ===" -ForegroundColor Cyan
$cronTask = (Invoke-Api -Method POST -Url "$apiBase/projects/$pidStress/tasks" -Token $aliceToken -Body @{
    title = "每日凌晨 02:00 周期基准回归"
    prompt = "Run nightly benchmark"
    scheduleType = "CRON"
    cronExpr = "0 0 2 * * *"
    scheduledAt = $now
    endAt = $end
    dependsOnTaskIds = @()
    maxBudgetTokens = 200000
}).Json.data
$cronRun = (Invoke-Api -Method POST -Url "$apiBase/tasks/$($cronTask.id)/trigger-now" -Token $aliceToken).Json.data
for ($i = 0; $i -lt 20; $i++) {
    Start-Sleep -Seconds 1
    $r = (Invoke-Api -Method GET -Url "$apiBase/runs/$($cronRun.id)" -Token $aliceToken).Json.data
    if ($r.status -eq "WAITING_APPROVAL") { break }
}
$cronApprove = Invoke-Api -Method POST -Url "$apiBase/runs/$($cronRun.id)/approve" -Token $aliceToken -Body @{ comment = "Approve recurring cron run" }
Write-Host "CRON approve -> nextCronScheduledAt=$($cronApprove.Json.data.nextCronScheduledAt)"

Write-Host "`n=== 6. Test Poison Pill Dead-Letter Protection (attempt 3/3 -> FAILED) ===" -ForegroundColor Cyan
$ppTask = (Invoke-Api -Method POST -Url "$apiBase/projects/$pidStress/tasks" -Token $aliceToken -Body @{
    title = "毒丸任务死信保护测试"
    prompt = "Poison pill test"
    scheduleType = "ONCE"
    scheduledAt = (Get-Date).AddHours(3).ToString("yyyy-MM-ddTHH:mm:ss")
    endAt = (Get-Date).AddHours(4).ToString("yyyy-MM-ddTHH:mm:ss")
    dependsOnTaskIds = @()
    maxBudgetTokens = 200000
}).Json.data
& "D:\mysql-9.5.0-winx64\bin\mysql.exe" -u root -e "INSERT INTO agentflow.af_run (task_id, project_id, idempotency_key, attempt_no, max_attempts, status, lease_token, lease_owner, lease_until, version) VALUES ($($ppTask.id), $pidStress, 'poison-pill-$($ppTask.id)', 3, 3, 'RUNNING', 3, 'dead-worker:9999', DATE_SUB(NOW(), INTERVAL 90 SECOND), 3); UPDATE agentflow.af_schedule_task SET status='RUNNING', current_run_id=LAST_INSERT_ID() WHERE id=$($ppTask.id);"
Write-Host "Injected Poison Pill (attempt 3/3, expired lease). Waiting for control-worker dead-letter transition..."
for ($i = 0; $i -lt 10; $i++) {
    Start-Sleep -Seconds 2
    $tNow = ((Invoke-Api -Method GET -Url "$apiBase/projects/$pidStress/tasks" -Token $aliceToken).Json.data | Where-Object { $_.id -eq $ppTask.id })
    if ($tNow.status -eq "FAILED") {
        $ppRun = (Invoke-Api -Method GET -Url "$apiBase/runs/$($tNow.currentRunId)" -Token $aliceToken).Json.data
        Write-Host "POISON PILL DEAD-LETTER VERIFIED! status=$($ppRun.status), reason=$($ppRun.summaryOutput)" -ForegroundColor Green
        break
    }
}

Write-Host "`n=== 7. Verify Live Disjob Cluster Overview & Load Balancing ===" -ForegroundColor Cyan
$cluster = (Invoke-Api -Method GET -Url "$apiBase/cluster/overview" -Token $aliceToken).Json.data
Write-Host "Online Control Workers: $($cluster.controlWorkers.Count) | Online Coding Workers: $($cluster.codingWorkers.Count)"
Write-Host "Worker Load Distribution:"
$cluster.workerDistribution | ForEach-Object { Write-Host "  - $($_.workerId): $($_.runCount) runs" }
Write-Host "Disjob Instance Stats:"
$cluster.instanceStats | ForEach-Object { Write-Host "  - jobId=$($_.jobId): total=$($_.totalInstances), eventDriven=$($_.eventDrivenCount)" }
