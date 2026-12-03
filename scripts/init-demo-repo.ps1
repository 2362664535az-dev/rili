param(
    [string]$RepoPath = "D:\rilixiangmu01\demo-lab-repo"
)

New-Item -ItemType Directory -Force -Path $RepoPath, "$RepoPath\src", "$RepoPath\tests" | Out-Null

if (-not (Test-Path "$RepoPath\.git")) {
    git -C $RepoPath init -b main
    git -C $RepoPath config user.name "Lab Admin"
    git -C $RepoPath config user.email "admin@lab.local"
}

[System.IO.File]::WriteAllText("$RepoPath\.gitignore", @"
__pycache__/
*.py[cod]
.pytest_cache/
"@, [System.Text.UTF8Encoding]::new($false))

[System.IO.File]::WriteAllText("$RepoPath\README.md", @"
# Lab Demo Project

A lightweight Python research & utility project for testing AgentFlow concurrent Coding Agents.

## Run tests
``````bash
python3 -m unittest discover -s tests
``````
"@, [System.Text.UTF8Encoding]::new($false))

[System.IO.File]::WriteAllText("$RepoPath\src\metrics.py", @"
def moving_average(values, window):
    if window <= 0:
        raise ValueError("window must be positive")
    if len(values) < window:
        return []
    return [
        sum(values[i : i + window]) / window
        for i in range(len(values) - window + 1)
    ]
"@, [System.Text.UTF8Encoding]::new($false))

[System.IO.File]::WriteAllText("$RepoPath\tests\test_metrics.py", @"
import unittest
from src.metrics import moving_average


class TestMetrics(unittest.TestCase):
    def test_moving_average(self):
        self.assertEqual(moving_average([1, 2, 3, 4], 2), [1.5, 2.5, 3.5])


if __name__ == "__main__":
    unittest.main()
"@, [System.Text.UTF8Encoding]::new($false))

git -C $RepoPath add .
$status = git -C $RepoPath status --porcelain
if ($status) {
    git -C $RepoPath commit -m "chore: initial lab demo repo"
}
Write-Host "[AgentFlow] Demo lab repo ready at $RepoPath" -ForegroundColor Green
