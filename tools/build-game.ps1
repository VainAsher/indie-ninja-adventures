param([switch]$Offline)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$gradleArgs = @('buildAll', '--console=plain')
if ($Offline) {
    $gradleArgs += '--offline'
}
for ($i = 0; $i -lt $args.Count; $i++) {
    $argument = $args[$i]
    if ($argument -eq '--console' -or $argument -like '--console=*') {
        if ($argument -eq '--console') {
            $i++
            $consoleValue = $args[$i]
        }
        else {
            $consoleValue = $argument.Substring('--console='.Length)
        }
        if ($consoleValue -notin @('auto', 'plain', 'rich', 'verbose')) {
            [Console]::Error.WriteLine('--console requires auto, plain, rich, or verbose.')
            exit 1
        }
    }
    else {
        $gradleArgs += $argument
    }
}

$javaDir = Join-Path $repoRoot 'java'
$startInfo = [Diagnostics.ProcessStartInfo]::new()
$startInfo.FileName = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { 'java.exe' }
$startInfo.WorkingDirectory = $javaDir
$startInfo.UseShellExecute = $false
$startInfo.RedirectStandardOutput = $true
$startInfo.RedirectStandardError = $true
# Use the checked-in wrapper JAR directly so cmd cannot interpret caller arguments.
$wrapperArgs = @('-classpath', (Join-Path $javaDir 'gradle/wrapper/gradle-wrapper.jar'),
    'org.gradle.wrapper.GradleWrapperMain') + $gradleArgs
# Windows PowerShell lacks ProcessStartInfo.ArgumentList. Escape for Windows argv parsing.
$startInfo.Arguments = ($wrapperArgs | ForEach-Object {
    '"' + ($_ -replace '(\\+)$', '$1$1' -replace '(\\*)"', '$1$1\"') + '"'
}) -join ' '

$process = [Diagnostics.Process]::new()
$process.StartInfo = $startInfo
try {
    [void]$process.Start()
    $stdout = $process.StandardOutput.ReadToEndAsync()
    $stderr = $process.StandardError.ReadToEndAsync()
    $process.WaitForExit()
    $gradleExitCode = $process.ExitCode
    $output = $stdout.GetAwaiter().GetResult()
    $errors = $stderr.GetAwaiter().GetResult()
}
catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    exit 1
}
finally {
    $process.Dispose()
}
[Console]::Out.Write($output)
[Console]::Error.Write($errors)
if ($gradleExitCode -ne 0 -or ($output + $errors) -match '(?m)^\s*(BUILD FAILED|FAILURE: |USAGE: gradle|Multiple arguments were provided for command-line option|Exception in thread "main")') {
    exit 1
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
exit 0
