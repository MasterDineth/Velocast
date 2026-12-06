param(
    [Parameter(Mandatory = $true)]
    [string]$HostSerial,
    [Parameter(Mandatory = $true)]
    [string]$ViewerSerial,
    [int]$DurationSec = 60,
    [ValidateSet('standard', 'custom')]
    [string]$Matrix = 'standard',
    [string]$CellsSpec = '',
    [int]$Port = 27183,
    [string]$HostIp = '',
    [string]$OutputPrefix = '',
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = (Resolve-Path (Join-Path $ScriptDir '..\..')).Path
$ResultsDir = Join-Path $ScriptDir 'results'
$RawDir = Join-Path $ResultsDir 'raw'
New-Item -ItemType Directory -Force -Path $ResultsDir | Out-Null
New-Item -ItemType Directory -Force -Path $RawDir | Out-Null

$LocalJar = Join-Path $RepoRoot 'server-core\build\outputs\dex\velocast-server.jar'
$RemoteJar = '/data/local/tmp/velocast-server.jar'
$RemoteServerLog = '/data/local/tmp/velocast-bench-server.log'

function Invoke-Adb {
    param([string]$Serial, [string[]]$Args)
    $out = & adb -s $Serial @Args
    if ($LASTEXITCODE -ne 0) {
        throw "adb -s $Serial $($Args -join ' ') failed with exit $LASTEXITCODE"
    }
    return $out
}

function Start-AdbStdin {
    param([string]$Serial, [string]$ShellCmd, [string]$StdinText, [switch]$Background)
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = 'adb'
    $psi.Arguments = "-s $Serial shell `"$ShellCmd`""
    $psi.UseShellExecute = $false
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true
    $proc = New-Object System.Diagnostics.Process
    $proc.StartInfo = $psi
    [void]$proc.Start()
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $bytes = $utf8NoBom.GetBytes($StdinText)
    $proc.StandardInput.BaseStream.Write($bytes, 0, $bytes.Length)
    $proc.StandardInput.Flush()
    $proc.StandardInput.Close()
    if (-not $Background) {
        $proc.WaitForExit()
        if ($proc.ExitCode -ne 0) {
            $err = $proc.StandardError.ReadToEnd()
            throw "adb stdin command failed ($($proc.ExitCode)): $err"
        }
    }
    return $proc
}

function New-SecretHex {
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return ($bytes | ForEach-Object { $_.ToString('x2') }) -join ''
}

function Resolve-DeviceIp {
    param([string]$Serial)
    $route = (Invoke-Adb $Serial @('shell', 'ip', 'route', 'get', '1.1.1.1')) -join ' '
    if ($route -match 'src\s+([0-9]+\.[0-9]+\.[0-9]+\.[0-9]+)') {
        return $Matches[1]
    }
    $wlan = (Invoke-Adb $Serial @('shell', 'ip', '-o', '-4', 'addr', 'show', 'wlan0')) -join ' '
    if ($wlan -match 'inet\s+([0-9]+\.[0-9]+\.[0-9]+\.[0-9]+)') {
        return $Matches[1]
    }
    throw "Could not determine Wi-Fi IPv4 address for $Serial; pass -HostIp explicitly."
}

function Get-DefaultStandardCells {
    param([int]$Sec)
    return @(
        "CBR:8000000:1.0:60:H264:$Sec",
        "VBR:8000000:1.0:60:H264:$Sec",
        "CBR:4000000:1.0:60:H264:$Sec",
        "CBR:12000000:1.0:60:H264:$Sec",
        "CBR:16000000:1.0:60:H264:$Sec",
        "CBR:8000000:0.75:60:H264:$Sec",
        "CBR:6000000:0.75:30:H264:$Sec",
        "CBR:4000000:0.5:30:H264:$Sec",
        "CBR:8000000:1.0:60:H265:$Sec",
        "CBR:6000000:1.0:60:H265:$Sec"
    )
}

function Stop-RemoteServer {
    & adb -s $HostSerial shell "pkill -f 'com.mastersoft.velocast.server.Main' >/dev/null 2>&1 || true" *> $null
    & adb -s $ViewerSerial shell "run-as com.mastersoft.velocast rm -f files/bench_secret.hex >/dev/null 2>&1 || true" *> $null
}

if (-not $SkipBuild) {
    Write-Host '==> Building server-core dex JAR and debug APKs...'
    Push-Location $RepoRoot
    try {
        & (Join-Path $RepoRoot 'gradlew.bat') ':server-core:assembleDexJar' ':app-viewer:assembleDebug' ':app-host:assembleDebug' '--console=plain'
        if ($LASTEXITCODE -ne 0) { throw "Gradle build failed with exit $LASTEXITCODE" }
    } finally {
        Pop-Location
    }
}

if (-not (Test-Path $LocalJar)) {
    throw "Server dex jar not found at $LocalJar"
}

if (-not $HostIp) {
    $HostIp = Resolve-DeviceIp $HostSerial
}
$hostModel = (((Invoke-Adb $HostSerial @('shell', 'getprop', 'ro.product.model')) -join '').Trim() -replace '[^A-Za-z0-9._-]+', '-').ToLower()
$viewerModel = (((Invoke-Adb $ViewerSerial @('shell', 'getprop', 'ro.product.model')) -join '').Trim() -replace '[^A-Za-z0-9._-]+', '-').ToLower()
if (-not $OutputPrefix) {
    $OutputPrefix = "$hostModel-to-$viewerModel"
}

$allCellSpecs = if ($Matrix -eq 'custom') {
    if (-not $CellsSpec) { throw 'Pass -CellsSpec when using -Matrix custom' }
    $CellsSpec.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_ }
} else {
    Get-DefaultStandardCells -Sec $DurationSec
}

$groups = [ordered]@{}
foreach ($spec in $allCellSpecs) {
    $parts = $spec.Split(':')
    if ($parts.Count -lt 5) { throw "Invalid cell spec '$spec' (expected MODE:BITRATE:SCALE:FPS:CODEC[:SEC])" }
    $key = "$($parts[0].ToUpper()):$($parts[4].ToUpper())"
    if (-not $groups.Contains($key)) { $groups[$key] = New-Object System.Collections.Generic.List[string] }
    $groups[$key].Add($spec)
}

Write-Host "==> Host: $HostSerial ($hostModel @ $HostIp) -> Viewer: $ViewerSerial ($viewerModel)"
Write-Host "==> Pushing $LocalJar to $HostSerial..."
Invoke-Adb $HostSerial @('push', $LocalJar, $RemoteJar) | Out-Null

# Keep host awake and display test stimulus pattern if debug app-host is installed.
& adb -s $HostSerial shell 'input keyevent KEYCODE_WAKEUP' *> $null
& adb -s $HostSerial shell 'am start -W -S -n com.mastersoft.velocast.host/.debug.BenchmarkStimulusActivity' *> $null
& adb -s $ViewerSerial shell 'input keyevent KEYCODE_WAKEUP' *> $null

$mergedSummaryPath = Join-Path $ResultsDir "$OutputPrefix-summary.csv"
$mergedFramesPath = Join-Path $ResultsDir "$OutputPrefix-frames.csv"
$mergedGcPath = Join-Path $ResultsDir "$OutputPrefix-gc.json"
Remove-Item -Force -ErrorAction SilentlyContinue $mergedSummaryPath, $mergedFramesPath, $mergedGcPath

$groupIndex = 0
$allGc = @()

try {
    foreach ($key in $groups.Keys) {
        $groupIndex++
        $mode, $codec = $key.Split(':')
        $codecArg = $codec.ToLower()
        $groupSpecs = $groups[$key]
        $groupRunId = "bench-$OutputPrefix-g$groupIndex-$([DateTimeOffset]::UtcNow.ToUnixTimeSeconds())"
        $groupJoined = $groupSpecs -join ','
        Write-Host "==> Group ${groupIndex}/$($groups.Count): mode=$mode codec=$codec ($($groupSpecs.Count) cell(s))"

        Stop-RemoteServer
        $secretHex = New-SecretHex
        Start-AdbStdin -Serial $ViewerSerial -ShellCmd 'run-as com.mastersoft.velocast sh -c "cat > files/bench_secret.hex"' -StdinText "$secretHex`n" | Out-Null
        $serverCmd = "CLASSPATH=$RemoteJar app_process /system/bin com.mastersoft.velocast.server.Main --port $Port --bind 0.0.0.0 --secret-from-stdin --bitrate-mode $mode --codec $codecArg --abr off --log-level INFO > $RemoteServerLog 2>&1"
        $serverProc = Start-AdbStdin -Serial $HostSerial -ShellCmd $serverCmd -StdinText "$secretHex`n" -Background
        $secretHex = ''

        Start-Sleep -Seconds 2
        if ($serverProc.HasExited) {
            $srvLog = (& adb -s $HostSerial shell "cat $RemoteServerLog 2>/dev/null || true") -join "`n"
            throw "Server exited prematurely (code $($serverProc.ExitCode)):`n$srvLog"
        }

        $viewerExtDir = "/sdcard/Android/data/com.mastersoft.velocast/files/bench/$groupRunId"
        & adb -s $ViewerSerial shell "rm -rf '$viewerExtDir'" *> $null
        Invoke-Adb $ViewerSerial @(
            'shell', 'am', 'start', '-W', '-S',
            '-n', 'com.mastersoft.velocast/.debug.bench.BenchmarkActivity',
            '--ez', 'auto_start', 'true',
            '--es', 'host', $HostIp,
            '--ei', 'port', "$Port",
            '--es', 'run_id', $groupRunId,
            '--ei', 'duration_sec', "$DurationSec",
            '--es', 'cells_spec', $groupJoined
        ) | Out-Null

        $timeoutSec = ($groupSpecs.Count * ($DurationSec + 35)) + 90
        $deadline = [DateTime]::UtcNow.AddSeconds($timeoutSec)
        $doneJsonRaw = $null
        while ([DateTime]::UtcNow -lt $deadline) {
            Start-Sleep -Seconds 5
            $probe = & adb -s $ViewerSerial shell "cat '$viewerExtDir/done.json' 2>/dev/null" 2>$null
            if ($LASTEXITCODE -eq 0 -and ($probe -join '').Trim().StartsWith('{')) {
                $doneJsonRaw = ($probe -join "`n").Trim()
                break
            }
            if ($serverProc.HasExited) {
                $srvLog = (& adb -s $HostSerial shell "cat $RemoteServerLog 2>/dev/null || true") -join "`n"
                throw "Server exited during benchmark:`n$srvLog"
            }
        }
        if (-not $doneJsonRaw) {
            throw "Timed out waiting for $viewerExtDir/done.json after ${timeoutSec}s"
        }
        $doneObj = $doneJsonRaw | ConvertFrom-Json
        if ($doneObj.status -ne 'ok') {
            throw "Benchmark group $key failed: $($doneObj.reason)"
        }

        $groupRawDir = Join-Path $RawDir $groupRunId
        New-Item -ItemType Directory -Force -Path $groupRawDir | Out-Null
        Invoke-Adb $ViewerSerial @('pull', "$viewerExtDir/summary.csv", (Join-Path $groupRawDir 'summary.csv')) | Out-Null
        Invoke-Adb $ViewerSerial @('pull', "$viewerExtDir/frames.csv", (Join-Path $groupRawDir 'frames.csv')) | Out-Null
        & adb -s $ViewerSerial pull "$viewerExtDir/gc.json" (Join-Path $groupRawDir 'gc.json') *> $null

        $sumLines = Get-Content (Join-Path $groupRawDir 'summary.csv')
        if ($sumLines.Count -gt 0) {
            if (-not (Test-Path $mergedSummaryPath)) {
                $sumLines | Set-Content -Path $mergedSummaryPath -Encoding UTF8
            } else {
                $sumLines | Select-Object -Skip 1 | Add-Content -Path $mergedSummaryPath -Encoding UTF8
            }
        }
        $frmLines = Get-Content (Join-Path $groupRawDir 'frames.csv')
        if ($frmLines.Count -gt 0) {
            if (-not (Test-Path $mergedFramesPath)) {
                $frmLines | Set-Content -Path $mergedFramesPath -Encoding UTF8
            } else {
                $frmLines | Select-Object -Skip 1 | Add-Content -Path $mergedFramesPath -Encoding UTF8
            }
        }
        $gcFile = Join-Path $groupRawDir 'gc.json'
        if (Test-Path $gcFile) {
            $allGc += (Get-Content $gcFile -Raw | ConvertFrom-Json)
        }

        Stop-RemoteServer
        & adb -s $ViewerSerial shell "rm -rf '$viewerExtDir'" *> $null
    }
} finally {
    Stop-RemoteServer
}

$allGc | ConvertTo-Json -Depth 6 | Set-Content -Path $mergedGcPath -Encoding UTF8

Write-Host ''
Write-Host "==> Benchmark complete. Summary CSV: $mergedSummaryPath"
if (Test-Path $mergedSummaryPath) {
    Import-Csv $mergedSummaryPath | Format-Table -AutoSize id, bitrate_mode, codec, bitrate_mbps, scale, fps, achieved_fps, throughput_mbps, med_queue_us, med_decode_us, med_render_us, med_e2e_us, p95_e2e_us, drops, med_kf_ms, peak_temp_c, peak_thermal, alloc_b_per_frame
}
