$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
New-Item -ItemType Directory -Force target/local-test | Out-Null
$files = Get-ChildItem -Recurse src -Filter *.java | ForEach-Object FullName
javac -encoding UTF-8 -d target/local-test $files
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
java -cp target/local-test ffn.UnitTest
exit $LASTEXITCODE
