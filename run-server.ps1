# Starts the LAN Chat server dashboard. Compiles first if needed.
Set-Location $PSScriptRoot
if (-not (Test-Path "out\server\ServerGUI.class")) {
    & "$PSScriptRoot\compile.ps1"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
java -cp out server.ServerGUI
