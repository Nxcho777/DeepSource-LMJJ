#requires -Version 7.4
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Start','Check','Quick','Routes','Status','Health','Stop')][string]$Action,
    [string]$FirebaseProject = 'deepsource-eft',
    [string]$FirebaseAppId,
    [string]$AdcDirectory = (Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'DeepSource/gcloud'),
    [switch]$EnableFcm,
    [ValidateRange(30,600)][int]$QuickTunnelDelaySeconds = 30,
    [ValidatePattern('^[a-f0-9]{32}$')][string]$SupervisorOwner
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$runtime = Join-Path $root 'build/production'
$origins = @{ projects = 8081; tasks = 8082 }
$quickNames = @('quick-projects','quick-tasks')
$metrics = @{ projects = 20241; tasks = 20242 }
New-Item -ItemType Directory -Path $runtime -Force | Out-Null
$lock = [IO.File]::Open((Join-Path $runtime 'lock'), 'OpenOrCreate', 'ReadWrite', 'None')

function Resolve-PrivateFile([string]$Path) {
    $item = Get-Item -LiteralPath $Path
    $relative = [IO.Path]::GetRelativePath($root, $item.FullName)
    if ($item.PSIsContainer -or (!$relative.StartsWith('..\') -and ![IO.Path]::IsPathRooted($relative))) {
        throw 'Guarda las credenciales en un archivo privado fuera del repositorio.'
    }
    return $item.FullName
}

function Test-ServiceCredentials([string]$Name, [string]$File) {
    $gcloud = (Get-Command gcloud.cmd -CommandType Application | Select-Object -First 1).Source
    $overrides = @{ GOOGLE_APPLICATION_CREDENTIALS=$File; CLOUDSDK_CONFIG=(Split-Path -Parent $File); CLOUDSDK_CORE_LOG_HTTP='false' }
    $original = @{}
    foreach ($variable in $overrides.Keys) { $original[$variable] = [Environment]::GetEnvironmentVariable($variable) }
    try {
        foreach ($variable in $overrides.Keys) { [Environment]::SetEnvironmentVariable($variable, $overrides[$variable]) }
        $access = & $gcloud auth application-default print-access-token --quiet --verbosity=error 2>$null
        if ($LASTEXITCODE -ne 0 -or @($access).Count -ne 1 -or !$access) { throw "La ADC de $Name no pudo generar un token." }
        try {
            $metadata = Invoke-WebRequest "https://firestore.googleapis.com/v1/projects/$FirebaseProject/databases/(default)" `
                -Headers @{ Authorization = "Bearer $access" } -TimeoutSec 12 -MaximumRedirection 0 -SkipHttpErrorCheck
        } catch { throw "No se pudo verificar Firestore con la ADC de $Name." }
        if ($metadata.StatusCode -ne 200) { throw "Firestore rechazó la comprobación de $Name (HTTP $($metadata.StatusCode))." }
    } finally {
        foreach ($variable in $original.Keys) { [Environment]::SetEnvironmentVariable($variable, $original[$variable]) }
    }
}

function Get-ManagedProcess([string]$Name) {
    $state = Join-Path $runtime "$Name.json"
    if (!(Test-Path -LiteralPath $state)) { return }
    $saved = Get-Content -LiteralPath $state -Raw | ConvertFrom-Json
    $process = Get-Process -Id $saved.pid -ErrorAction SilentlyContinue
    if ($process -and $process.StartTime.ToUniversalTime().Ticks -eq [long]$saved.started) { return $process }
}

function Start-ManagedProcess([string]$Name, [string]$Program, [string[]]$Arguments, [hashtable]$ProcessEnvironment) {
    if (Get-ManagedProcess $Name) { throw "$Name ya está activo." }
    if (!(Test-Path -LiteralPath $Program -PathType Leaf)) { throw "El ejecutable de $Name no está disponible." }
    $options = @{
        FilePath = $Program; ArgumentList = $Arguments; Environment = $ProcessEnvironment
        PassThru = $true; WindowStyle = 'Hidden'; WorkingDirectory = $root
        RedirectStandardOutput = (Join-Path $runtime "$Name.log"); RedirectStandardError = (Join-Path $runtime "$Name.err")
    }
    $process = Start-Process @options
    try {
        @{ pid = $process.Id; started = [string]$process.StartTime.ToUniversalTime().Ticks } |
            ConvertTo-Json -Compress | Set-Content -LiteralPath (Join-Path $runtime "$Name.json")
    } catch {
        if (!$process.HasExited) { Stop-Process -InputObject $process }
        throw
    }
    return $process
}

function Stop-ManagedProcess([string]$Name) {
    $process = Get-ManagedProcess $Name
    if ($process) {
        Stop-Process -InputObject $process
        if (!$process.WaitForExit(10000)) { throw "$Name no se detuvo." }
    }
    Remove-Item -LiteralPath (Join-Path $runtime "$Name.json") -ErrorAction SilentlyContinue
}

function Wait-HttpStatus([Diagnostics.Process]$Process, [string]$Uri, [int]$Status, [switch]$Cancellable) {
    for ($attempt = 0; $attempt -lt 60 -and !$Process.HasExited; $attempt++) {
        if ($Cancellable) { Assert-QuickStartNotCancelled }
        try {
            $response = Invoke-WebRequest $Uri -SkipHttpErrorCheck -TimeoutSec 2
            if ($response.StatusCode -eq $Status) { return $true }
        } catch {}
        Start-Sleep -Seconds 1
    }
    return $false
}

function Test-Origins {
    foreach ($name in @('projects','tasks')) {
        $process = Get-ManagedProcess $name
        if (!$process) { throw "$name no está activo." }
        $port = $origins[$name]
        $listeners = @(Get-NetTCPConnection -State Listen -OwningProcess $process.Id -ErrorAction SilentlyContinue)
        if ($listeners.Count -ne 1 -or $listeners[0].LocalAddress -ne '127.0.0.1' -or $listeners[0].LocalPort -ne $port) {
            throw "$name debe escuchar exclusivamente en su puerto de loopback."
        }
        $uri = "http://127.0.0.1:$port/api/v1/$name"
        foreach ($headers in @(@{}, @{ Authorization = 'Bearer invalid' })) {
            $response = Invoke-WebRequest $uri -Headers $headers -SkipHttpErrorCheck -MaximumRedirection 0 -TimeoutSec 30
            if ($response.StatusCode -ne 401 -or ($response.Headers['X-DeepSource-Service'] -join ',') -cne $name) {
                throw "Falló el control de identidad de $name."
            }
        }
        $audit = Get-Content -LiteralPath (Join-Path $runtime "$name.log") -Tail 60
        if (!($audit -match 'deepsource.security.audit.*status=401')) { throw "Falta el evento de auditoría de $name." }
        "$name loopback, autenticación y auditoría verificados."
    }
}

function Test-PublicRoute([uri]$Uri, [string]$Name) {
    try {
        $response = Invoke-WebRequest $Uri -SkipHttpErrorCheck -MaximumRedirection 0 -TimeoutSec 4
        return @{ Confirmed=($response.StatusCode -eq 401 -and ($response.Headers['X-DeepSource-Service'] -join ',') -ceq $Name)
            Result="HTTP $($response.StatusCode)" }
    } catch [Net.Http.HttpRequestException] {
        if ($_.Exception.HttpRequestError -ne [Net.Http.HttpRequestError]::NameResolutionError) { throw }
    }

    # A new Quick Tunnel can be visible in public DNS while the Windows resolver still caches NXDOMAIN.
    $dns = Invoke-RestMethod ('https://cloudflare-dns.com/dns-query?type=A&name=' + [uri]::EscapeDataString($Uri.Host)) `
        -Headers @{ Accept='application/dns-json' } -MaximumRedirection 0 -TimeoutSec 5
    $curl = (Get-Command curl.exe -CommandType Application | Select-Object -First 1).Source
    $last = 'DNS público sin respuesta IPv4'
    foreach ($record in @($dns.Answer | Where-Object { $_.type -eq 1 -and $_.name.TrimEnd('.') -ieq $Uri.Host })) {
        $address = $null
        if (![Net.IPAddress]::TryParse($record.data, [ref]$address) -or $address.AddressFamily -ne 'InterNetwork' -or
            $address.ToString() -match '^(?:0\.|10\.|127\.|169\.254\.|172\.(?:1[6-9]|2\d|3[01])\.|192\.168\.)') { continue }
        # The URL keeps the hostname so curl verifies the original TLS certificate and sets SNI.
        $target = '{0}:443:{1}' -f $Uri.Host, $address
        $raw = & $curl --disable --noproxy '*' --proto '=https' --silent --max-time 6 --resolve $target `
            --dump-header '-' --output NUL --write-out '%{http_code}' $Uri.AbsoluteUri 2>$null
        $last = if ($LASTEXITCODE -eq 0) { 'HTTP ' + @($raw)[-1] } else { "curl $LASTEXITCODE" }
        if ($last -ceq 'HTTP 401' -and (@($raw | Where-Object { $_ -match '^x-deepsource-service\s*:' }) -join '').Trim() -imatch ('^x-deepsource-service:\s*' + $Name + '$')) {
            return @{ Confirmed=$true; Result='HTTP 401 mediante DNS público' }
        }
    }
    return @{ Confirmed=$false; Result=$last }
}

function Get-QuickRoutes {
    $pair = @{}
    foreach ($name in @('projects','tasks')) {
        $quick = "quick-$name"
        $process = Get-ManagedProcess $quick
        if (!$process) { throw "El Quick Tunnel de $name no está activo." }
        $entries = (Get-Content -LiteralPath (Join-Path $runtime "$quick.err"),(Join-Path $runtime "$quick.log") -Raw) -join "`n"
        $match = [regex]::Match($entries, 'https://[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.trycloudflare\.com(?=\s|\||$)')
        if (!$match.Success) { throw "No se encontró la URL emitida por el conector de $name." }
        $url = $match.Value + '/'
        $verified = $false
        $probeDeadline = [Diagnostics.Stopwatch]::StartNew()
        $lastResult = 'sin respuesta'
        while ($probeDeadline.Elapsed.TotalSeconds -lt 80 -and !$process.HasExited) {
            Assert-QuickStartNotCancelled
            try {
                $response = Test-PublicRoute ($url + "api/v1/$name") $name
                $lastResult = $response.Result
                if ($response.Confirmed) {
                    $verified = $true
                    break
                }
            } catch { $lastResult = $_.Exception.GetType().Name }
            Start-Sleep -Seconds 3
        }
        if (!$verified) {
            throw "El origen HTTPS de $name no devolvió la respuesta esperada ($lastResult)."
        }
        $pair["${name}_base_url"] = $url
    }
    return $pair
}

function Assert-QuickStartNotCancelled {
    if ($SupervisorOwner -and (Test-Path -LiteralPath (Join-Path $runtime "cancel-$SupervisorOwner"))) {
        throw [OperationCanceledException]::new('Se canceló el aprovisionamiento de Quick Tunnels.')
    }
}

function Get-QuickRetryAfterSeconds([string]$ConnectorOutput, [DateTimeOffset]$Now) {
    $seconds = 0.0
    $headers = [regex]::Matches($ConnectorOutput, '(?i)\bRetry-After["'']?\s*[:=]\s*["'']?(?<value>\d+|[a-z]{3},[^\r\n"'']+? GMT)\b')
    foreach ($header in $headers) {
        $value = $header.Groups['value'].Value
        if ($value -match '^\d+$') {
            $seconds = [Math]::Max($seconds, [double]::Parse($value, [Globalization.CultureInfo]::InvariantCulture))
        } else {
            $parsed = $null
            if ([Net.Http.Headers.RetryConditionHeaderValue]::TryParse($value, [ref]$parsed) -and $parsed.Date) {
                $seconds = [Math]::Max($seconds, [Math]::Ceiling(($parsed.Date - $Now).TotalSeconds))
            }
        }
    }
    return $seconds
}

function Wait-QuickStartDelay([double]$Seconds, $ProjectsProcess) {
    $clock = [Diagnostics.Stopwatch]::StartNew()
    while ($true) {
        Assert-QuickStartNotCancelled
        if ($ProjectsProcess -and $ProjectsProcess.HasExited) { throw 'El Quick Tunnel de Projects se detuvo durante la espera.' }
        $remaining = $Seconds - $clock.Elapsed.TotalSeconds
        if ($remaining -le 0) { return }
        Start-Sleep -Milliseconds ([int][Math]::Ceiling([Math]::Min(2000, $remaining * 1000)))
    }
}

function Start-QuickConnector([string]$Name, [string]$Connector, [hashtable]$Child, $ProjectsProcess) {
    $maxAttempts = 4
    $quick = "quick-$Name"
    $port = $metrics[$Name]
    $arguments = @('tunnel','--no-autoupdate','--metrics',"127.0.0.1:$port",'--url',"http://127.0.0.1:$($origins[$Name])")
    for ($attempt = 1; $attempt -le $maxAttempts; $attempt++) {
        Assert-QuickStartNotCancelled
        if ($ProjectsProcess) {
            if ($ProjectsProcess.HasExited) { throw 'El Quick Tunnel de Projects ya no está activo.' }
            $ready = Invoke-WebRequest "http://127.0.0.1:$($metrics.projects)/ready" -SkipHttpErrorCheck -MaximumRedirection 0 -TimeoutSec 2
            if ($ready.StatusCode -ne 200) { throw 'El Quick Tunnel de Projects dejó de estar disponible.' }
        }
        Write-Host "Aprovisionando Quick Tunnel de $Name (intento $attempt/$maxAttempts)."
        $process = Start-ManagedProcess $quick $Connector $arguments $Child
        if (Wait-HttpStatus $process "http://127.0.0.1:$port/ready" 200 -Cancellable) {
            Write-Host "Quick Tunnel de $Name operativo (intento $attempt/$maxAttempts)."
            return $process
        }
        $paths = @("$quick.err", "$quick.log") | ForEach-Object { Join-Path $runtime $_ }
        $output = (Get-Content -LiteralPath $paths -Tail 30 -ErrorAction SilentlyContinue) -join "`n"
        if ($output -notmatch '(?i)\bquick tunnel provisioning failed with status 429\b|Error unmarshaling QuickTunnel response[^\r\n]*status_code["=: ]+429\b') {
            throw "Quick Tunnel no disponible para $Name. Revisa sus logs locales."
        }
        if ($attempt -eq $maxAttempts) {
            $message = "Cloudflare mantiene el HTTP 429 para $Name. Se agotaron los $maxAttempts intentos. La sesión se detendrá."
            Write-Warning $message
            throw [InvalidOperationException]::new($message)
        }
        $retryAfter = Get-QuickRetryAfterSeconds $output ([DateTimeOffset]::UtcNow)
        if ($retryAfter -gt 600) {
            $message = "Cloudflare limitó $Name (HTTP 429, intento $attempt/$maxAttempts). Retry-After indica $retryAfter s. La sesión se detendrá sin reintentar antes de ese plazo."
            Write-Warning $message
            throw [InvalidOperationException]::new($message)
        }
        Stop-ManagedProcess $quick
        $delay = [Math]::Max(30 * [Math]::Pow(2, $attempt - 1), $retryAfter)
        $hint = if ($retryAfter -gt 0) { " Retry-After: $retryAfter s." } else { '' }
        Write-Host "Cloudflare limitó $Name (HTTP 429, intento $attempt/$maxAttempts).$hint Próximo intento en $delay s."
        Wait-QuickStartDelay $delay $ProjectsProcess
    }
}

function Start-QuickTunnelPair([string]$Connector, [hashtable]$Child) {
    $verified = $false
    try {
        $projectsTunnel = Start-QuickConnector projects $Connector $Child
        Write-Host "Projects operativo. Esperando $QuickTunnelDelaySeconds s antes de aprovisionar Tasks. Puedes cancelar con Ctrl+C o con Stop desde otra terminal."
        Wait-QuickStartDelay $QuickTunnelDelaySeconds $projectsTunnel
        $null = Start-QuickConnector tasks $Connector $Child $projectsTunnel
        Assert-QuickStartNotCancelled
        $pair = Get-QuickRoutes
        Assert-QuickStartNotCancelled
        $verified = $true
        return $pair
    } finally {
        if (!$verified) { foreach ($name in $quickNames) { Stop-ManagedProcess $name } }
    }
}

try {
    switch ($Action) {
        Start {
            if ($FirebaseProject -notmatch '^[a-z][a-z0-9-]{4,28}[a-z0-9]$' -or $FirebaseProject.StartsWith('demo-')) {
                throw 'Declara un proyecto Firebase real.'
            }
            if ($FirebaseAppId -notmatch '^1:[0-9]+:android:[a-f0-9]+$') { throw 'Declara el App ID Android registrado.' }
            if ((@('projects','tasks') + $quickNames) | Where-Object { Get-ManagedProcess $_ }) { throw 'La instancia gestionada ya está activa.' }
            if (Get-NetTCPConnection -State Listen -LocalPort 8081,8082 -ErrorAction SilentlyContinue) { throw 'Los puertos de origen deben estar libres.' }
            $java = (Get-Command java.exe -CommandType Application | Select-Object -First 1).Source
            $adc = @{}
            foreach ($name in @('projects','tasks')) {
                $path = Resolve-PrivateFile (Join-Path $AdcDirectory "$name/application_default_credentials.json")
                try { $descriptor = Get-Content -LiteralPath $path -Raw | ConvertFrom-Json }
                catch { throw "La ADC de $name no se pudo leer como JSON." }
                $expected = "/serviceAccounts/deepsource-$name@$FirebaseProject.iam.gserviceaccount.com" + ':generateAccessToken'
                if ($descriptor.type -ne 'impersonated_service_account' -or
                    [string]$descriptor.service_account_impersonation_url -cne "https://iamcredentials.googleapis.com/v1/projects/-$expected") {
                    throw "El ADC de $name debe suplantar su propia cuenta de servicio."
                }
                $adc[$name] = $path
                $null = Resolve-Path -LiteralPath (Join-Path $root "backend/$name/build/libs/$name.jar")
            }
            foreach ($name in @('projects','tasks')) { Test-ServiceCredentials $name $adc[$name] }
            $child = @{
                FIREBASE_PROJECT_ID = $FirebaseProject; DS_APP_CHECK_MODE = 'observe'; DS_APP_CHECK_APP_IDS = $FirebaseAppId
                DS_APP_CHECK_PHYSICAL_APK_VERIFIED = 'false'; DS_FCM_ENABLED = $EnableFcm.IsPresent.ToString().ToLowerInvariant()
                FIREBASE_AUTH_EMULATOR_HOST = $null; FIRESTORE_EMULATOR_HOST = $null; GOOGLE_CLOUD_QUOTA_PROJECT = $null
                TUNNEL_TOKEN = $null; TUNNEL_TOKEN_FILE = $null
            }
            Get-ChildItem Env: | Where-Object Name -match '^(SPRING_|SERVER_|DS_RATE_LIMIT_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$)' |
                ForEach-Object { $child[$_.Name] = $null }
            try {
                foreach ($name in @('projects','tasks')) {
                    $port = $origins[$name]
                    $child.GOOGLE_APPLICATION_CREDENTIALS = $adc[$name]
                    $jar = Join-Path $root "backend/$name/build/libs/$name.jar"
                    $arguments = @('-jar', ('"{0}"' -f $jar), '--server.address=127.0.0.1', "--server.port=$port", '--server.forward-headers-strategy=none')
                    $process = Start-ManagedProcess $name $java $arguments $child
                    if (!(Wait-HttpStatus $process "http://127.0.0.1:$port/api/v1/$name" 401)) {
                        throw "$name no inició. Revisa sus logs locales."
                    }
                }
                Test-Origins
            } catch {
                Stop-ManagedProcess tasks
                Stop-ManagedProcess projects
                throw
            }
        }
        Check { Test-Origins }
        Quick {
            Test-Origins
            if ($quickNames | Where-Object { Get-ManagedProcess $_ }) { throw 'Ya existe un Quick Tunnel gestionado.' }
            foreach ($file in @('config.yml','config.yaml')) {
                if (Test-Path -LiteralPath (Join-Path ([Environment]::GetFolderPath('UserProfile')) ".cloudflared/$file")) {
                    throw 'Cloudflare Quick Tunnel requiere un perfil sin configuración de túnel gestionado.'
                }
            }
            $connector = (Get-Command cloudflared.exe -CommandType Application | Select-Object -First 1).Source
            if (Get-NetTCPConnection -State Listen -LocalPort 20241,20242 -ErrorAction SilentlyContinue) { throw 'Los puertos de diagnóstico están ocupados.' }
            $child = @{ GOOGLE_APPLICATION_CREDENTIALS=$null; CLOUDSDK_CONFIG=$null }
            Get-ChildItem Env: | Where-Object Name -match '^TUNNEL_' | ForEach-Object { $child[$_.Name] = $null }
            Start-QuickTunnelPair $connector $child | ConvertTo-Json
        }
        Routes { Get-QuickRoutes | ConvertTo-Json }
        Status { foreach ($name in (@('projects','tasks') + $quickNames)) { if (Get-ManagedProcess $name) { $name } } }
        Health {
            foreach ($name in @('projects','tasks')) {
                try {
                    $edge = Invoke-WebRequest "http://127.0.0.1:$($metrics[$name])/ready" -SkipHttpErrorCheck -TimeoutSec 2
                    $local = Invoke-WebRequest "http://127.0.0.1:$($origins[$name])/api/v1/$name" -SkipHttpErrorCheck -TimeoutSec 2
                    if ($edge.StatusCode -ne 200 -or $local.StatusCode -ne 401 -or ($local.Headers['X-DeepSource-Service'] -join ',') -cne $name) { return $false }
                } catch { return $false }
            }
            return $true
        }
        Stop {
            $failed = @()
            foreach ($name in ($quickNames + @('tasks','projects'))) {
                try { Stop-ManagedProcess $name } catch { $failed += $name }
            }
            if ($failed) { throw "No se pudieron detener estos procesos gestionados: $($failed -join ', ')." }
            'Procesos gestionados detenidos.'
        }
    }
} finally {
    $lock.Dispose()
}
