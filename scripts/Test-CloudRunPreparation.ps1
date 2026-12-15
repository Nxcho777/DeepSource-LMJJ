#requires -Version 7.5
[CmdletBinding()]
param(
    [switch]$CheckImages,
    [ValidatePattern('^[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,127}$')]
    [string]$Tag = 'local'
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

function Assert-True($condition, [string]$message) {
    if (!$condition) { throw $message }
}

$hostingProject = 'project-88cc9b2f-c548-4b0d-b2b'
$firebaseProject = 'deepsource-eft'
$registry = "southamerica-west1-docker.pkg.dev/$hostingProject/backend"
$params = @{
    HostingProjectId = $hostingProject
    FirebaseProjectId = $firebaseProject
    FirebaseAppId = '1:123:android:abcdef'
    ProjectsImage = "$registry/deepsource-projects@sha256:$('a' * 64)"
    TasksImage = "$registry/deepsource-tasks@sha256:$('b' * 64)"
    OutputDirectory = Join-Path ([IO.Path]::GetTempPath()) "deepsource-plan-$([guid]::NewGuid())"
}
$prepare = Join-Path $PSScriptRoot 'Prepare-CloudRun.ps1'
try {
    & $prepare @params | Out-Null
    $iam = Get-Content -Raw -LiteralPath (Join-Path $params.OutputDirectory 'iam-plan.json') | ConvertFrom-Json -AsHashtable
    Assert-True ($iam.hostingProjectId -ceq $hostingProject -and $iam.firebaseProjectId -ceq $firebaseProject -and
        $iam.region -ceq 'southamerica-west1') 'Proyectos o región incorrectos.'
    Assert-True ($iam.identities.Count -eq 2) 'Se requieren dos identidades.'
    foreach ($name in 'projects', 'tasks') {
        $identity = $iam.identities | Where-Object service -eq "deepsource-$name"
        $service = Get-Content -Raw -LiteralPath (Join-Path $params.OutputDirectory "$name.service.yaml") | ConvertFrom-Json -AsHashtable
        $annotations = $service.metadata.annotations
        $revision = $service.spec.template
        $container = $revision.spec.containers[0]
        $expectedImage = $params["${name}Image"]
        Assert-True ($service.apiVersion -eq 'serving.knative.dev/v1' -and $service.kind -eq 'Service' -and
            $service.metadata.name -eq "deepsource-$name" -and $container.image -ceq $expectedImage) "Imagen o servicio incorrectos para $name."
        Assert-True ($annotations['run.googleapis.com/minScale'] -ceq '0' -and $annotations['run.googleapis.com/maxScale'] -ceq '1' -and
            $revision.metadata.annotations['autoscaling.knative.dev/maxScale'] -ceq '1' -and
            $revision.metadata.annotations['run.googleapis.com/cpu-throttling'] -ceq 'false') "Escalado o CPU en segundo plano incorrectos para $name."
        Assert-True ($annotations['run.googleapis.com/ingress'] -ceq 'all' -and
            $annotations['run.googleapis.com/invoker-iam-disabled'] -ceq 'true') "La entrada no permite que Spring autentique el token Firebase para $name."
        Assert-True ($container.ports[0].containerPort -eq 8080 -and $container.startupProbe.tcpSocket.port -eq 8080) "Puerto incorrecto para $name."
        Assert-True ($revision.spec.serviceAccountName -ceq "deepsource-run-$name@$hostingProject.iam.gserviceaccount.com" -and
            $revision.spec.serviceAccountName -ceq $identity.serviceAccount) "Identidad incorrecta para $name."
        $envByName = $container.env | Group-Object -Property name -AsHashTable -AsString
        Assert-True ($envByName.Count -eq 4 -and $envByName.FIREBASE_PROJECT_ID.value -ceq $firebaseProject -and
            $envByName.DS_APP_CHECK_MODE.value -ceq 'observe' -and $envByName.DS_APP_CHECK_APP_IDS.value -ceq $params.FirebaseAppId -and
            $envByName.DS_FCM_ENABLED.value -ceq 'true') "Entorno Firebase o FCM incorrecto para $name."
        $expectedAuth = @('firebaseauth.users.get')
        $expectedFirestore = @('datastore.databases.get', 'datastore.entities.get', 'datastore.entities.list', 'datastore.entities.create', 'datastore.entities.update')
        if ($name -eq 'projects') {
            $expectedAuth += 'firebaseauth.users.update'
            $expectedFirestore += 'datastore.entities.delete'
        }
        Assert-True ($identity.auth.scope -ceq "projects/$firebaseProject" -and $identity.firestore.scope -ceq $identity.auth.scope -and
            $identity.firestore.condition -ceq "resource.name == 'projects/$firebaseProject/databases/(default)'" -and
            !(Compare-Object $expectedAuth $identity.auth.includedPermissions) -and
            !(Compare-Object $expectedFirestore $identity.firestore.includedPermissions)) "Permisos IAM incorrectos para $name."
        Assert-True ($identity.fcm.roleId -ceq 'deepSourceRun_FcmSender' -and $identity.fcm.scope -ceq $identity.auth.scope -and
            $identity.fcm.includedPermissions.Count -eq 1 -and $identity.fcm.includedPermissions[0] -ceq 'cloudmessaging.messages.create') "Permisos FCM incorrectos para $name."
    }

    $invalidParams = $params.Clone()
    $invalidParams.TasksImage = "$registry/deepsource-tasks:latest"
    $rejected = $false
    try { & $prepare @invalidParams | Out-Null }
    catch { $rejected = $_.Exception.Message -like '*digest SHA-256*' }
    Assert-True $rejected 'Se aceptó una imagen mutable.'
    $invalidParams.TasksImage = $params.TasksImage.Replace($hostingProject, $firebaseProject)
    $rejected = $false
    try { & $prepare @invalidParams | Out-Null }
    catch { $rejected = $_.Exception.Message -like '*digest SHA-256*' }
    Assert-True $rejected 'Se aceptó una imagen en el proyecto Firebase.'
    $invalidParams = $params.Clone()
    $invalidParams.FirebaseProjectId = $hostingProject
    $rejected = $false
    try { & $prepare @invalidParams | Out-Null }
    catch { $rejected = $_.Exception.Message -like '*proyectos distintos*' }
    Assert-True $rejected 'Se aceptó un solo proyecto para ambos entornos.'
    Write-Output 'OK: separación de proyectos, dos manifiestos, escalado a cero, ADC, IAM mínimo y CPU para FCM.'
} finally {
    $output = $params.OutputDirectory
    foreach ($file in 'projects.service.yaml', 'tasks.service.yaml', 'iam-plan.json') {
        Remove-Item -LiteralPath (Join-Path $output $file) -ErrorAction SilentlyContinue
    }
    if (Test-Path -LiteralPath $output) { Remove-Item -LiteralPath $output }
}

if ($CheckImages) {
    $docker = (Get-Command docker -CommandType Application | Select-Object -First 1).Source
    $probe = @'
set -e
test "$(id -u)" = 10001
port_hex=$(printf '%04X' "$PORT")
awk -v port="$port_hex" '$4 == "0A" && ($2 == "00000000:"port || $2 == "00000000000000000000000000000000:"port) { found=1 } END { exit !found }' /proc/net/tcp /proc/net/tcp6
exec 3<>/dev/tcp/127.0.0.1/"$PORT"
printf 'GET /api/v1/%s HTTP/1.0\r\nConnection: close\r\n\r\n' "$1" >&3
response=$(cat <&3)
[[ "$response" == 'HTTP/1.1 401'* && "$response" == *"X-DeepSource-Service: $1"* ]]
'@ -replace "`r", ''

    foreach ($name in 'projects', 'tasks') {
        $image = "deepsource-${name}:$Tag"
        $containerId = & $docker run --detach --pull never --network none --cpus 1 --memory 1g `
            -e 'PORT=18080' -e 'FIREBASE_PROJECT_ID=demo-deepsource' `
            -e 'FIREBASE_AUTH_EMULATOR_HOST=127.0.0.1:9099' -e 'FIRESTORE_EMULATOR_HOST=127.0.0.1:8080' $image
        if ($LASTEXITCODE -ne 0) { throw "No se pudo iniciar $image." }
        try {
            $deadline = [DateTime]::UtcNow.AddSeconds(45)
            do {
                & $docker exec $containerId timeout 3 bash -c $probe -- $name 2>$null
                $ready = $LASTEXITCODE -eq 0
                if (!$ready) { Start-Sleep -Milliseconds 500 }
            } until ($ready -or [DateTime]::UtcNow -ge $deadline)
            if (!$ready) {
                & $docker logs $containerId
                throw "Falló la prueba de arranque aislado de $image."
            }
            Write-Output "OK: $image ejecuta como usuario no root, escucha en el PORT indicado y responde 401 con la identidad esperada."
        } finally {
            & $docker rm --force $containerId | Out-Null
        }
    }
}
