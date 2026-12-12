# Compiles all Java sources (src + tests) into .\out using javac. Requires JDK 17+.
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if (-not (Get-Command javac -ErrorAction SilentlyContinue)) {
    Write-Error "javac was not found. Install a JDK (17 or newer) and make sure it is on PATH."
    exit 1
}
$versionText = (& javac -version 2>&1 | Out-String)
if ($versionText -match 'javac\s+(\d+)') {
    if ([int]$Matches[1] -lt 17) {
        Write-Error "JDK 17 or newer is required (found: $($versionText.Trim()))."
        exit 1
    }
}

if (Test-Path out) { Remove-Item out -Recurse -Force }
New-Item -ItemType Directory -Force -Path out, data\history, data\logs | Out-Null

$files = Get-ChildItem -Recurse -Path src, tests -Filter *.java | ForEach-Object { $_.FullName }
Write-Host "Compiling $($files.Count) source files..."
javac -encoding UTF-8 -d out $files
if ($LASTEXITCODE -ne 0) {
    Write-Error "Compilation failed."
    exit $LASTEXITCODE
}
Write-Host "Done. Output is in .\out"
