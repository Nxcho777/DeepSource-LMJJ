param(
    [ValidateRange(1024,65535)][int]$ProjectsPort = 18081,
    [ValidateRange(1024,65535)][int]$TasksPort = 18082
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$evidence = Join-Path $root ('build/firestore-persistence-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $evidence | Out-Null
if ($ProjectsPort -eq $TasksPort -or (Get-NetTCPConnection -LocalPort $ProjectsPort,$TasksPort -State Listen -ErrorAction SilentlyContinue)) {
    throw 'Selecciona dos puertos locales libres.'
}
$env:FIRESTORE_EMULATOR_HOST = '127.0.0.1:8080'
$env:FIREBASE_AUTH_EMULATOR_HOST = '127.0.0.1:9099'
$env:FIREBASE_PROJECT_ID = 'demo-deepsource'
$env:DS_TEST_PROJECTS_PORT = "$ProjectsPort"
$env:DS_TEST_TASKS_PORT = "$TasksPort"
$env:DS_TEST_EVIDENCE_DIR = $evidence
$java = (Get-Command java.exe).Source
$services = @()

function Start-ServiceJar([string]$Name, [int]$Port, [string]$Run) {
    $jar = Join-Path $root "backend/$Name/build/libs/$Name.jar"
    if (!(Test-Path -LiteralPath $jar)) { throw "Primero compila $jar" }
    $env:PORT = "$Port"
    Start-Process -FilePath $java -ArgumentList '-jar', ('"' + $jar + '"') -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $evidence "$Name-$Run.log") `
        -RedirectStandardError (Join-Path $evidence "$Name-$Run.err")
}

function Wait-AuthRequired([int]$Port, [string]$Resource) {
    for ($attempt = 0; $attempt -lt 50; $attempt++) {
        try {
            $response = Invoke-WebRequest "http://127.0.0.1:$Port/api/v1/$Resource" -TimeoutSec 2 -SkipHttpErrorCheck
            if ($response.StatusCode -eq 401) { return }
        } catch {}
        Start-Sleep -Seconds 2
    }
    throw "El servicio de $Resource no respondió con 401."
}

Push-Location $root
try {
    foreach ($run in @('first', 'restart')) {
        $services = @()
        $services += Start-ServiceJar 'projects' $ProjectsPort $run
        $services += Start-ServiceJar 'tasks' $TasksPort $run
        Wait-AuthRequired $ProjectsPort 'projects'
        Wait-AuthRequired $TasksPort 'tasks'
        $arguments = @('scripts/Test-FirestoreIntegration.mjs')
        if ($run -eq 'restart') { $arguments += '--verify-restart' }
        & node @arguments | Tee-Object -FilePath (Join-Path $evidence "$run.result.txt")
        if ($LASTEXITCODE -ne 0) { throw "Falló la verificación $run." }
        foreach ($service in $services) { Stop-Process -InputObject $service; $service.WaitForExit() }
    }
    Write-Host "Evidencia: $evidence"
} finally {
    foreach ($service in $services) { if (!$service.HasExited) { Stop-Process -InputObject $service } }
    Pop-Location
}
