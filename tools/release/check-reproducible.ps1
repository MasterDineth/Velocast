param(
    [string]$VersionTag = ''
)

$ErrorActionPreference = 'Stop'

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = (Resolve-Path (Join-Path $ScriptDir '..\..')).Path
$TempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("velocast-repro-" + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force -Path $TempDir | Out-Null

$ExtraArgs = @()
if ($VersionTag) {
    $ExtraArgs += "-Pvelocast.versionTag=$VersionTag"
}

function Invoke-BuildPass {
    param([string]$Label)
    $outDir = Join-Path $TempDir $Label
    New-Item -ItemType Directory -Force -Path $outDir | Out-Null

    $pathsToClean = @(
        (Join-Path $RepoRoot 'server-core\build\outputs\dex'),
        (Join-Path $RepoRoot 'server-core\build\tmp\assembleDexJar'),
        (Join-Path $RepoRoot 'app-viewer\build\outputs\apk\release'),
        (Join-Path $RepoRoot 'app-host\build\outputs\apk\release')
    )
    foreach ($p in $pathsToClean) {
        if (Test-Path $p) {
            Remove-Item -Recurse -Force $p
        }
    }

    Push-Location $RepoRoot
    try {
        & (Join-Path $RepoRoot 'gradlew.bat') `
            ':server-core:assembleDexJar' `
            ':app-viewer:assembleRelease' `
            ':app-host:assembleRelease' `
            '--rerun-tasks' '--no-build-cache' '--console=plain' @ExtraArgs
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle build failed during $Label (exit $LASTEXITCODE)"
        }
    } finally {
        Pop-Location
    }

    Copy-Item (Join-Path $RepoRoot 'server-core\build\outputs\dex\velocast-server.jar') (Join-Path $outDir 'velocast-server.jar')
    $viewerApk = Get-ChildItem (Join-Path $RepoRoot 'app-viewer\build\outputs\apk\release') -Filter '*.apk' | Select-Object -First 1
    $hostApk = Get-ChildItem (Join-Path $RepoRoot 'app-host\build\outputs\apk\release') -Filter '*.apk' | Select-Object -First 1
    Copy-Item $viewerApk.FullName (Join-Path $outDir $viewerApk.Name)
    Copy-Item $hostApk.FullName (Join-Path $outDir $hostApk.Name)
}

$signingEnvVars = @(
    'VELOCAST_KEYSTORE_PATH',
    'VELOCAST_KEYSTORE_PASSWORD',
    'VELOCAST_KEY_ALIAS',
    'VELOCAST_KEY_PASSWORD'
)
$savedSigningEnv = @{}
foreach ($varName in $signingEnvVars) {
    $savedSigningEnv[$varName] = [Environment]::GetEnvironmentVariable($varName, 'Process')
    [Environment]::SetEnvironmentVariable($varName, $null, 'Process')
}

try {
    Write-Host "==> Reproducible build pass 1..."
    Invoke-BuildPass -Label 'build1'
    Write-Host "==> Reproducible build pass 2..."
    Invoke-BuildPass -Label 'build2'

    $mismatch = $false
    foreach ($f in Get-ChildItem (Join-Path $TempDir 'build1')) {
        $h1 = (Get-FileHash -Algorithm SHA256 $f.FullName).Hash.ToLowerInvariant()
        $h2 = (Get-FileHash -Algorithm SHA256 (Join-Path (Join-Path $TempDir 'build2') $f.Name)).Hash.ToLowerInvariant()
        Write-Host "  $($f.Name):"
        Write-Host "    pass1: $h1"
        Write-Host "    pass2: $h2"
        if ($h1 -ne $h2) {
            Write-Host "    MISMATCH!" -ForegroundColor Red
            $mismatch = $true
        } else {
            Write-Host "    MATCH" -ForegroundColor Green
        }
    }
    if ($mismatch) {
        throw 'Reproducible build check failed: one or more artefacts differed.'
    }
    Write-Host "==> All checked release artefacts are bit-for-bit reproducible."
} finally {
    foreach ($varName in $signingEnvVars) {
        [Environment]::SetEnvironmentVariable($varName, $savedSigningEnv[$varName], 'Process')
    }
    if (Test-Path $TempDir) {
        Remove-Item -Recurse -Force $TempDir
    }
}
