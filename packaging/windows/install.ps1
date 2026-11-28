# Installs TAS II for the current user on Windows from the latest release.
& {
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue'
    $repo = 'TeamAssessmentSoftware/TAS-II'
    $base = if ($env:TAS_II_BASE_URL) { $env:TAS_II_BASE_URL } else { "https://github.com/$repo/releases/latest/download" }

    if (-not [Environment]::Is64BitOperatingSystem) {
        throw 'TAS II needs 64-bit Windows; Java 25 has no 32-bit builds.'
    }
    $sums = (Invoke-WebRequest -UseBasicParsing "$base/SHA256SUMS").Content
    if ($sums -is [byte[]]) { $sums = [Text.Encoding]::UTF8.GetString($sums) }
    $line = ($sums -split "`r?`n") | Where-Object { $_ -match '\stas-ii-.+-windows-x64\.zip$' } | Select-Object -First 1
    if (-not $line) {
        Write-Host 'The Windows build of TAS II is not published yet.'
        return
    }
    $hash, $name = $line -split '\s+', 2
    $name = $name.Trim()
    if (Get-Process -Name 'tas-ii' -ErrorAction SilentlyContinue) {
        throw 'Close TAS II first, then run the installer again.'
    }

    $zip = Join-Path $env:TEMP $name
    Write-Host "Downloading $name"
    Invoke-WebRequest -UseBasicParsing "$base/$name" -OutFile $zip
    if ((Get-FileHash $zip -Algorithm SHA256).Hash -ne $hash) {
        Remove-Item $zip
        throw 'The download does not match SHA256SUMS; nothing was installed.'
    }

    $dest = Join-Path $env:LOCALAPPDATA 'Programs\TAS II'
    if (Test-Path $dest) { Remove-Item $dest -Recurse -Force }
    Expand-Archive $zip -DestinationPath $dest
    Remove-Item $zip

    $exe = Join-Path $dest 'tas-ii\tas-ii.exe'
    $shell = New-Object -ComObject WScript.Shell
    $link = $shell.CreateShortcut((Join-Path ([Environment]::GetFolderPath('Programs')) 'TAS II.lnk'))
    $link.TargetPath = $exe
    $link.WorkingDirectory = Split-Path $exe
    $link.Save()
    Write-Host 'TAS II installed. Start it from the Start menu.'
}
