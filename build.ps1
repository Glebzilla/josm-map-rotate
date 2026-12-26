param(
    [string]$JosmJar = $env:JOSM_JAR
)

$ErrorActionPreference = 'Stop'
if (-not $JosmJar) {
    $candidates = @(
        (Join-Path $env:USERPROFILE 'Downloads\josm-latest.jar'),
        (Join-Path $PSScriptRoot 'josm-latest.jar')
    )
    $JosmJar = $candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
}
if (-not $JosmJar -or -not (Test-Path $JosmJar)) {
    throw 'josm-latest.jar not found. Pass -JosmJar "C:\path\to\josm-latest.jar" or set JOSM_JAR.'
}

$root = $PSScriptRoot
$classes = Join-Path $root 'build\classes'
if (Test-Path $classes) {
    Remove-Item -Recurse -Force $classes
}
New-Item -ItemType Directory -Force $classes | Out-Null

$files = Get-ChildItem (Join-Path $root 'src') -Recurse -Filter *.java
javac --release 17 -encoding UTF-8 -cp $JosmJar -d $classes $files.FullName
if ($LASTEXITCODE -ne 0) {
    throw 'javac failed'
}

$resources = Join-Path $root 'resources'
if (Test-Path $resources) {
    Copy-Item -Recurse -Force (Join-Path $resources '*') $classes
}

$jar = Join-Path $root 'map-rotate.jar'
if (Test-Path $jar) {
    Remove-Item -Force $jar
}
jar cfm $jar (Join-Path $root 'manifest.txt') -C $classes .
if ($LASTEXITCODE -ne 0) {
    throw 'jar failed'
}
Write-Host "Built: $jar"
