$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$gradleArgs = $args

Push-Location (Join-Path $repoRoot 'java')
try {
    # The checked-in batch wrapper can mask Gradle's exit code at endlocal.
    $buildFailed = & {
        $ErrorActionPreference = 'Continue'
        $failed = $false
        & .\gradlew.bat --offline buildAll --console=plain @gradleArgs 2>&1 | ForEach-Object {
            $line = [string]$_
            Write-Host $line
            if ($line -match '^(BUILD FAILED|FAILURE: Build failed|Exception in thread "main")') {
                $failed = $true
            }
        }
        $failed -or $LASTEXITCODE -ne 0
    }
    if ($buildFailed) {
        exit 1
    }
}
finally {
    Pop-Location
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
try {
    $expected = (Get-Content -LiteralPath (Join-Path $repoRoot 'version.json') -Raw | ConvertFrom-Json).version
    if (-not $expected) {
        throw 'version.json is missing its version.'
    }
    $mismatch = $false
    foreach ($name in 'ninja-client-all.jar', 'ninja-server-all.jar') {
        $file = Get-Item -LiteralPath (Join-Path $repoRoot $name)
        $jar = [IO.Compression.ZipFile]::OpenRead($file.FullName)
        $version = $null
        try {
            $entry = $jar.GetEntry('META-INF/MANIFEST.MF')
            if ($entry) {
                $reader = [IO.StreamReader]::new($entry.Open())
                try {
                    $mainSection = (($reader.ReadToEnd() -replace '\r\n', "`n") -split "`n`n", 2)[0]
                    $mainSection = $mainSection -replace "`n ", ''
                    if ($mainSection -match '(?m)^Implementation-Version: (.+)$') {
                        $version = $Matches[1].Trim()
                    }
                }
                finally {
                    $reader.Dispose()
                }
            }
        }
        finally {
            $jar.Dispose()
        }
        $hash = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
        $displayVersion = if ($version) { $version } else { '(missing)' }
        Write-Host "$name | version $displayVersion | $($file.Length) bytes | mtime $($file.LastWriteTimeUtc.ToString('o')) | SHA-256 $hash"
        if ($version -cne $expected) {
            [Console]::Error.WriteLine("$name has version $displayVersion, expected $expected.")
            $mismatch = $true
        }
    }
    if ($mismatch) {
        exit 1
    }
}
catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
}
