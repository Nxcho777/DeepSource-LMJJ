#requires -Version 7.5
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'RemoteConfig.psm1') -Force

function Assert-That([bool]$Condition, [string]$Message) {
    if (!$Condition) { throw $Message }
}

$fixture = @{
    etag = 1; puts = 0; reads = 0; conflict = $false; lostReply = $false; forbid = $false; invalidTag = $false
    template = [ordered]@{
        conditions = @(@{name='first'; expression='true'}, @{name='second'; expression='false'})
        parameters = [ordered]@{ catalog_refresh_seconds = @{defaultValue=@{value='60'};valueType='NUMBER'} }
        parameterGroups = [ordered]@{ endpoints = @{description='Grupo existente';parameters=[ordered]@{
            projects_base_url = @{description='Descripción existente'; defaultValue=@{value=''}}
            neighbor = @{defaultValue=@{value='keep'};conditionalValues=@{first=@{value='keep condition'}}}
        } } }
        version = @{versionNumber='12'}
    }
}
$request = {
    param($Method, $ETag, $Body)
    if ($Method -eq 'GET') {
        $fixture.reads++
        $tag = if ($fixture.invalidTag) { '*' } else { '"etag-' + $fixture.etag + '"' }
        return @{ Status=200; ETag=$tag; Body=(ConvertTo-Json -InputObject $fixture.template -Depth 30 -Compress) }
    }
    $fixture.puts++
    if ($Method -ne 'PUT' -or $ETag -cne ('"etag-' + $fixture.etag + '"')) { throw 'PUT sin ETag exacto.' }
    if ($fixture.forbid) { return @{ Status=403 } }
    if ($fixture.conflict) {
        $fixture.conflict = $false
        $fixture.etag++
        $fixture.template.parameters.catalog_refresh_seconds.defaultValue.value = '75'
        return @{ Status=412 }
    }
    $fixture.template = ConvertFrom-Json -InputObject $Body -AsHashtable -DateKind String
    $fixture.etag++
    if ($fixture.lostReply) { $fixture.lostReply = $false; return @{ Status=0 } }
    return @{ Status=200 }
}.GetNewClosure()

$lease = [ordered]@{
    projects_base_url='https://projects-fixture.trycloudflare.com/'
    tasks_base_url='https://tasks-fixture.trycloudflare.com/'
    backend_endpoint_lease='1797076800000.1897076800000.fixture'
}
$revoked = [ordered]@{projects_base_url=''; tasks_base_url=''; backend_endpoint_lease='1797076800001.1897076800001.revocation'}
$status = Set-DeepSourceRemoteConfig -Request $request -Values $lease -ClaimVacant -Probe
Assert-That ($status -eq 'Available' -and $fixture.puts -eq 0) 'Preflight escribió la plantilla.'
$fixture.conflict = $true
$status = Set-DeepSourceRemoteConfig -Request $request -Values $lease -ClaimVacant
Assert-That ($status -eq 'Published' -and $fixture.puts -eq 2) 'La publicación no recuperó el conflicto.'
Assert-That ($fixture.template.conditions[0].name -eq 'first' -and $fixture.template.conditions[1].name -eq 'second') 'Se cambió la prioridad de condiciones.'
Assert-That ($fixture.template.parameters.catalog_refresh_seconds.defaultValue.value -eq '75') 'Se perdió el cambio concurrente.'
Assert-That ($fixture.template.parameterGroups.endpoints.parameters.neighbor.conditionalValues.first.value -eq 'keep condition') 'Cambió un parámetro ajeno del grupo.'
Assert-That ($fixture.template.parameterGroups.endpoints.parameters.projects_base_url.description -eq 'Descripción existente') 'Cambió el grupo o la descripción.'
Assert-That ($fixture.template.parameterGroups.endpoints.parameters.projects_base_url.defaultValue.value -eq $lease.projects_base_url -and
    $fixture.template.parameters.tasks_base_url.defaultValue.value -eq $lease.tasks_base_url -and
    $fixture.template.parameters.backend_endpoint_lease.defaultValue.value -eq $lease.backend_endpoint_lease) 'El par y su firma no se publicaron juntos.'

$older = @{} + $revoked
$older.backend_endpoint_lease = '1797076799999.1897076799999.fixture'
try {
    $null = Set-DeepSourceRemoteConfig -Request $request -Values $older -OwnedLeases @($lease.backend_endpoint_lease) -RequireNewer
    throw 'Se aceptó una emisión anterior a la vigente.'
} catch { Assert-That ($_.Exception.Message -match 'emisión actual' -and $fixture.puts -eq 2) 'Se permitió retroceso con propiedad válida.' }

$status = Set-DeepSourceRemoteConfig -Request $request -Values $revoked -IfOwned
Assert-That ($status -eq 'NotOwned' -and $fixture.puts -eq 2) 'Se intentó revocar una sesión ajena.'
try {
    $null = Set-DeepSourceRemoteConfig -Request $request -Values $revoked -ClaimVacant
    throw 'Se reemplazó una sesión vigente.'
} catch { Assert-That ($_.Exception.Message -match 'rutas ajenas') 'Se esperaba rechazo por propiedad.' }
$fixture.template.parameters.tasks_base_url['conditionalValues'] = @{first=@{value='old override'}}
$fixture.lostReply = $true
$status = Set-DeepSourceRemoteConfig -Request $request -Values $revoked -OwnedLeases @($lease.backend_endpoint_lease) -IfOwned
Assert-That ($status -eq 'Current' -and $fixture.puts -eq 3) 'La confirmación perdida produjo un PUT duplicado.'
Assert-That (!$fixture.template.parameters.tasks_base_url.Contains('conditionalValues')) 'Una condición antigua anuló la revocación.'
Assert-That ($fixture.template.parameters.tasks_base_url.defaultValue.value -ceq '' -and
    $fixture.template.parameterGroups.endpoints.parameters.projects_base_url.defaultValue.value -ceq '') 'Los dos destinos deben quedar vacíos.'

$fixture.forbid = $true
try {
    $null = Set-DeepSourceRemoteConfig -Request $request -Values $lease -ClaimVacant
    throw 'Se ignoró la falta de permisos.'
} catch { Assert-That ($_.Exception.Message -match 'HTTP 403') 'Se esperaba un error HTTP 403 simple.' }
$fixture.invalidTag = $true
try {
    $null = Set-DeepSourceRemoteConfig -Request $request -Values $lease -ClaimVacant
    throw 'Se aceptó una actualización forzada.'
} catch { Assert-That ($_.Exception.Message -match 'ETag válido') 'Se esperaba el rechazo del comodín.' }
Assert-That ($fixture.puts -eq 4) 'Se hizo un PUT no autorizado.'

$confirmationFixture = @{ puts=0; gets=0; acceptedBody=''; mode='lag' }
$readbackRequest = {
    param($Method, $ETag, $Body)
    if ($Method -eq 'PUT') {
        $confirmationFixture.puts++
        $confirmationFixture.acceptedBody = $Body
        return @{ Status=200 }
    }
    $confirmationFixture.gets++
    $visible = if ($confirmationFixture.mode -eq 'lag' -and $confirmationFixture.gets -gt 2) {
        $confirmationFixture.acceptedBody
    } elseif ($confirmationFixture.mode -eq 'mismatch' -and $confirmationFixture.gets -gt 1) {
        $template = ConvertFrom-Json $confirmationFixture.acceptedBody -AsHashtable
        $template.parameters.tasks_base_url.defaultValue = @{ useInAppDefault=$true }
        ConvertTo-Json -InputObject $template -Depth 20 -Compress
    } else { '{"parameters":{}}' }
    return @{ Status=200; ETag='etag-readback'; Body=$visible }
}.GetNewClosure()
Assert-That ((Set-DeepSourceRemoteConfig -Request $readbackRequest -Values $lease -ClaimVacant) -eq 'Published' -and
    $confirmationFixture.puts -eq 1 -and $confirmationFixture.gets -eq 3) 'La confirmación no esperó la lectura real.'
$confirmationFixture.gets=0
$confirmationFixture.puts=0
$confirmationFixture.mode='mismatch'
try {
    $null = Set-DeepSourceRemoteConfig -Request $readbackRequest -Values $revoked -ClaimVacant
    throw 'Se confirmó una revocación sin un valor vacío explícito.'
} catch {
    Assert-That ($_.Exception.Message -match 'PUT HTTP 200.*lectura no confirmó.*no coincidieron' -and $confirmationFixture.puts -eq 1) `
        'Se confundió la confirmación con el PUT o se sobrescribió otra vez.'
}

$conflictRequest = {
    param($Method, $ETag, $Body)
    if ($Method -eq 'GET') { return @{ Status=200; ETag='etag-current'; Body='{"parameters":{}}' } }
    return @{ Status=412 }
}
try {
    $null = Set-DeepSourceRemoteConfig -Request $conflictRequest -Values $lease -ClaimVacant
    throw 'Se aceptó un conflicto permanente.'
} catch { Assert-That ($_.Exception.Message -match 'cuatro intentos.*PUT HTTP 412') 'El error no identificó la fase y el HTTP.' }

$lastAttempt = @{ puts=0; live='{"parameters":{}}' }
$lostLastReply = {
    param($Method, $ETag, $Body)
    if ($Method -eq 'GET') { return @{ Status=200; ETag='etag-last'; Body=$lastAttempt.live } }
    if (++$lastAttempt.puts -eq 4) { $lastAttempt.live = $Body }
    return @{ Status=0; TransportError='HttpRequestException' }
}.GetNewClosure()
Assert-That ((Set-DeepSourceRemoteConfig -Request $lostLastReply -Values $lease -ClaimVacant) -eq 'Current' -and
    $lastAttempt.puts -eq 4) 'Se agotaron los intentos sin comprobar una última respuesta ambigua.'

$listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
$listener.Start()
$loopback = 'http://127.0.0.1:' + ([Net.IPEndPoint]$listener.LocalEndpoint).Port
$rawTag = 'etag-123456789012-1'
$server = Start-ThreadJob -ArgumentList $listener,$rawTag -ScriptBlock {
    param($Listener, $Tag)
    foreach ($index in 0,1) {
        $peer = $Listener.AcceptTcpClient()
        try {
            $stream = $peer.GetStream()
            $stream.ReadTimeout = 5000
            $lines = [IO.StreamReader]::new($stream, [Text.Encoding]::UTF8, $false, 1024, $true)
            try {
                $headers = @(while (($line = $lines.ReadLine())) { $line })
                if ($index -eq 0) {
                    $buffer = [IO.MemoryStream]::new()
                    try {
                        $gzip = [IO.Compression.GZipStream]::new($buffer, [IO.Compression.CompressionMode]::Compress, $true)
                        try { $gzip.Write([Text.Encoding]::UTF8.GetBytes('{"parameters":{}}')) } finally { $gzip.Dispose() }
                        $payload = $buffer.ToArray()
                    } finally { $buffer.Dispose() }
                    $extra = "Content-Encoding: gzip`r`nETag: $Tag`r`n"
                    $status = '200 OK'
                    if (!($headers -contains 'Accept-Encoding: gzip')) { throw 'Falta la solicitud de compresión.' }
                } else {
                    if (!($headers -contains "If-Match: $Tag")) { throw 'El transporte cambió el ETag de Firebase.' }
                    $payload = [Text.Encoding]::UTF8.GetBytes('{}')
                    $extra = ''
                    $status = '200 OK'
                }
                $prefix = "HTTP/1.1 $status`r`n${extra}Content-Length: $($payload.Length)`r`nConnection: close`r`n`r`n"
                $stream.Write([Text.Encoding]::ASCII.GetBytes($prefix))
                $stream.Write($payload)
            } finally { $lines.Dispose() }
        } finally { $peer.Dispose() }
    }
}
try {
    $received = Invoke-DeepSourceRemoteConfigRequest -Uri $loopback -Token 'test-only' -Method GET
    Assert-That ($received.Status -eq 200 -and $received.ETag -ceq $rawTag -and $received.Body -ceq '{"parameters":{}}') `
        'El transporte descartó el ETag sin comillas o no descomprimió la plantilla.'
    $written = Invoke-DeepSourceRemoteConfigRequest -Uri $loopback -Token 'test-only' -Method PUT -ETag $rawTag -Body '{}'
    Assert-That ($written.Status -eq 200) 'El transporte no envió el ETag exacto.'
    $null = Receive-Job $server -Wait
} finally {
    $listener.Stop()
    Remove-Job $server -Force
}

foreach ($action in @('Start','Stop','StartBackup','StopBackup','PublishCloudRun','RevokeCloudRun')) {
    try {
        & (Join-Path $PSScriptRoot 'Infrastructure.ps1') $action
        throw 'Se aceptó la operación remota sin autorización.'
    } catch { Assert-That ($_.Exception.Message -match 'autorización explícita') 'El supervisor no rechazó la operación sin autorización.' }
}

# Run the real supervisor function in its own scope with an in-memory HTTP response.
$supervisor = [System.Management.Automation.Language.Parser]::ParseFile(
    (Join-Path $PSScriptRoot 'Infrastructure.ps1'), [ref]$null, [ref]$null)
$publish = $supervisor.Find({ param($node)
    $node -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq 'Publish-Endpoints'
}, $false).Extent.Text
$testTransport = New-Module -Name 'DeepSourceScopeTest' -ScriptBlock {
    function Invoke-DeepSourceRemoteConfigRequest([uri]$Uri, [string]$Token, [string]$Method, [string]$ETag, [string]$Body) {
        if (!$Uri -or !$Uri.IsAbsoluteUri -or $Uri.AbsoluteUri -cne 'https://remote.invalid/remoteConfig') {
            throw 'El supervisor perdió la URI al invocar el callback desde el módulo.'
        }
        if ($Method -cne 'GET' -or $Token -cne 'test-only') { throw 'Solicitud de preflight inesperada.' }
        return @{ Status=200; ETag='etag-scope'; Body='{"parameters":{}}' }
    }
    Export-ModuleMember -Function Invoke-DeepSourceRemoteConfigRequest
}
$scopeFixture = @'
$remote = 'https://remote.invalid/remoteConfig'
function Get-OperatorToken { 'test-only' }
'@
$scopeProbe = @'
Publish-Endpoints ([ordered]@{projects_base_url='';tasks_base_url='';backend_endpoint_lease='fixture'}) @() -ClaimVacant -Probe
'@
Import-Module $testTransport -Global
try {
    $result = & ([scriptblock]::Create("$scopeFixture`n$publish`n$scopeProbe"))
    Assert-That ($result -eq 'Available') 'El preflight no completó la lectura desde el módulo.'
} finally {
    Remove-Module -ModuleInfo $testTransport
    Import-Module (Join-Path $PSScriptRoot 'RemoteConfig.psm1') -Force
}
'OK: preflight del supervisor, publicación atómica, concurrencia, revocación, permisos, confirmación por GET, diagnóstico HTTP y ETag exacto.'
