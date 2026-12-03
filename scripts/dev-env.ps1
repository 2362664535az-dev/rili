# Activate JDK 17 LTS for AgentFlow & Disjob development in current PowerShell session
$jdk17 = Get-ChildItem "C:\Program Files\Eclipse Adoptium" -Directory -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -like "jdk-17*" } |
    Sort-Object Name -Descending |
    Select-Object -First 1 -ExpandProperty FullName

if (-not $jdk17) {
    Write-Error "JDK 17 not found under C:\Program Files\Eclipse Adoptium"
    exit 1
}

$env:JAVA_HOME = $jdk17
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
Write-Host "[AgentFlow] JAVA_HOME set to $env:JAVA_HOME" -ForegroundColor Green
java -version
