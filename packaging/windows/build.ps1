# Builds the Windows zip into app\build\package from the jars, the native shim and the Mesa software renderer.
param(
    [string]$Mesa = 'C:\Tools\mesa\x64'
)
$ErrorActionPreference = 'Stop'

# Runs a native tool, passing on its output, and fails on a non-zero exit code rather than on stderr text.
function Invoke-Tool([string]$what, [scriptblock]$command) {
    $ErrorActionPreference = 'Continue'
    & $command 2>&1 | ForEach-Object { "$_" }
    if ($LASTEXITCODE -ne 0) { throw "$what failed with exit code $LASTEXITCODE" }
}

$root = (Resolve-Path "$PSScriptRoot\..\..").Path
$version = (Get-Content "$root\VERSION" -Raw).Trim()
$jars = "$root\app\build\install\app\lib"
$shim = "$root\native\build\out\sa_cesium.dll"
$work = "$root\app\build\windows"
$out = "$root\app\build\package"
$jdk = $env:JAVA_HOME
foreach ($need in @($jars, $shim, "$Mesa\opengl32.dll", "$Mesa\libgallium_wgl.dll", "$jdk\bin\jpackage.exe")) {
    if (-not (Test-Path $need)) { throw "missing $need" }
}

if (Test-Path $work) { Remove-Item $work -Recurse -Force }
New-Item -ItemType Directory -Force "$work\input", $out | Out-Null
Copy-Item "$jars\*.jar" "$work\input"
Copy-Item $shim "$work\input"
# Plugins that ship with TAS II, which the runtime must also serve.
New-Item -ItemType Directory -Force "$work\input\plugins" | Out-Null
if (Test-Path "$jars\plugins") { Copy-Item "$jars\plugins\*.jar" "$work\input\plugins" }

# The runtime holds only the modules the jars use, plus extra charsets for CoT from other systems.
$modules = Invoke-Tool 'jdeps' { & "$jdk\bin\jdeps" --ignore-missing-deps --print-module-deps --multi-release 25 (Get-ChildItem "$work\input\*.jar", "$work\input\plugins\*.jar").FullName }
$modules = ($modules | Select-Object -Last 1).Trim()
Invoke-Tool 'jlink' { & "$jdk\bin\jlink" --add-modules "$modules,jdk.charsets" --strip-debug --no-man-pages `
    --no-header-files --compress zip-6 --output "$work\runtime" }

Invoke-Tool 'jpackage' { & "$jdk\bin\jpackage" --type app-image --dest "$work\image" --name tas-ii --app-version $version `
    --vendor 'Team Assessment Software' --runtime-image "$work\runtime" --input "$work\input" `
    --main-jar "app-$version.jar" --main-class sa.app.Main --icon "$PSScriptRoot\tas-ii.ico" `
    --java-options '--enable-native-access=ALL-UNNAMED' --java-options '--sun-misc-unsafe-memory-access=allow' `
    --java-options '-Dsa.native.dir=$APPDIR' }

$image = "$work\image\tas-ii"
New-Item -ItemType Directory -Force "$image\app\mesa" | Out-Null
Copy-Item "$Mesa\opengl32.dll", "$Mesa\libgallium_wgl.dll" "$image\app\mesa"
Copy-Item "$root\LICENSE", "$root\LEGAL.md", "$PSScriptRoot\install.ps1" $image

$zip = "$out\tas-ii-$version-windows-x64.zip"
if (Test-Path $zip) { Remove-Item $zip }
Compress-Archive -Path $image -DestinationPath $zip
Get-FileHash $zip -Algorithm SHA256 | Format-List
