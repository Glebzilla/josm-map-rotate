$ErrorActionPreference = 'Stop'

$jar = Join-Path $PSScriptRoot 'map-rotate.jar'
if (-not (Test-Path $jar)) {
    throw 'map-rotate.jar not found. Build it first: .\build.ps1'
}

$josm = Get-Process java,javaw -ErrorAction SilentlyContinue |
    Where-Object { $_.MainWindowTitle -match 'JOSM|OpenStreetMap' }
if ($josm) {
    throw 'JOSM is running. Close it, then run install.ps1 again.'
}

$plugins = Join-Path $env:APPDATA 'JOSM\plugins'
New-Item -ItemType Directory -Force $plugins | Out-Null
Copy-Item $jar (Join-Path $plugins 'map-rotate.jar') -Force
Write-Host "Installed jar: $(Join-Path $plugins 'map-rotate.jar')"

$prefs = Join-Path $env:APPDATA 'JOSM\preferences.xml'
if (Test-Path $prefs) {
    $text = [IO.File]::ReadAllText($prefs, [Text.Encoding]::UTF8)
    if (-not ($text.Contains("value='map-rotate'") -or $text.Contains('value="map-rotate"'))) {
        $backup = "$prefs.bak-$(Get-Date -Format yyyyMMdd-HHmmss)"
        Copy-Item $prefs $backup -Force
        $entry = "<entry value='map-rotate'/>"
        if ($text -match "<list key='plugins'\s*/>") {
            $text = $text -replace "<list key='plugins'\s*/>", "<list key='plugins'>`r`n    $entry`r`n  </list>"
        } elseif ($text.Contains("<list key='plugins'>")) {
            $text = $text.Replace("<list key='plugins'>", "<list key='plugins'>`r`n    $entry")
        } elseif ($text.Contains('<list key="plugins">')) {
            $text = $text.Replace('<list key="plugins">', "<list key=`"plugins`">`r`n    $entry")
        } else {
            Write-Warning "No plugins list found in preferences.xml. Enable 'map-rotate' manually in JOSM plugin settings."
            $backup = $null
        }
        if ($backup) {
            [IO.File]::WriteAllText($prefs, $text, (New-Object Text.UTF8Encoding($false)))
            Write-Host "Enabled plugin 'map-rotate' in preferences.xml (backup: $backup)"
        }
    } else {
        Write-Host "Plugin 'map-rotate' is already enabled in preferences.xml"
    }
} else {
    Write-Host 'preferences.xml not found; plugin jar copied. Enable map-rotate in JOSM plugin settings.'
}

Write-Host 'Done. Start JOSM and open View -> Rotate map...'