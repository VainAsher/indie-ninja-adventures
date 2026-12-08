$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$pyInstaller = Join-Path $repoRoot '.venv\Scripts\pyinstaller.exe'
if (-not (Test-Path -LiteralPath $pyInstaller -PathType Leaf)) {
    throw "PyInstaller was not found at $pyInstaller."
}

Push-Location (Join-Path $repoRoot 'build')
try {
    $dist = Join-Path $repoRoot 'dist'
    & $pyInstaller --noconfirm --distpath $dist --workpath (Join-Path $repoRoot 'build\pyinstaller') ninja_dash_launcher.spec
    if ($LASTEXITCODE -ne 0) {
        exit $LASTEXITCODE
    }
    $exe = Join-Path $dist 'ninja_dash_launcher.exe'
    $hash = (Get-FileHash -LiteralPath $exe -Algorithm SHA256).Hash.ToLowerInvariant()
    Set-Content -LiteralPath "$exe.sha256" -Value $hash -Encoding ASCII
    Write-Host "Launcher executable: $exe"
    Write-Host "SHA-256: $hash"
}
finally {
    Pop-Location
}
