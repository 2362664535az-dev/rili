$ErrorActionPreference = "Stop"
$apiBase = "http://127.0.0.1:5176/api/v1"

function Invoke-Api {
    param([string]$Method, [string]$Url, [object]$Body = $null, [string]$Token = "")
    $args = @("-s", "-w", "`n%{http_code}", "-X", $Method, "-H", "Content-Type: application/json")
    if ($Token) { $args += @("-H", "Authorization: Bearer $Token") }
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

$tok = (Invoke-Api -Method POST -Url "$apiBase/auth/login" -Body @{ username = "alice"; password = "123456" }).Json.data.token

# Schedule all 4 tasks in the EXACT same hour slot (visible side-by-side on the Timetable!)
$slotStart = (Get-Date).ToString("yyyy-MM-ddTHH:00:00")
$slotEnd = (Get-Date).AddHours(1).ToString("yyyy-MM-ddTHH:00:00")

$specs = @(
    @{
        title = "并发测试A：余弦相似度模块"
        prompt = "新增 src/similarity.py 实现纯 Python 函数 cosine_similarity(a, b)（校验长度一致且非零向量），新增 tests/test_similarity.py 写 3 个单元测试并运行验证通过，保持极其简洁。"
    },
    @{
        title = "并发测试B：Softmax 激活函数"
        prompt = "新增 src/activations.py 实现数值稳定的纯 Python 函数 softmax(values)（空列表抛 ValueError），新增 tests/test_activations.py 写 3 个单元测试并运行验证通过，保持极其简洁。"
    },
    @{
        title = "并发测试C：生成模块说明文档"
        prompt = "查看当前仓库已有源码，新增 docs/MODULE_GUIDE.md 用简洁中文列出各模块功能与使用示例，无需修改现有代码文件。"
    },
    @{
        title = "并发测试D：均值绝对误差 MAE"
        prompt = "新增 src/errors.py 实现纯 Python 函数 mae(y_true, y_pred)（校验非空且等长），新增 tests/test_errors.py 写 3 个单元测试并运行验证通过，保持极其简洁。"
    }
)

Write-Host "=== 1. Creating 4 Overlapping Real-AI Tasks on Lab-Metrics-Demo (maxConcurrentRuns=3) ===" -ForegroundColor Cyan
$taskIds = @()
foreach ($s in $specs) {
    $t = (Invoke-Api -Method POST -Url "$apiBase/projects/1/tasks" -Token $tok -Body @{
        title = $s.title
        prompt = $s.prompt
        scheduleType = "ONCE"
        scheduledAt = $slotStart
        endAt = $slotEnd
        dependsOnTaskIds = @()
        maxBudgetTokens = 300000
    }).Json.data
    $taskIds += $t.id
    Write-Host "  Created Task #$($t.id): $($t.title)"
}

Write-Host "`n=== 2. Triggering All 4 Simultaneously (Testing Dual-Worker Sharding + Redis Lua Concurrency Cap=3) ===" -ForegroundColor Cyan
$t0 = Get-Date
foreach ($id in $taskIds) {
    $r = (Invoke-Api -Method POST -Url "$apiBase/tasks/$id/trigger-now" -Token $tok).Json.data
    Write-Host "  Triggered Task #$id -> Run #$($r.id) (status=$($r.status))"
}

$maxConcurrentObserved = 0
$sawQueueWait = $false
$workersSeen = @{}

for ($tick = 0; $tick -lt 70; $tick++) {
    Start-Sleep -Seconds 3
    $elapsed = [int]((Get-Date) - $t0).TotalSeconds
    $runs = (Invoke-Api -Method GET -Url "$apiBase/projects/1/runs?limit=20" -Token $tok).Json.data | Where-Object { $taskIds -contains $_.taskId }
    $running = @($runs | Where-Object { $_.status -eq "RUNNING" })
    $ready = @($runs | Where-Object { $_.status -eq "READY" })
    $done = @($runs | Where-Object { $_.status -in @("WAITING_APPROVAL", "SUCCEEDED") })
    $failed = @($runs | Where-Object { $_.status -in @("FAILED", "CANCELLED") })

    if ($running.Count -gt $maxConcurrentObserved) { $maxConcurrentObserved = $running.Count }
    if ($running.Count -eq 3 -and $ready.Count -ge 1) { $sawQueueWait = $true }
    foreach ($r in $runs) {
        if ($r.leaseOwner) { $workersSeen[$r.leaseOwner] = $true }
    }

    $summary = ($runs | Sort-Object taskId | ForEach-Object {
        $w = if ($_.leaseOwner) { ($_.leaseOwner -split "@")[0] } else { "queued" }
        "T$($_.taskId):$($_.status)($w)"
    }) -join " | "
    Write-Host "[${elapsed}s] RUN=$($running.Count) READY=$($ready.Count) DONE=$($done.Count) FAIL=$($failed.Count) :: $summary"

    if (($done.Count + $failed.Count) -eq $taskIds.Count) {
        break
    }
}

$totalSec = [Math]::Round(((Get-Date) - $t0).TotalSeconds, 2)
Write-Host "`n=== 3. Real Concurrency Test Summary ===" -ForegroundColor Green
Write-Host "Total wall-clock time for 4 real DeepSeek+Claude tasks: ${totalSec}s"
Write-Host "Peak simultaneous RUNNING tasks observed: $maxConcurrentObserved (Project limit = 3)"
Write-Host "Redis Lua concurrency cap (3 running + 1 queued) observed: $sawQueueWait"
Write-Host "Distinct Coding Workers utilized: $($workersSeen.Keys.Count) -> $($workersSeen.Keys -join ', ')"

Write-Host "`n--- Per-Run Timing Overlap & Branch Isolation ---"
& "D:\mysql-9.5.0-winx64\bin\mysql.exe" -u root -e "SELECT id AS run_id, task_id, status, lease_token, SUBSTRING_INDEX(lease_owner,'@',1) AS worker, branch_name, TIME(started_at) AS start_t, TIME(finished_at) AS end_t FROM agentflow.af_run WHERE task_id IN ($($taskIds -join ',')) ORDER BY id ASC;"
