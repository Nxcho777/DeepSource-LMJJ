#requires -Version 7.5
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'RemoteConfig.psm1')
Import-Module (Join-Path $PSScriptRoot 'CloudRunEndpoints.psm1')

function Assert-That([bool]$Condition, [string]$Message) {
    if (!$Condition) { throw $Message }
}

function Assert-Rejected([scriptblock]$Operation, [string]$Message) {
    try { & $Operation | Out-Null }
    catch { if ($_.Exception.Message -match $Message) { return }; throw }
    throw "Se esperaba un rechazo ($Message)."
}

# Load the production workflow with a fake HTTP transport and no operator credentials.
$ast = [Management.Automation.Language.Parser]::ParseFile((Join-Path $PSScriptRoot 'Infrastructure.ps1'), [ref]$null, [ref]$null)
$names = 'Open-SupervisorLock','Read-SupervisorState','Save-SupervisorState','New-EndpointValues','Test-CloudRunOrigins',
    'Save-CloudRunOwnership','Read-CloudRunOwnership','Assert-NewerEndpoint','Publish-CloudRunLease','Update-CloudRunEndpoints',
    'Close-Stack','Update-StackLease','Start-StackSession','Stop-BackupSession'
foreach ($definition in $ast.FindAll({ param($node)
    $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -in $names
}, $false)) {
    . ([scriptblock]::Create($definition.Extent.Text))
}

$runtime = (New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) "deepsource-endpoints-$([guid]::NewGuid())")).FullName
$KeyDirectory = $runtime
$CloudRunEndpointsFile = Join-Path $runtime 'routes.json'
$statePath = Join-Path $runtime 'supervisor.json'
$Project = 'deepsource-validation'
$HostingProjectId = 'deepsource-hosting-validation'
$LeaseMinutes = 120
$CloudRunDays = 365
$signer = Join-Path $PSScriptRoot 'Endpoint-Config.ps1'
$routes = [ordered]@{
    firebase_project_id=$Project
    hosting_project_id=$HostingProjectId
    hosting_project_number='123456789'
    projects_base_url='https://deepsource-projects-123456789.southamerica-west1.run.app/'
    tasks_base_url='https://deepsource-tasks-123456789.southamerica-west1.run.app/'
}
$cloudRunPair = $routes
$owner = [guid]::NewGuid().ToString('N')
$fixture = @{ live='{}'; etag=1; puts=0; redirect=$false; loseReply=$false; starts=0; stops=0; beforePut=$null }

function Test-SupervisorProcess($State) { return $false }
function Assert-StackNotCancelled {}
function Start-Stack { $fixture.starts++ }
$production = { param($Operation) if ($Operation -eq 'Stop') { $fixture.stops++ } }

function Invoke-WebRequest($Uri, $Method, $MaximumRedirection, [switch]$SkipHttpErrorCheck, $TimeoutSec) {
    Assert-That ($Method -eq 'Get' -and $MaximumRedirection -eq 0 -and $SkipHttpErrorCheck) 'La sonda permitió redirecciones.'
    $service = if ($Uri -ceq ($routes.projects_base_url + 'api/v1/projects')) { 'projects' }
        elseif ($Uri -ceq ($routes.tasks_base_url + 'api/v1/tasks')) { 'tasks' }
        else { throw 'La sonda intentó un destino distinto del permitido.' }
    if ($fixture.redirect) { return @{ StatusCode=302; Headers=@{} } }
    return @{ StatusCode=401; Headers=@{'X-DeepSource-Service'=$service} }
}

function Publish-Endpoints($Values, $Owned, [switch]$ClaimVacant, [switch]$VacantQuickTunnelOnly,
                           [System.Collections.IDictionary]$ExpectedPair, [switch]$IfOwned, [switch]$Probe) {
    $remoteFixture = $fixture
    $request = {
        param($Method, $ETag, $Body)
        $currentTag = 'test-' + $remoteFixture.etag
        if ($Method -eq 'GET') { return @{Status=200; ETag=$currentTag; Body=$remoteFixture.live} }
        if ($Method -cne 'PUT' -or $ETag -cne $currentTag) { throw 'Se perdió la precondición ETag.' }
        if ($remoteFixture.beforePut) {
            $remoteFixture.live = $remoteFixture.beforePut
            $remoteFixture.beforePut = $null
            $remoteFixture.etag++
            return @{Status=412}
        }
        $remoteFixture.puts++
        $remoteFixture.etag++
        $remoteFixture.live = $Body
        if ($remoteFixture.loseReply) { $remoteFixture.loseReply = $false; return @{Status=0} }
        return @{Status=200}
    }.GetNewClosure()
    Set-DeepSourceRemoteConfig -Request $request -Values $Values -OwnedLeases $Owned -ClaimVacant:$ClaimVacant `
        -VacantQuickTunnelOnly:$VacantQuickTunnelOnly -ExpectedPair $ExpectedPair -IfOwned:$IfOwned -Probe:$Probe -RequireNewer
}

function Get-PublishedValues {
    $parameters = (ConvertFrom-Json $fixture.live -AsHashtable).parameters
    return @{projects=$parameters.projects_base_url.defaultValue.value; tasks=$parameters.tasks_base_url.defaultValue.value;
        lease=$parameters.backend_endpoint_lease.defaultValue.value}
}

$verify = [Security.Cryptography.ECDsa]::Create()
$testKey = [Security.Cryptography.ECDsa]::Create()
try {
    foreach ($invalid in @('http://other.run.app/','https://foo.run.app.evil.test/','https://foo.run.app:443/',
        'https://foo.run.app/path','https://foo.run.app/?q=1','https://foo.run.app/#anchor','https://a@foo.run.app/',
        'https://tunnel.trycloudflare.com/', $routes.tasks_base_url, "https://foo.run.app/`n",
        'https://deepsource-projects-987654321.southamerica-west1.run.app/',
        'https://deepsource-projects-123456789.us-central1.run.app/')) {
        $candidate = @{} + $routes
        $candidate.projects_base_url = $invalid
        $candidate | ConvertTo-Json | Set-Content -LiteralPath $CloudRunEndpointsFile
        Assert-Rejected {
            Read-DeepSourceCloudRunEndpoints -Path $CloudRunEndpointsFile -FirebaseProjectId $Project -HostingProjectId $HostingProjectId
        } 'lista autorizada'
    }
    $routes | ConvertTo-Json | Set-Content -LiteralPath $CloudRunEndpointsFile
    Assert-Rejected {
        Read-DeepSourceCloudRunEndpoints -Path $CloudRunEndpointsFile -FirebaseProjectId 'other-project' -HostingProjectId $HostingProjectId
    } 'lista autorizada'
    Assert-Rejected {
        Read-DeepSourceCloudRunEndpoints -Path $CloudRunEndpointsFile -FirebaseProjectId $Project -HostingProjectId 'other-hosting'
    } 'lista autorizada'
    # Public test fixture: the private scalar 1 corresponds to the curve generator.
    $parameters = [Security.Cryptography.ECParameters]::new()
    $parameters.Curve = [Security.Cryptography.ECCurve+NamedCurves]::nistP256
    $point = [Security.Cryptography.ECPoint]::new()
    $point.X = [Convert]::FromHexString('6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296')
    $point.Y = [Convert]::FromHexString('4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5')
    $parameters.Q = $point
    $parameters.D = [Convert]::FromHexString(('00' * 31) + '01')
    $testKey.ImportParameters($parameters)
    $secret = ConvertTo-SecureString ([Convert]::ToBase64String($testKey.ExportPkcs8PrivateKey())) -AsPlainText -Force
    try {
        ConvertFrom-SecureString $secret | Set-Content -LiteralPath (Join-Path $KeyDirectory 'private.clixml') -NoNewline
    } finally { $secret.Dispose() }
    $public = $testKey.ExportSubjectPublicKeyInfo()
    $consumed = 0
    $verify.ImportSubjectPublicKeyInfo($public, [ref]$consumed)

    $Action = 'PublishCloudRun'
    Save-SupervisorState @{ running=$true }
    Assert-Rejected { Update-CloudRunEndpoints } 'Detén primero el supervisor'
    Remove-Item -LiteralPath $statePath
    $fixture.redirect = $true
    Assert-Rejected { Update-CloudRunEndpoints } 'no confirmó el servicio'
    Assert-That ($fixture.puts -eq 0) 'La sonda fallida llegó a publicar.'
    $fixture.redirect = $false
    $fixture.loseReply = $true
    Update-CloudRunEndpoints
    $first = Get-PublishedValues
    Assert-That ($first.projects -ceq $routes.projects_base_url -and $first.tasks -ceq $routes.tasks_base_url -and
        $fixture.puts -eq 1) 'No se publicó el par exacto o se duplicó el PUT.'
    $issued, $expires, $proof = $first.lease.Split('.')
    $message = @('deepsource-endpoints-v1', $Project, $issued, $expires, $first.projects, $first.tasks) -join "`n"
    Assert-That (([long]$expires - [long]$issued -eq 31536000000) -and $verify.VerifyData([Text.Encoding]::UTF8.GetBytes($message),
        [Convert]::FromBase64String($proof), [Security.Cryptography.HashAlgorithmName]::SHA256,
        [Security.Cryptography.DSASignatureFormat]::Rfc3279DerSequence)) 'La firma o caducidad publicadas son inválidas.'
    $wrongProject = $message.Replace($Project, $HostingProjectId)
    Assert-That (!$verify.VerifyData([Text.Encoding]::UTF8.GetBytes($wrongProject), [Convert]::FromBase64String($proof),
        [Security.Cryptography.HashAlgorithmName]::SHA256, [Security.Cryptography.DSASignatureFormat]::Rfc3279DerSequence)) 'La firma aceptó el proyecto de alojamiento.'
    Assert-Rejected {
        & $signer Lease -Project $Project -KeyDirectory $KeyDirectory -CloudRunDays 366 `
            -CloudRunEndpointsFile $CloudRunEndpointsFile -HostingProjectId $HostingProjectId
    } '365'
    Assert-Rejected { & $signer Revoke -Project $Project -KeyDirectory $KeyDirectory -CloudRunDays 365 } 'par autorizado'

    $shortCloudRun = $true
    $short = (New-EndpointValues CloudRun).backend_endpoint_lease.Split('.')
    Assert-That (([long]$short[1] - [long]$short[0]) -eq 7200000) 'Falló la emisión compatible con el límite anterior.'
    $shortCloudRun = $false

    Update-CloudRunEndpoints
    $second = Get-PublishedValues
    Assert-That ($second.lease -cne $first.lease -and $fixture.puts -eq 2) 'No se renovó el lease propio.'
    $Action = 'RevokeCloudRun'
    $ownership = Join-Path $runtime "cloud-run-$Project.json"
    $oldOwnership = Get-Content -LiteralPath $ownership -Raw
    Set-Content -LiteralPath $ownership -Value (ConvertTo-Json -InputObject @($first.lease))
    Update-CloudRunEndpoints
    Assert-That ((Get-PublishedValues).lease -ceq $second.lease -and $fixture.puts -eq 2) 'Se revocó un lease ajeno.'
    Set-Content -LiteralPath $ownership -Value $oldOwnership
    Update-CloudRunEndpoints
    $revoked = Get-PublishedValues
    Assert-That (!$revoked.projects -and !$revoked.tasks -and $revoked.lease -cne $second.lease -and $fixture.puts -eq 3) 'No se revocó el par propio.'
    $fields = $revoked.lease.Split('.')
    Assert-That (([long]$fields[1] - [long]$fields[0]) -eq 7200000) 'La revocación excedió el límite corto.'

    $Action = 'PublishCloudRun'
    Update-CloudRunEndpoints
    $primary = Get-PublishedValues
    $primaryTemplate = $fixture.live
    Assert-Rejected { Start-StackSession } 'rutas ajenas'
    Assert-That ($fixture.starts -eq 0 -and $fixture.puts -eq 4) 'Start normal tomó el par de Cloud Run.'
    $fixture.live = $primaryTemplate.Replace($primary.lease, '1000000000000.1000000000001.AA')
    Assert-Rejected { Start-StackSession } 'rutas ajenas'
    $fixture.live = $primaryTemplate

    # Only the Quick Tunnel route discovery is replaced. The production transition and journal still run.
    $realSigner = (Get-Command New-EndpointValues).ScriptBlock
    function New-EndpointValues([string]$Mode) {
        if ($Mode -ne 'Lease') { return & $realSigner $Mode }
        $issue = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        $expiration = $issue + 7200000
        $p = 'https://test-projects.trycloudflare.com/'
        $t = 'https://test-tasks.trycloudflare.com/'
        $message = @('deepsource-endpoints-v1', $Project, $issue, $expiration, $p, $t) -join "`n"
        $signature = $testKey.SignData([Text.Encoding]::UTF8.GetBytes($message), [Security.Cryptography.HashAlgorithmName]::SHA256,
            [Security.Cryptography.DSASignatureFormat]::Rfc3279DerSequence)
        return [ordered]@{projects_base_url=$p; tasks_base_url=$t; backend_endpoint_lease="$issue.$expiration.$([Convert]::ToBase64String($signature))"}
    }
    Start-StackSession -Backup
    $backup = Get-PublishedValues
    Assert-That ($backup.projects -like '*.trycloudflare.com/' -and $fixture.starts -eq 1 -and $fixture.puts -eq 5) 'El traspaso no publicó Cloudflare.'
    $state = Read-SupervisorState
    Assert-That ($state.backup -and $state.owned.Count -eq 1 -and $state.owned[0] -ceq $backup.lease -and
        $state.renewAt -eq ([long]$backup.lease.Split('.')[0] + 3600000)) 'Renovación o propiedad incorrecta del respaldo.'
    Update-StackLease $state
    Assert-That ((Get-PublishedValues).lease -cne $backup.lease -and $fixture.puts -eq 6) 'No se renovó Cloudflare.'

    $fixture.redirect = $true
    Assert-Rejected { Stop-BackupSession } 'no confirmó el servicio'
    Assert-That ($fixture.stops -eq 0 -and $fixture.puts -eq 6 -and (Read-SupervisorState).running) 'Se detuvo el respaldo sin restaurar Cloud Run.'
    $fixture.redirect = $false
    $fixture.loseReply = $true
    Stop-BackupSession
    $restored = Get-PublishedValues
    Assert-That ($restored.projects -ceq $routes.projects_base_url -and $restored.lease -cne $primary.lease -and
        [long]$restored.lease.Split('.')[0] -gt [long]$backup.lease.Split('.')[0] -and $fixture.stops -eq 1 -and
        $fixture.puts -eq 7 -and !(Read-SupervisorState)) 'El cierre no restauró un Cloud Run posterior antes de detener.'
    Stop-BackupSession
    Assert-That ($fixture.puts -eq 7 -and $fixture.stops -eq 1) 'Repetir el cierre generó una escritura o detención.'

    Start-StackSession -Backup
    $state = Read-SupervisorState
    $activeBackup = $fixture.live
    $fixture.live = $primaryTemplate
    Assert-Rejected { Update-StackLease $state } 'rutas ajenas'
    Assert-That ($fixture.live -ceq $primaryTemplate) 'Una renovación de Cloudflare sobrescribió Cloud Run.'
    $fixture.live = $activeBackup
    $fixture.beforePut = $activeBackup.Replace((Get-PublishedValues).lease, '1000000000000.1000000000001.AA')
    Assert-Rejected { Stop-BackupSession } 'rutas ajenas'
    Assert-That ($fixture.stops -eq 1 -and (Read-SupervisorState).running) 'Un conflicto ETag detuvo el respaldo o tomó una autorización ajena.'
    $fixture.live = $activeBackup
    Stop-BackupSession
    Write-Output 'OK: 365 días solo en Cloud Run, límite corto, firma, sonda, ETag, exclusión, relevo y restauración posterior sin red.'
} finally {
    $verify.Dispose()
    $testKey.Dispose()
    foreach ($name in 'routes.json','private.clixml','supervisor.json','supervisor.json.next','supervisor.lock',"cloud-run-$Project.json","cloud-run-$Project.json.next") {
        Remove-Item -LiteralPath (Join-Path $runtime $name) -ErrorAction SilentlyContinue
    }
    Remove-Item -LiteralPath $runtime
}
