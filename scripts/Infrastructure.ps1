#requires -Version 7.5
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Start','Check','Stop','PublishCloudRun','RevokeCloudRun')][string]$Action,
    [switch]$AuthorizeRemote,
    [Alias('FirebaseProjectId')][string]$Project = 'deepsource-eft',
    [string]$FirebaseConfig = (Join-Path (Split-Path -Parent $PSScriptRoot) 'app/google-services.json'),
    [string]$AdcDirectory = (Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'DeepSource/gcloud'),
    [string]$KeyDirectory = (Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'DeepSource/endpoint-signing'),
    [ValidateRange(5,120)][int]$LeaseMinutes = 60,
    [ValidateRange(30,600)][int]$QuickTunnelDelaySeconds = 30,
    [switch]$EnableFcm,
    [string]$CloudRunEndpointsFile,
    [string]$HostingProjectId
)

$ErrorActionPreference = 'Stop'
if ($Action -ne 'Check' -and !$AuthorizeRemote) { throw 'La acción requiere autorización explícita. Usa -AuthorizeRemote cuando corresponda.' }
if (($Action -eq 'PublishCloudRun') -ne [bool]$CloudRunEndpointsFile) { throw 'Indica -CloudRunEndpointsFile únicamente con PublishCloudRun.' }
if ([bool]$CloudRunEndpointsFile -ne [bool]$HostingProjectId) { throw 'Indica -CloudRunEndpointsFile y -HostingProjectId juntos.' }
if ($Project -cnotmatch '^[a-z][a-z0-9-]{4,28}[a-z0-9]$' -or $Project.StartsWith('demo-')) { throw 'Proyecto Firebase real inválido.' }
Import-Module (Join-Path $PSScriptRoot 'RemoteConfig.psm1') -Force
$root = Split-Path -Parent $PSScriptRoot
$runtime = Join-Path $root 'build/production'
New-Item -ItemType Directory -Path $runtime -Force | Out-Null
$statePath = Join-Path $runtime 'supervisor.json'
$production = Join-Path $PSScriptRoot 'Production.ps1'
$signer = Join-Path $PSScriptRoot 'Endpoint-Config.ps1'
$operator = Join-Path $AdcDirectory 'config-operator'
$remote = "https://firebaseremoteconfig.googleapis.com/v1/projects/$Project/remoteConfig"

function Open-SupervisorLock {
    for ($n = 0; $n -lt 140; $n++) {
        try { return [IO.File]::Open((Join-Path $runtime 'supervisor.lock'), 'OpenOrCreate', 'ReadWrite', 'None') }
        catch [IO.IOException] { Start-Sleep -Seconds 2 }
    }
    throw 'Otra operación de DeepSource sigue en curso. Vuelve a intentarlo.'
}

function Read-SupervisorState {
    if (Test-Path -LiteralPath $statePath) {
        return Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json -AsHashtable -DateKind String
    }
}

function Save-SupervisorState($State) {
    $next = "$statePath.next"
    ConvertTo-Json -InputObject $State -Compress | Set-Content -LiteralPath $next
    [IO.File]::Move($next, $statePath, $true)
}

function Test-SupervisorProcess($State) {
    if (!$State -or !$State.running) { return $false }
    $previous = Get-Process -Id $State.pid -ErrorAction SilentlyContinue
    return $previous -and $previous.StartTime.ToUniversalTime().Ticks -eq [long]$State.started
}

function Assert-StackNotCancelled {
    if (Test-Path -LiteralPath (Join-Path $runtime "cancel-$owner")) {
        throw [OperationCanceledException]::new('Se solicitó detener el supervisor.')
    }
}

function Get-OperatorToken {
    $file = (Resolve-Path -LiteralPath (Join-Path $operator 'application_default_credentials.json')).ProviderPath
    $relative = [IO.Path]::GetRelativePath($root, $file)
    if (!$relative.StartsWith('..\') -and ![IO.Path]::IsPathRooted($relative)) { throw 'Guarda la ADC de operador fuera del repositorio.' }
    try { $metadata = ConvertFrom-Json (Get-Content -LiteralPath $file -Raw) }
    catch { throw 'El archivo ADC de operador no se pudo leer como JSON.' }
    $expected = "https://iamcredentials.googleapis.com/v1/projects/-/serviceAccounts/deepsource-config-operator@$Project.iam.gserviceaccount.com" + ':generateAccessToken'
    if ($metadata.type -cne 'impersonated_service_account' -or $metadata.service_account_impersonation_url -cne $expected) {
        throw 'La ADC debe suplantar a deepsource-config-operator, separada de Projects y Tasks.'
    }
    $gcloud = (Get-Command gcloud.cmd -CommandType Application | Select-Object -First 1).Source
    $vars = @{ CLOUDSDK_CONFIG = $operator; GOOGLE_APPLICATION_CREDENTIALS = $file; CLOUDSDK_CORE_LOG_HTTP = 'false' }
    $previous = @{}
    foreach ($name in $vars.Keys) { $previous[$name] = [Environment]::GetEnvironmentVariable($name) }
    try {
        foreach ($name in $vars.Keys) { [Environment]::SetEnvironmentVariable($name, $vars[$name]) }
        $token = & $gcloud auth application-default print-access-token --quiet --verbosity=error 2>$null
        if ($LASTEXITCODE -ne 0 -or @($token).Count -ne 1 -or $token -notmatch '^[A-Za-z0-9._~+/-]{30,4096}={0,2}$') {
            throw 'No se pudo renovar la ADC de Remote Config. Revisa la suplantación de operador.'
        }
        return $token
    } finally {
        foreach ($name in $previous.Keys) { [Environment]::SetEnvironmentVariable($name, $previous[$name]) }
    }
}

function Test-OperatorAccess {
    $token = Get-OperatorToken
    $headers = @{ Authorization="Bearer $token"; 'Accept-Encoding'='gzip' }
    $required = @('cloudconfig.configs.get','cloudconfig.configs.update')
    $unrelated = @('resourcemanager.projects.setIamPolicy','firebaseauth.users.update','datastore.entities.create','cloudmessaging.messages.create')
    try {
        $config = Invoke-DeepSourceRemoteConfigRequest -Uri $remote -Token $token -Method GET
        $iamBody = @{ permissions = ($required + $unrelated) } | ConvertTo-Json -Compress
        $iam = Invoke-WebRequest "https://cloudresourcemanager.googleapis.com/v1/projects/${Project}:testIamPermissions" `
            -Method Post -Headers $headers -ContentType 'application/json' -Body $iamBody -SkipHttpErrorCheck -MaximumRedirection 0 -TimeoutSec 20
    } catch { throw 'No se pudo completar la comprobación de solo lectura del operador.' }
    if ($config.Status -ne 200) { throw "La lectura de Remote Config falló (estado $($config.Status))." }
    if ($iam.StatusCode -ne 200) { throw "La comprobación IAM falló (HTTP $($iam.StatusCode))." }
    $effective = @((ConvertFrom-Json -InputObject $iam.Content).permissions)
    foreach ($permission in ($required + $unrelated)) { "$permission=$($permission -cin $effective)" }
    if (($required | Where-Object { $_ -cnotin $effective }) -or ($unrelated | Where-Object { $_ -cin $effective })) {
        throw 'Los permisos efectivos del operador difieren de los esperados.'
    }
    if ($config.ETag -notmatch '^(?:"[A-Za-z0-9._:-]+"|[A-Za-z0-9._:-]+)$') { throw 'Remote Config no entregó un ETag válido.' }
    try { $template = ConvertFrom-Json -InputObject $config.Body -AsHashtable -Depth 100 -DateKind String }
    catch { throw 'Remote Config devolvió una plantilla inválida.' }
    if ($template -isnot [System.Collections.IDictionary]) { throw 'Remote Config devolvió una plantilla inválida.' }
    $null = $template.Remove('version')
    $validation = Invoke-DeepSourceRemoteConfigRequest -Uri ($remote + '?validate_only=true') -Token $token -Method PUT `
        -ETag $config.ETag -Body (ConvertTo-Json -InputObject $template -Depth 100 -Compress)
    if ($validation.Status -ne 200) {
        $result = if ($validation.Status -eq 0) { "fallo de transporte ($($validation.TransportError))" } else { "HTTP $($validation.Status)" }
        throw "Firebase no validó el PUT con el ETag exacto ($result)."
    }
    'ADC de config-operator verificada. GET y PUT validate_only respondieron HTTP 200.'
}

function Publish-Endpoints($Values, $Owned, [switch]$ClaimVacant, [switch]$IfOwned, [switch]$Probe) {
    $token = Get-OperatorToken
    # The closure runs in the Remote Config module and needs its own copy of the URI.
    $requestUri = [uri]$remote
    $request = {
        param($method, $etag, $body)
        Invoke-DeepSourceRemoteConfigRequest -Uri $requestUri -Token $token -Method $method -ETag $etag -Body $body
    }.GetNewClosure()
    return Set-DeepSourceRemoteConfig -Request $request -Values $Values -OwnedLeases $Owned -ClaimVacant:$ClaimVacant -IfOwned:$IfOwned -Probe:$Probe
}

function New-EndpointValues([string]$Mode) {
    $origin = @{}
    if ($Mode -eq 'Lease' -and $CloudRunEndpointsFile) {
        $origin.CloudRunEndpointsFile = $CloudRunEndpointsFile
        $origin.HostingProjectId = $HostingProjectId
    }
    $json = & $signer $Mode -FirebaseProjectId $Project -KeyDirectory $KeyDirectory -Minutes $LeaseMinutes @origin
    return ConvertFrom-Json -InputObject $json -AsHashtable -DateKind String
}

function Test-CloudRunOrigins($Values) {
    foreach ($service in 'projects', 'tasks') {
        $url = $Values["${service}_base_url"] + "api/v1/$service"
        $response = Invoke-WebRequest -Uri $url -Method Get -MaximumRedirection 0 -SkipHttpErrorCheck -TimeoutSec 20
        $identity = @($response.Headers['X-DeepSource-Service'])
        if ($response.StatusCode -ne 401 -or $identity.Count -ne 1 -or $identity[0] -cne $service) {
            throw "Cloud Run no confirmó el servicio $service mediante HTTPS."
        }
    }
}

function Save-CloudRunOwnership([string]$Path, [string[]]$Leases) {
    $next = "$Path.next"
    ConvertTo-Json -InputObject $Leases -Compress | Set-Content -LiteralPath $next
    [IO.File]::Move($next, $Path, $true)
}

function Update-CloudRunEndpoints {
    $guard = Open-SupervisorLock
    try {
        if (Read-SupervisorState) { throw 'Detén primero el supervisor de Cloudflare con Stop.' }
        $ownership = Join-Path $runtime "cloud-run-$Project.json"
        $owned = @(if (Test-Path -LiteralPath $ownership) {
            Get-Content -LiteralPath $ownership -Raw | ConvertFrom-Json
        })
        $leasing = $Action -eq 'PublishCloudRun'
        if (!$leasing -and !$owned.Count) { throw 'No se conoce ninguna autorización de Cloud Run de este publicador.' }
        $mode = if ($leasing) { 'Lease' } else { 'Revoke' }
        $values = New-EndpointValues $mode
        $lease = $values.backend_endpoint_lease
        $issued = [long]($lease.Split('.')[0])
        if ($owned | Where-Object { [long]($_.Split('.')[0]) -ge $issued }) {
            throw 'El reloj debe avanzar respecto a la última autorización de Cloud Run.'
        }
        if ($leasing) { Test-CloudRunOrigins $values }

        # Retain a candidate before PUT in case a network error hides a successful write.
        Save-CloudRunOwnership $ownership ($owned + $lease)
        $status = Publish-Endpoints $values $owned -ClaimVacant:$leasing -IfOwned:(!$leasing)
        $confirmed = if ($status -eq 'NotOwned') { $owned } else { @($lease) }
        Save-CloudRunOwnership $ownership $confirmed
        Write-Host "Resultado de Cloud Run en Remote Config ($status)."
    } finally { $guard.Dispose() }
}

function Close-Stack($State) {
    if ($State) {
        if ($State.project -cne $Project) { throw 'El supervisor guardado pertenece a otro proyecto.' }
        $State.running = $false
        Save-SupervisorState $State
    }
    try {
        if ($State -and @($State.owned).Count) {
            $status = Publish-Endpoints (New-EndpointValues 'Revoke') @($State.owned) -IfOwned
            if ($status -eq 'NotOwned') { Write-Host 'Remote Config ya no contiene una autorización de esta sesión.' }
            else { Write-Host 'Autorización de direcciones revocada.' }
        }
    } catch {
        throw "La revocación quedó pendiente. Repite Stop con la ADC de operador disponible. $($_.Exception.Message)"
    } finally {
        & $production Stop | Write-Host
    }
    if (Test-Path -LiteralPath $statePath) { Remove-Item -LiteralPath $statePath }
    if ($State -and $State.owner -cmatch '^[a-f0-9]{32}$') {
        Remove-Item -LiteralPath (Join-Path $runtime "cancel-$($State.owner)") -ErrorAction SilentlyContinue
    }
}

function Start-Stack {
    Assert-StackNotCancelled
    $config = Get-Content -LiteralPath $FirebaseConfig -Raw | ConvertFrom-Json
    $apps = @($config.client | Where-Object { $_.client_info.android_client_info.package_name -eq 'cl.duoc.deepsource' })
    if ($config.project_info.project_id -cne $Project -or $apps.Count -ne 1) { throw 'La configuración Android no corresponde al proyecto.' }
    & $production Start -FirebaseProject $Project -FirebaseAppId $apps[0].client_info.mobilesdk_app_id `
        -AdcDirectory $AdcDirectory -EnableFcm:$EnableFcm | Write-Host
    $null = & $production Quick -QuickTunnelDelaySeconds $QuickTunnelDelaySeconds -SupervisorOwner $owner
}

function Update-StackLease($State, [switch]$ClaimVacant) {
    Assert-StackNotCancelled
    $values = New-EndpointValues 'Lease'
    Assert-StackNotCancelled
    $ownedBeforeWrite = @($State.owned)
    $State.owned = $ownedBeforeWrite + @($values.backend_endpoint_lease)
    Save-SupervisorState $State
    $status = Publish-Endpoints $values $ownedBeforeWrite -ClaimVacant:$ClaimVacant
    $State.owned = @($values.backend_endpoint_lease)
    $fields = $values.backend_endpoint_lease.Split('.')
    $State.renewAt = [long]$fields[0] + ([long]$fields[1] - [long]$fields[0]) / 2
    Save-SupervisorState $State
    Write-Host "Remote Config confirmó el par de direcciones ($status)."
}

$owner = [Guid]::NewGuid().ToString('N')
if ($Action -eq 'Check') {
    Test-OperatorAccess
    return
}
if ($Action -in @('PublishCloudRun', 'RevokeCloudRun')) {
    Update-CloudRunEndpoints
    return
}
if ($Action -eq 'Stop') {
    # Signal the owner before obtaining its lock so a long provisioning wait can end promptly.
    $stopping = Read-SupervisorState
    $cancelPath = $null
    if ($stopping -and $stopping.project -ceq $Project -and $stopping.owner -cmatch '^[a-f0-9]{32}$' -and (Test-SupervisorProcess $stopping)) {
        $cancelPath = Join-Path $runtime "cancel-$($stopping.owner)"
        [IO.File]::WriteAllText($cancelPath, '')
    }
    $guard = Open-SupervisorLock
    try {
        $state = Read-SupervisorState
        if ($cancelPath -and !$state) {
            Remove-Item -LiteralPath $cancelPath -ErrorAction SilentlyContinue
            Write-Host 'La sesión ya se detuvo.'
            return
        }
        if ($stopping -and $state -and $stopping.owner -cne $state.owner) { throw 'Se inició otra sesión. Repite Stop si deseas detenerla.' }
        Close-Stack $state
    } finally { $guard.Dispose() }
    return
}

try {
    $guard = Open-SupervisorLock
    try {
        $state = Read-SupervisorState
        if (Test-SupervisorProcess $state) { throw 'DeepSource ya tiene un supervisor activo.' }
        if ($state) { Close-Stack $state }
        if (@(& $production Status).Count) { throw 'Ya hay procesos DeepSource en ejecución. Detén la instancia antes de iniciar otra.' }
        $null = Publish-Endpoints (New-EndpointValues 'Revoke') @() -ClaimVacant -Probe
        $state = @{
            owner=$owner; project=$Project; running=$true; pid=$PID; owned=@(); renewAt=0
            started=[string](Get-Process -Id $PID).StartTime.ToUniversalTime().Ticks
        }
        Save-SupervisorState $state
        Start-Stack
        Update-StackLease $state -ClaimVacant
    } finally { $guard.Dispose() }

    $unhealthy = $false
    while ($true) {
        Start-Sleep -Seconds 15
        $guard = Open-SupervisorLock
        try {
            $state = Read-SupervisorState
            if (!$state -or !$state.running -or $state.owner -cne $owner) { break }
            try {
                Assert-StackNotCancelled
                $present = @(& $production Status).Count -eq 4
                $healthy = $present -and (& $production Health)
                if (!$present -or (!$healthy -and $unhealthy)) {
                    Write-Warning 'Se perdió un proceso. Reiniciando los orígenes y los túneles.'
                    $state.renewAt = 0
                    Save-SupervisorState $state
                    & $production Stop | Write-Host
                    Start-Stack
                    $healthy = $true
                }
                $unhealthy = !$healthy
                if ($healthy -and [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() -ge $state.renewAt) { Update-StackLease $state }
            } catch [OperationCanceledException] {
                break
            } catch [InvalidOperationException] {
                Write-Warning 'La operación no puede continuar de forma segura. Deteniendo esta sesión.'
                break
            } catch {
                Write-Warning "Falló la recuperación o renovación. Se reintentará en 15 s. $($_.Exception.Message)"
            }
        } finally { $guard.Dispose() }
    }
} catch [OperationCanceledException] {
    Write-Host 'Arranque cancelado. Cerrando los procesos gestionados.'
} finally {
    $guard = Open-SupervisorLock
    try {
        $state = Read-SupervisorState
        if ($state -and $state.running -and $state.owner -ceq $owner) { Close-Stack $state }
    } finally { $guard.Dispose() }
}
