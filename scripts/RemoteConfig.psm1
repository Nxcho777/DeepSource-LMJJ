Set-StrictMode -Version Latest

$endpointNames = @('projects_base_url', 'tasks_base_url', 'backend_endpoint_lease')

function Invoke-DeepSourceRemoteConfigRequest([uri]$Uri, [string]$Token, [string]$Method, [string]$ETag, [string]$Body) {
    $handler = [Net.Http.HttpClientHandler]::new()
    $handler.AllowAutoRedirect = $false
    $client = [Net.Http.HttpClient]::new($handler)
    $client.Timeout = [TimeSpan]::FromSeconds(20)
    $request = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::new($Method), $Uri)
    $response = $null
    $reader = $null
    try {
        $request.Headers.Authorization = [Net.Http.Headers.AuthenticationHeaderValue]::new('Bearer', $Token)
        $request.Headers.AcceptEncoding.ParseAdd('gzip')
        if ($Method -eq 'PUT') {
            $null = $request.Headers.TryAddWithoutValidation('If-Match', $ETag)
            $request.Content = [Net.Http.StringContent]::new($Body, [Text.Encoding]::UTF8, 'application/json')
        }
        $response = $client.Send($request)
        $rawTag = @(foreach ($header in $response.Headers.NonValidated) {
            if ($header.Key -ieq 'ETag') { $header.Value.ToString() }
        }) -join ','
        if ([int]$response.StatusCode -ne 200 -or $Method -eq 'PUT') {
            return @{ Status=[int]$response.StatusCode; ETag=$rawTag; Body='' }
        }
        $stream = $response.Content.ReadAsStream()
        if ($response.Content.Headers.ContentEncoding -contains 'gzip') {
            $stream = [IO.Compression.GZipStream]::new($stream, [IO.Compression.CompressionMode]::Decompress)
        }
        $reader = [IO.StreamReader]::new($stream, [Text.Encoding]::UTF8)
        return @{ Status=200; ETag=$rawTag; Body=$reader.ReadToEnd() }
    } catch {
        $failure = $_.Exception.GetBaseException()
        return @{ Status=0; ETag=''; Body=''; TransportError=$failure.GetType().Name }
    } finally {
        if ($reader) { $reader.Dispose() }
        if ($response) { $response.Dispose() }
        $request.Dispose()
        $client.Dispose()
    }
}

function Get-EndpointSlots([System.Collections.IDictionary]$Template) {
    if (!$Template.Contains('parameters')) { $Template['parameters'] = [ordered]@{} }
    $slots = @{}
    foreach ($name in $endpointNames) {
        $containers = @($Template.parameters)
        if ($Template.Contains('parameterGroups')) {
            $containers += @($Template.parameterGroups.Values | ForEach-Object { $_.parameters })
        }
        $owners = @($containers | Where-Object { $_.Contains($name) })
        if ($owners.Count -gt 1) { throw "Remote Config contiene más de una definición de $name." }
        $slots[$name] = if ($owners) { $owners[0] } else { $Template.parameters }
    }
    return $slots
}

function Get-EndpointSnapshot($Response, [System.Collections.IDictionary]$Values) {
    try { $template = ConvertFrom-Json -InputObject $Response.Body -AsHashtable -Depth 100 -DateKind String }
    catch { throw 'Remote Config devolvió una plantilla inválida.' }
    if ($template -isnot [System.Collections.IDictionary]) { throw 'Remote Config devolvió una plantilla inválida.' }
    $slots = Get-EndpointSlots $template
    $existing = @{}
    $matches = $true
    foreach ($name in $endpointNames) {
        $parameter = $slots[$name][$name]
        $explicit = $parameter -and $parameter.Contains('defaultValue') -and $parameter.defaultValue -and
            $parameter.defaultValue.Contains('value') -and $parameter.defaultValue.value -is [string]
        $existing[$name] = if ($explicit) { $parameter.defaultValue.value } else { '' }
        if (!$explicit -or $existing[$name] -cne $Values[$name] -or
            ($parameter.Contains('conditionalValues') -and $parameter.conditionalValues.Count) -or
            ($parameter.Contains('valueType') -and $parameter.valueType -cne 'STRING')) { $matches = $false }
    }
    return @{ Template=$template; Slots=$slots; Existing=$existing; Matches=$matches }
}

function Format-HttpResult($Response) {
    if ($Response.Status -ne 0) { return "HTTP $($Response.Status)" }
    if ($Response.Contains('TransportError') -and $Response.TransportError -match '^[A-Za-z0-9]+Exception$') {
        return "fallo de transporte ($($Response.TransportError))"
    }
    return 'sin respuesta HTTP'
}

function Confirm-EndpointValues([scriptblock]$Request, [System.Collections.IDictionary]$Values, [int]$Attempts) {
    $trace = @()
    for ($attempt = 0; $attempt -lt $Attempts; $attempt++) {
        $response = & $Request 'GET' $null $null
        if ($response.Status -eq 200) {
            if ((Get-EndpointSnapshot $response $Values).Matches) { return @{ Matches=$true; Trace=$trace } }
            $trace += 'GET HTTP 200, los tres valores explícitos no coincidieron'
        } else {
            $trace += 'GET ' + (Format-HttpResult $response)
            if ($response.Status -notin @(0, 429, 500, 502, 503, 504)) { break }
        }
        if ($attempt + 1 -lt $Attempts) { Start-Sleep -Milliseconds (250 * ($attempt + 1)) }
    }
    return @{ Matches=$false; Trace=$trace }
}

function Set-DeepSourceRemoteConfig {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory)][scriptblock]$Request,
        [Parameter(Mandatory)][System.Collections.IDictionary]$Values,
        [string[]]$OwnedLeases = @(),
        [switch]$ClaimVacant,
        [switch]$VacantQuickTunnelOnly,
        [System.Collections.IDictionary]$ExpectedPair,
        [switch]$RequireNewer,
        [switch]$IfOwned,
        [switch]$Probe
    )

    if ($Values.Count -ne 3 -or @($endpointNames | Where-Object { !$Values.Contains($_) -or $Values[$_] -isnot [string] }).Count) {
        throw 'Se requieren exactamente los tres valores de enrutamiento.'
    }
    $trace = @()
    $ambiguous = $false
    for ($attempt = 0; $attempt -lt 4; $attempt++) {
        $current = & $Request 'GET' $null $null
        if ($current.Status -in @(0, 429, 500, 502, 503, 504)) {
            $trace += 'GET ' + (Format-HttpResult $current)
            Start-Sleep -Milliseconds (250 * ($attempt + 1))
            continue
        }
        if ($current.Status -ne 200) { throw "No se pudo leer Remote Config (HTTP $($current.Status))." }
        if ($current.ETag -notmatch '^(?:"[A-Za-z0-9._:-]+"|[A-Za-z0-9._:-]+)$') {
            throw 'Remote Config no entregó un ETag válido.'
        }
        $snapshot = Get-EndpointSnapshot $current $Values
        if ($snapshot.Matches) { return 'Current' }
        $template = $snapshot.Template
        $slots = $snapshot.Slots
        $existing = $snapshot.Existing
        $lease = $existing.backend_endpoint_lease
        $blank = !$existing.projects_base_url -and !$existing.tasks_base_url
        $expiry = [regex]::Match($lease, '^\d{13}\.(\d{13})\.[A-Za-z0-9+/=]+$')
        $expired = $expiry.Success -and [long]$expiry.Groups[1].Value -le [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        if ($VacantQuickTunnelOnly -and !$blank) {
            $tunnel = '\Ahttps://[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.trycloudflare\.com/\z'
            $expired = $expired -and $existing.projects_base_url -cmatch $tunnel -and
                $existing.tasks_base_url -cmatch $tunnel -and $existing.projects_base_url -cne $existing.tasks_base_url
        }
        if ($null -ne $ExpectedPair -and ($existing.projects_base_url -cne $ExpectedPair.projects_base_url -or
            $existing.tasks_base_url -cne $ExpectedPair.tasks_base_url)) {
            throw [InvalidOperationException]::new('El par actual de Remote Config no coincide con el origen de la transición.')
        }
        if ($lease -cnotin $OwnedLeases -and !($ClaimVacant -and ($blank -or $expired))) {
            if ($IfOwned) { return 'NotOwned' }
            throw [InvalidOperationException]::new('Remote Config tiene rutas ajenas a esta sesión. No se reemplazaron.')
        }
        if ($Probe) { return 'Available' }
        if ($RequireNewer -and $expiry.Success -and
            [long]($Values.backend_endpoint_lease.Split('.')[0]) -le [long]($lease.Split('.')[0])) {
            throw [InvalidOperationException]::new('El reloj debe avanzar respecto a la emisión actual de Remote Config.')
        }
        foreach ($name in $endpointNames) {
            $group = $slots[$name]
            if (!$group.Contains($name)) { $group[$name] = [ordered]@{} }
            $parameter = $group[$name]
            $parameter['defaultValue'] = @{ value = $Values[$name] }
            $parameter['valueType'] = 'STRING'
            $null = $parameter.Remove('conditionalValues')
        }
        $null = $template.Remove('version')
        $update = & $Request 'PUT' $current.ETag (ConvertTo-Json -InputObject $template -Depth 100 -Compress)
        if ($update.Status -eq 200) {
            $confirmation = Confirm-EndpointValues $Request $Values 4
            if ($confirmation.Matches) { return 'Published' }
            throw "Remote Config respondió PUT HTTP 200, pero la lectura no confirmó la publicación. $($confirmation.Trace -join '; ')."
        }
        $trace += 'PUT ' + (Format-HttpResult $update)
        if ($update.Status -notin @(0, 409, 412, 429, 500, 502, 503, 504)) {
            throw "No se pudo publicar Remote Config (HTTP $($update.Status))."
        }
        if ($update.Status -in @(0, 500, 502, 503, 504)) { $ambiguous = $true }
        Start-Sleep -Milliseconds (250 * ($attempt + 1))
    }
    if ($ambiguous) {
        $confirmation = Confirm-EndpointValues $Request $Values 1
        if ($confirmation.Matches) { return 'Current' }
        $trace += $confirmation.Trace
    }
    throw "Remote Config no confirmó la publicación después de cuatro intentos. $($trace -join '; ')."
}

Export-ModuleMember -Function Set-DeepSourceRemoteConfig,Invoke-DeepSourceRemoteConfigRequest
