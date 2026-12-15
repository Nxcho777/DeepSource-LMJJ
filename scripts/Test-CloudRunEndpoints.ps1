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
$names = 'Open-SupervisorLock','New-EndpointValues','Test-CloudRunOrigins','Save-CloudRunOwnership','Update-CloudRunEndpoints'
foreach ($definition in $ast.FindAll({ param($node)
    $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -in $names
}, $false)) {
    . ([scriptblock]::Create($definition.Extent.Text))
}

$runtime = (New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) "deepsource-endpoints-$([guid]::NewGuid())")).FullName
$KeyDirectory = $runtime
$CloudRunEndpointsFile = Join-Path $runtime 'routes.json'
$Project = 'deepsource-validation'
$HostingProjectId = 'deepsource-hosting-validation'
$LeaseMinutes = 5
$signer = Join-Path $PSScriptRoot 'Endpoint-Config.ps1'
$routes = [ordered]@{
    firebase_project_id=$Project
    hosting_project_id=$HostingProjectId
    hosting_project_number='123456789'
    projects_base_url='https://deepsource-projects-123456789.southamerica-west1.run.app/'
    tasks_base_url='https://deepsource-tasks-123456789.southamerica-west1.run.app/'
}
$fixture = @{ live='{}'; etag=1; puts=0; supervisor=$false; redirect=$false; loseReply=$false }

function Read-SupervisorState { if ($fixture.supervisor) { return @{running=$true} } }

function Invoke-WebRequest($Uri, $Method, $MaximumRedirection, [switch]$SkipHttpErrorCheck, $TimeoutSec) {
    Assert-That ($Method -eq 'Get' -and $MaximumRedirection -eq 0 -and $SkipHttpErrorCheck) 'La sonda permitió redirecciones.'
    $service = if ($Uri -ceq ($routes.projects_base_url + 'api/v1/projects')) { 'projects' }
        elseif ($Uri -ceq ($routes.tasks_base_url + 'api/v1/tasks')) { 'tasks' }
        else { throw 'La sonda intentó un destino distinto del permitido.' }
    if ($fixture.redirect) { return @{ StatusCode=302; Headers=@{} } }
    return @{ StatusCode=401; Headers=@{'X-DeepSource-Service'=$service} }
}

function Publish-Endpoints($Values, $Owned, [switch]$ClaimVacant, [switch]$IfOwned) {
    $remoteFixture = $fixture
    $request = {
        param($Method, $ETag, $Body)
        $currentTag = 'test-' + $remoteFixture.etag
        if ($Method -eq 'GET') { return @{Status=200; ETag=$currentTag; Body=$remoteFixture.live} }
        if ($Method -cne 'PUT' -or $ETag -cne $currentTag) { throw 'Se perdió la precondición ETag.' }
        $remoteFixture.puts++
        $remoteFixture.etag++
        $remoteFixture.live = $Body
        if ($remoteFixture.loseReply) { $remoteFixture.loseReply = $false; return @{Status=0} }
        return @{Status=200}
    }.GetNewClosure()
    Set-DeepSourceRemoteConfig -Request $request -Values $Values -OwnedLeases $Owned -ClaimVacant:$ClaimVacant -IfOwned:$IfOwned
}

function Get-PublishedValues {
    $parameters = (ConvertFrom-Json $fixture.live -AsHashtable).parameters
    return @{projects=$parameters.projects_base_url.defaultValue.value; tasks=$parameters.tasks_base_url.defaultValue.value;
        lease=$parameters.backend_endpoint_lease.defaultValue.value}
}

$verify = [Security.Cryptography.ECDsa]::Create()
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
    & $signer Init -Project $Project -KeyDirectory $KeyDirectory | Out-Null
    $public = [Convert]::FromBase64String((Get-Content -LiteralPath (Join-Path $KeyDirectory 'public.txt') -Raw))
    $consumed = 0
    $verify.ImportSubjectPublicKeyInfo($public, [ref]$consumed)

    $Action = 'PublishCloudRun'
    $fixture.supervisor = $true
    Assert-Rejected { Update-CloudRunEndpoints } 'Detén primero el supervisor'
    $fixture.supervisor = $false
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
    Assert-That (([long]$expires - [long]$issued -eq 300000) -and $verify.VerifyData([Text.Encoding]::UTF8.GetBytes($message),
        [Convert]::FromBase64String($proof), [Security.Cryptography.HashAlgorithmName]::SHA256,
        [Security.Cryptography.DSASignatureFormat]::Rfc3279DerSequence)) 'La firma o caducidad publicadas son inválidas.'
    $wrongProject = $message.Replace($Project, $HostingProjectId)
    Assert-That (!$verify.VerifyData([Text.Encoding]::UTF8.GetBytes($wrongProject), [Convert]::FromBase64String($proof),
        [Security.Cryptography.HashAlgorithmName]::SHA256, [Security.Cryptography.DSASignatureFormat]::Rfc3279DerSequence)) 'La firma aceptó el proyecto de alojamiento.'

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
    Write-Output 'OK: validación Cloud Run, sonda, firma, renovación, ETag, confirmación, exclusión de Cloudflare y revocación.'
} finally {
    $verify.Dispose()
    foreach ($name in 'routes.json','private.clixml','public.txt','supervisor.lock',"cloud-run-$Project.json","cloud-run-$Project.json.next") {
        Remove-Item -LiteralPath (Join-Path $runtime $name) -ErrorAction SilentlyContinue
    }
    Remove-Item -LiteralPath $runtime
}
