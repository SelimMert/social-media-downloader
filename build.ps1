$ErrorActionPreference = "Stop"
$msbuild = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319\MSBuild.exe"
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path

& $msbuild "$dir\MedyaIndirici.csproj" /p:Configuration=Release /t:Rebuild /v:minimal /nologo

if ($LASTEXITCODE -eq 0) {
    Write-Host "Build succeeded: $dir\MedyaIndirici.exe"
} else {
    exit $LASTEXITCODE
}
