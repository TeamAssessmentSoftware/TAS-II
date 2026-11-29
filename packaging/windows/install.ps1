# Installs or removes TAS II for the current user on Windows.
& {
    param([string]$Action = 'install')
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue'
    $repo = 'TeamAssessmentSoftware/TAS-II'
    $base = if ($env:TAS_II_BASE_URL) { $env:TAS_II_BASE_URL } else { "https://github.com/$repo/releases/latest/download" }
    $dest = Join-Path $env:LOCALAPPDATA 'Programs\TAS II'
    $link = Join-Path ([Environment]::GetFolderPath('Programs')) 'TAS II.lnk'
    $entry = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\TAS II'

    if (Get-Process -Name 'tas-ii' -ErrorAction SilentlyContinue) {
        throw 'Close TAS II first, then run this again.'
    }
    if ($Action -eq 'remove') {
        foreach ($path in $dest, $link, $entry) {
            if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path -Recurse -Force }
        }
        Write-Host 'TAS II removed. Its settings and map cache stay in your profile.'
        return
    }
    if ($Action -ne 'install') { throw "Unknown action $Action; use install or remove." }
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

    $zip = Join-Path $env:TEMP $name
    Write-Host "Downloading $name"
    Invoke-WebRequest -UseBasicParsing "$base/$name" -OutFile $zip
    if ((Get-FileHash $zip -Algorithm SHA256).Hash -ne $hash) {
        Remove-Item $zip
        throw 'The download does not match SHA256SUMS; nothing was installed.'
    }

    if (Test-Path $dest) { Remove-Item $dest -Recurse -Force }
    Expand-Archive $zip -DestinationPath $dest
    Remove-Item $zip

    $app = Join-Path $dest 'tas-ii'
    $exe = Join-Path $app 'tas-ii.exe'
    $shortcut = (New-Object -ComObject WScript.Shell).CreateShortcut($link)
    $shortcut.TargetPath = $exe
    $shortcut.WorkingDirectory = $app
    $shortcut.Save()

    # Lists TAS II in Settings, Apps, where Uninstall runs this script's remove action.
    $version = if ($name -match '^tas-ii-(.+)-windows-x64\.zip$') { $Matches[1] } else { '' }
    New-Item -Path $entry -Force | Out-Null
    $values = [ordered]@{
        DisplayName = 'TAS II'
        DisplayVersion = $version
        Publisher = 'Team Assessment Software'
        DisplayIcon = $exe
        InstallLocation = $dest
        UninstallString = "powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$app\install.ps1`" remove"
    }
    foreach ($k in $values.Keys) { New-ItemProperty -Path $entry -Name $k -Value $values[$k] -PropertyType String -Force | Out-Null }
    foreach ($k in 'NoModify', 'NoRepair') { New-ItemProperty -Path $entry -Name $k -Value 1 -PropertyType DWord -Force | Out-Null }
    Write-Host 'TAS II installed. Start it from the Start menu.'
} @args
