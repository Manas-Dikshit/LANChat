# Compiles and runs the automated test suite (headless, real sockets on this computer).
Set-Location $PSScriptRoot
& "$PSScriptRoot\compile.ps1"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
java -cp out tests.LanChatTests
exit $LASTEXITCODE
