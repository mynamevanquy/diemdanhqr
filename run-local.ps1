$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) { throw 'Cần cài Maven 3.9 và Java 21 trước khi chạy.' }
& mvn -B -ntp spring-boot:run '-Dspring-boot.run.profiles=local'
exit $LASTEXITCODE
