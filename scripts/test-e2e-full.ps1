$ErrorActionPreference = "Stop"
# Route ALL requests through Vite Frontend Dev Server proxy (http://127.0.0.1:5176/api/v1)
# to verify both frontend dev server proxy AND backend REST/SSE!
$webBase = "http://127.0.0.1:5176"
$apiBase = "$webBase/api/v1"

function Invoke-Api {
    param([string]$Method, [string]$Url, [object]$Body = $null)
    $args = @("-s", "-w", "`n%{http_code}", "-X", $Method, "-H", "Content-Type: application/json")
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
    return @{ Status = $status; Raw = $bodyStr; Json = ($bodyStr | ConvertFrom-Json) }
}

Write-Host "=== 1. Verify Frontend HTML & Vite API Proxy ===" -ForegroundColor Cyan
$htmlStatus = & curl.exe -s -o NUL -w "%{http_code}" "$webBase/"
Write-Host "GET $webBase/ -> HTTP $htmlStatus"
if ($htmlStatus -ne "200") { throw "Frontend dev server did not return 200!" }
$health = Invoke-Api -Method GET -Url "$apiBase/health"
Write-Host "GET $apiBase/health -> HTTP $($health.Status), status=$($health.Json.data.status)"

Write-Host "`n=== 2. HITL Approve & Merge Task #1 (Run #1) -> Verify Real Git Merge & Downstream Task #2 Unlock ===" -ForegroundColor Cyan
$approve = Invoke-Api -Method POST -Url "$apiBase/runs/1/approve" -Body @{
    reviewerId = 1
    comment = "LGTM, median implementation and unit tests verified!"
}
Write-Host "POST /runs/1/approve -> HTTP $($approve.Status): $($approve.Raw)"
if ($approve.Status -ne 200) { throw "Approval failed!" }

Write-Host "`n--- Verify Real Git Merge Commit on main ---"
git -C D:\rilixiangmu01\demo-lab-repo log --oneline -n 5

Write-Host "`n=== 3. Verify Downstream Task #2 Auto-Unlocked & Dispatched to Coding Worker ===" -ForegroundColor Cyan
$maxWait = 120
$elapsed = 0
$task2Done = $false
while ($elapsed -lt $maxWait) {
    Start-Sleep -Seconds 5
    $elapsed += 5
    $tasks = (Invoke-Api -Method GET -Url "$apiBase/projects/1/tasks").Json.data
    $t1 = $tasks | Where-Object { $_.id -eq 1 }
    $t2 = $tasks | Where-Object { $_.id -eq 2 }
    Write-Host "[${elapsed}s] Task #1=$($t1.status) | Task #2=$($t2.status) (runId=$($t2.currentRunId))"
    if ($t2.status -in @("WAITING_APPROVAL", "SUCCEEDED", "FAILED")) {
        $task2Done = $true
        break
    }
}
if (-not $task2Done) { throw "Task #2 did not finish in time!" }

$run2 = (Invoke-Api -Method GET -Url "$apiBase/runs/2").Json.data
Write-Host "Run #2 completed: status=$($run2.status), branch=$($run2.branchName), leaseOwner=$($run2.leaseOwner), leaseToken=$($run2.leaseToken)"

Write-Host "`n=== 4. Test HITL Reject (--resume) + Fault Injection (Expired Lease Reclamation & Fencing Token) ===" -ForegroundColor Cyan
# Simulate Worker Crash (kill -9) during Run #2 by setting a synthetic expired lease on a fresh Run #3
$now = (Get-Date).ToString("yyyy-MM-ddTHH:mm:ss")
$end = (Get-Date).AddHours(1).ToString("yyyy-MM-ddTHH:mm:ss")
$t3 = (Invoke-Api -Method POST -Url "$apiBase/projects/1/tasks" -Body @{
    creatorId = 3
    title = "故障恢复测试任务（模拟 Worker 宕机租约过期接管）"
    prompt = "在 src/version_info.py 新增 VERSION = '1.0.0'，无需其他改动，简洁完成。"
    scheduledAt = (Get-Date).AddHours(2).ToString("yyyy-MM-ddTHH:mm:ss")
    endAt = (Get-Date).AddHours(3).ToString("yyyy-MM-ddTHH:mm:ss")
    dependsOnTaskIds = @()
    maxBudgetTokens = 100000
}).Json.data
Write-Host "Created Fault-Injection Task #$($t3.id)"

# Insert a RUNNING run with an ALREADY EXPIRED lease_until (simulating dead coding-worker:8081 with lease_token=1)
& "D:\mysql-9.5.0-winx64\bin\mysql.exe" -u root -e "INSERT INTO agentflow.af_run (task_id, project_id, idempotency_key, attempt_no, status, lease_token, lease_owner, lease_until, version) VALUES ($($t3.id), 1, 'fault-inj-task-$($t3.id)', 1, 'RUNNING', 1, 'dead-coding-worker:9999@killed', DATE_SUB(NOW(), INTERVAL 90 SECOND), 1); UPDATE agentflow.af_schedule_task SET status='RUNNING', current_run_id=LAST_INSERT_ID() WHERE id=$($t3.id);"
Write-Host "Injected dead-worker expired lease (lease_token=1, lease_until=NOW()-90s). Waiting for Control-Worker to reclaim & healthy Coding-Worker to take over..."

$reclaimStart = Get-Date
$recovered = $false
for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Seconds 3
    $runs = (Invoke-Api -Method GET -Url "$apiBase/projects/1/runs").Json.data
    $r3 = $runs | Where-Object { $_.taskId -eq $t3.id } | Select-Object -First 1
    if ($r3) {
        Write-Host "[$(([int]((Get-Date) - $reclaimStart).TotalSeconds))s] FaultRun #$($r3.id): status=$($r3.status), leaseToken=$($r3.leaseToken), attempt=$($r3.attemptNo), owner=$($r3.leaseOwner)"
        if ($r3.leaseToken -ge 2 -and $r3.status -in @("RUNNING", "WAITING_APPROVAL")) {
            $recovered = $true
            $recoverySec = [Math]::Round(((Get-Date) - $reclaimStart).TotalSeconds, 2)
            Write-Host "FAULT RECOVERY VERIFIED! Lease reclaimed and re-claimed by healthy worker with FencingToken=$($r3.leaseToken) in ${recoverySec}s!" -ForegroundColor Green
            if ($r3.status -eq "WAITING_APPROVAL") { break }
        }
    }
}
if (-not $recovered) { throw "Fault recovery did not trigger!" }

Write-Host "`n=== 5. Verify Token Usage Ledger & Project Stats ===" -ForegroundColor Cyan
$stats = (Invoke-Api -Method GET -Url "$apiBase/projects/1/stats").Json.data
Write-Host "Project Stats: todayTokens=$($stats.todayTokens), dailyLimit=$($stats.dailyTokenLimit), mode=$($stats.executionMode), running=$($stats.runningCount)/$($stats.maxConcurrentRuns)"
& "D:\mysql-9.5.0-winx64\bin\mysql.exe" -u root -e "SELECT id, task_id, run_id, model, input_tokens, output_tokens, cost_usd FROM agentflow.af_usage;"
& "D:\mysql-9.5.0-winx64\bin\mysql.exe" -u root -e "SELECT id, task_id, run_id, reviewer_id, decision, LEFT(merge_commit_sha, 8) AS sha FROM agentflow.af_approval_log;"
