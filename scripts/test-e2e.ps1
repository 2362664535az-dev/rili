$ErrorActionPreference = "Stop"
$base = "http://127.0.0.1:8080/api/v1"

function Invoke-ApiJson {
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

Write-Host "=== 1. Disjob Supervisor & Workers Check ===" -ForegroundColor Cyan
& "D:\mysql-9.5.0-winx64\bin\mysql.exe" -u root -e "SELECT job_id, COUNT(*) AS instances FROM disjob.sched_instance GROUP BY job_id;"

Write-Host "`n=== 2. Create Task A (Real DeepSeek + Claude Code) & Task B (Depends on A) ===" -ForegroundColor Cyan
$now = (Get-Date).ToString("yyyy-MM-ddTHH:mm:ss")
$end = (Get-Date).AddHours(1).ToString("yyyy-MM-ddTHH:mm:ss")

$resA = Invoke-ApiJson -Method POST -Url "$base/projects/1/tasks" -Body @{
    creatorId = 1
    title = "新增 median 中位数指标与单元测试"
    prompt = "在 src/metrics.py 中新增 median(values) 函数（空列表抛出 ValueError），在 tests/test_metrics.py 中补充奇数和偶数长度及空列表的单元测试，保持代码简洁。完成后总结改动。"
    scheduledAt = $now
    endAt = $end
    dependsOnTaskIds = @()
    maxBudgetTokens = 200000
}
$taskA = $resA.Json.data
Write-Host "Created Task A: id=$($taskA.id), status=$($taskA.status), version=$($taskA.version)"

$resB = Invoke-ApiJson -Method POST -Url "$base/projects/1/tasks" -Body @{
    creatorId = 2
    title = "新增 variance 方差指标（依赖 Task A 合并后执行）"
    prompt = "在 src/variance.py 中新增 sample_variance(values) 函数并新增 tests/test_variance.py 单元测试，保持代码简洁。"
    scheduledAt = $now
    endAt = $end
    dependsOnTaskIds = @($taskA.id)
    maxBudgetTokens = 200000
}
$taskB = $resB.Json.data
Write-Host "Created Task B: id=$($taskB.id), dependsOn=[$($taskA.id)]"

Write-Host "`n=== 3. Test Optimistic Lock (409 Conflict) ===" -ForegroundColor Cyan
$updOk = Invoke-ApiJson -Method PATCH -Url "$base/tasks/$($taskB.id)" -Body @{
    version = 0
    title = "新增 variance 方差指标与单测（依赖 Task A）"
}
Write-Host "Valid update (v0 -> v1): HTTP $($updOk.Status), newVersion=$($updOk.Json.data.version)"
$updConflict = Invoke-ApiJson -Method PATCH -Url "$base/tasks/$($taskB.id)" -Body @{
    version = 0
    title = "Stale overwrite attempt"
}
Write-Host "Stale update (v0 again): HTTP $($updConflict.Status), msg=$($updConflict.Json.message)"
if ($updConflict.Status -ne 409) { throw "Expected HTTP 409 on optimistic lock conflict!" }

Write-Host "`n=== 4. Test DAG Cycle Detection (400 Bad Request) ===" -ForegroundColor Cyan
$cycleAttempt = Invoke-ApiJson -Method PATCH -Url "$base/tasks/$($taskA.id)" -Body @{
    version = $taskA.version
    dependsOnTaskIds = @($taskB.id)
}
Write-Host "Cycle A -> B -> A attempt: HTTP $($cycleAttempt.Status), msg=$($cycleAttempt.Json.message)"
if ($cycleAttempt.Status -ne 400) { throw "Expected HTTP 400 on cyclic dependency!" }

Write-Host "`n=== 5. Wait for Disjob Control-Worker & Coding-Worker to Auto-Dispatch Task A (Real Claude + DeepSeek!) ===" -ForegroundColor Cyan
$maxWaitSec = 150
$waited = 0
$finalTaskA = $null
while ($waited -lt $maxWaitSec) {
    Start-Sleep -Seconds 5
    $waited += 5
    $tasksRes = Invoke-ApiJson -Method GET -Url "$base/projects/1/tasks"
    $curA = $tasksRes.Json.data | Where-Object { $_.id -eq $taskA.id }
    $curB = $tasksRes.Json.data | Where-Object { $_.id -eq $taskB.id }
    Write-Host "[${waited}s] Task A: status=$($curA.status), runId=$($curA.currentRunId) | Task B: status=$($curB.status)"
    if ($curA.status -in @("WAITING_APPROVAL", "FAILED", "SUCCEEDED")) {
        $finalTaskA = $curA
        break
    }
}

if ($null -eq $finalTaskA) { throw "Timed out waiting for Task A!" }
Write-Host "`n=== 6. Inspect Task A Run, Events, Usage & Git Diff ===" -ForegroundColor Cyan
$runA = (Invoke-ApiJson -Method GET -Url "$base/runs/$($finalTaskA.currentRunId)").Json.data
$eventsA = (Invoke-ApiJson -Method GET -Url "$base/runs/$($finalTaskA.currentRunId)/events").Json.data
$diffA = (Invoke-ApiJson -Method GET -Url "$base/runs/$($finalTaskA.currentRunId)/diff").Json.data
Write-Host "Run #$($runA.id): status=$($runA.status), branch=$($runA.branchName), leaseOwner=$($runA.leaseOwner), leaseToken=$($runA.leaseToken), sessionId=$($runA.claudeSessionId)"
Write-Host "Structured events captured: $($eventsA.Count)"
Write-Host "Diff files: $($diffA.files.Count), +$($diffA.totalAdditions) / -$($diffA.totalDeletions)"
Write-Host "Summary: $($runA.summaryOutput)"
if ($diffA.diffContent.Length -gt 0) {
    $previewLen = [Math]::Min(600, $diffA.diffContent.Length)
    Write-Host "`n--- Git Diff Preview ---`n$($diffA.diffContent.Substring(0, $previewLen))"
}
