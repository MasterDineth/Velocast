param(
    [string]$Host = "127.0.0.1",
    [int]$Port = 27183,
    [ValidateSet("all", "unauth", "malformed", "portscan")]
    [string]$Mode = "all",
    [int]$ScanStart = 27170,
    [int]$ScanEnd = 27200,
    [string]$Serial = $env:ADB_SERIAL,
    [switch]$RunGradle
)

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = Resolve-Path (Join-Path $ScriptDir "..\..")

if ($RunGradle) {
    Push-Location $RepoRoot
    try {
        & .\gradlew.bat :protocol:test :integration-tests:testDebugUnitTest --tests "*SecuritySuiteTest*" --console=plain
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    } finally {
        Pop-Location
    }
}

$pyArgs = @(
    (Join-Path $ScriptDir "security_probe.py"),
    "--host", $Host,
    "--port", $Port,
    "--mode", $Mode,
    "--scan-start", $ScanStart,
    "--scan-end", $ScanEnd
)
if ($Serial) {
    $pyArgs += @("--serial", $Serial)
}

python @pyArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
