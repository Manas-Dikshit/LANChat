# Starts a LAN Chat client. Run it several times to open several clients.
Set-Location $PSScriptRoot
if (-not (Test-Path "out\client\ChatGUI.class")) {
    & "$PSScriptRoot\compile.ps1"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
java -cp out client.ChatGUI
