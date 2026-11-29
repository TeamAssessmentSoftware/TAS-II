# Builds Cesium Native and the shim on Windows by running build.sh in Git Bash inside the MSVC x64 environment.
$ErrorActionPreference = 'Stop'

$vswhere = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
$vs = & $vswhere -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (-not $vs) { throw 'no Visual Studio with the x64 C++ tools' }
$vcvars = Join-Path $vs 'VC\Auxiliary\Build\vcvars64.bat'
$git = Get-Command git.exe -ErrorAction SilentlyContinue | Select-Object -First 1
$bash = @(
    (Join-Path $env:ProgramFiles 'Git\bin\bash.exe'),
    (Join-Path $env:LOCALAPPDATA 'Programs\Git\bin\bash.exe'),
    $(if ($git) { Join-Path ($git.Source -replace '\\(cmd|bin|mingw64\\bin)\\git\.exe$', '') 'bin\bash.exe' })
) | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
if (-not $bash) { throw 'no Git Bash; install Git for Windows' }

$script = (Join-Path $PSScriptRoot 'build.sh') -replace '\\', '/'
cmd /c "call `"$vcvars`" >nul && `"$bash`" -lc `"'$script'`" 2>&1"
if ($LASTEXITCODE -ne 0) { throw "native build failed ($LASTEXITCODE)" }
