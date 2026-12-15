#requires -Version 7.5
[CmdletBinding()]
param(
    [ValidateSet('projects', 'tasks')]
    [string[]]$Service = @('projects', 'tasks'),
    [ValidatePattern('^[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,127}$')]
    [string]$Tag = 'local',
    [ValidateNotNullOrEmpty()]
    [string]$JavaImage = 'eclipse-temurin:17-jre-jammy',
    [switch]$Offline
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$root = Split-Path -Parent $PSScriptRoot
$docker = (Get-Command docker -CommandType Application | Select-Object -First 1).Source
$dockerOs = & $docker info --format '{{.OSType}}'
if ($LASTEXITCODE -ne 0 -or $dockerOs -ne 'linux') {
    throw 'Se requiere un motor Docker en modo de contenedores Linux.'
}

$wrapper = Join-Path $root ($IsWindows ? 'gradlew.bat' : 'gradlew')
$recipe = Join-Path $root 'backend/Dockerfile'
$gradleFlags = @('--no-daemon')
$dockerFlags = @()
if ($Offline) {
    $gradleFlags += '--offline'
    $dockerFlags += @('--pull=false', '--network=none')
    & $docker image inspect --format '{{.Os}}/{{.Architecture}}' $JavaImage | ForEach-Object {
        if ($_ -ne 'linux/amd64') { throw 'La imagen base local debe ser linux/amd64.' }
    }
    if ($LASTEXITCODE -ne 0) { throw 'La imagen base debe estar disponible localmente para usar -Offline.' }
}

foreach ($name in ($Service | Select-Object -Unique)) {
    $source = Join-Path $root "backend/$name"
    & $wrapper -p $source @gradleFlags bootJar
    if ($LASTEXITCODE -ne 0) { throw "Falló bootJar para $name." }

    # El contexto solo contiene el JAR de este servicio y la receta Docker.
    $context = (New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) "deepsource-$([guid]::NewGuid())")).FullName
    try {
        Copy-Item -LiteralPath (Join-Path $source "build/libs/$name.jar") -Destination (Join-Path $context 'application.jar')
        Copy-Item -LiteralPath $recipe -Destination (Join-Path $context 'Dockerfile')
        & $docker build --platform linux/amd64 @dockerFlags --build-arg "JAVA_IMAGE=$JavaImage" --tag "deepsource-${name}:$Tag" $context
        if ($LASTEXITCODE -ne 0) { throw "Falló la imagen de $name." }
    } finally {
        Remove-Item -LiteralPath (Join-Path $context 'application.jar'), (Join-Path $context 'Dockerfile') -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath $context
    }
}
