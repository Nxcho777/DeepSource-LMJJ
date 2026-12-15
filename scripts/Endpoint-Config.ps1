#requires -Version 7.4
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Init','Lease','Revoke')][string]$Action,
    [Alias('Project')][string]$FirebaseProjectId = 'deepsource-eft',
    [string]$KeyDirectory = (Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'DeepSource/endpoint-signing'),
    [ValidateRange(5,120)][int]$Minutes = 60,
    [ValidateRange(1,365)][int]$CloudRunDays = 365,
    [string]$CloudRunEndpointsFile,
    [string]$HostingProjectId
)

$ErrorActionPreference = 'Stop'
if ([bool]$CloudRunEndpointsFile -ne [bool]$HostingProjectId) {
    throw 'Indica -CloudRunEndpointsFile y -HostingProjectId juntos.'
}
if ($PSBoundParameters.ContainsKey('CloudRunDays') -and !$CloudRunEndpointsFile) {
    throw 'CloudRunDays solo se usa para el par autorizado de Cloud Run.'
}
if ($PSBoundParameters.ContainsKey('Minutes') -and $PSBoundParameters.ContainsKey('CloudRunDays')) {
    throw 'Selecciona solo Minutes o CloudRunDays.'
}
$root = Split-Path -Parent $PSScriptRoot
$directory = [IO.Path]::GetFullPath($KeyDirectory)
$relative = [IO.Path]::GetRelativePath($root, $directory)
if (!$relative.StartsWith('..\') -and ![IO.Path]::IsPathRooted($relative)) { throw 'Guarda la clave fuera del repositorio.' }
if ($FirebaseProjectId -cnotmatch '^[a-z][a-z0-9-]{4,28}[a-z0-9]$' -or $FirebaseProjectId.StartsWith('demo-')) { throw 'Especifica el proyecto Firebase real.' }
$projects = $tasks = ''
if ($CloudRunEndpointsFile) {
    if ($Action -ne 'Lease') { throw 'La lista de Cloud Run se usa únicamente al emitir un lease.' }
    Import-Module (Join-Path $PSScriptRoot 'CloudRunEndpoints.psm1')
    $routes = Read-DeepSourceCloudRunEndpoints -Path $CloudRunEndpointsFile -FirebaseProjectId $FirebaseProjectId -HostingProjectId $HostingProjectId
    $projects = $routes['projects_base_url']
    $tasks = $routes['tasks_base_url']
} elseif ($Action -eq 'Lease') {
    $routes = & (Join-Path $PSScriptRoot 'Production.ps1') Routes | ConvertFrom-Json
    $projects = [string]$routes.projects_base_url
    $tasks = [string]$routes.tasks_base_url
    $pattern = '\Ahttps://[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.trycloudflare\.com/\z'
    if ($projects -cnotmatch $pattern -or $tasks -cnotmatch $pattern -or $projects -ceq $tasks) { throw 'Los orígenes del túnel son inválidos.' }
}
$keyFile = Join-Path $directory 'private.clixml'
$publicFile = Join-Path $directory 'public.txt'
$key = if ($Action -eq 'Init') {
    [Security.Cryptography.ECDsa]::Create([Security.Cryptography.ECCurve+NamedCurves]::nistP256)
} else {
    [Security.Cryptography.ECDsa]::Create()
}
try {
    if ($Action -eq 'Init') {
        if ((Test-Path -LiteralPath $keyFile) -or (Test-Path -LiteralPath $publicFile)) { throw 'La clave ya fue aprovisionada.' }
        New-Item -ItemType Directory -Path $directory -Force | Out-Null
        $bytes = $key.ExportPkcs8PrivateKey()
        try {
            $secret = ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
            try {
                $protected = ConvertFrom-SecureString $secret
                # CreateNew preserves the original key if two operators initialize concurrently.
                $stream = [IO.File]::Open($keyFile, 'CreateNew', 'Write', 'None')
                try {
                    $encrypted = [Text.Encoding]::UTF8.GetBytes($protected)
                    $stream.Write($encrypted, 0, $encrypted.Length)
                } finally { $stream.Dispose() }
            } finally { $secret.Dispose() }
        } finally { [Array]::Clear($bytes, 0, $bytes.Length) }
        [IO.File]::WriteAllText($publicFile, [Convert]::ToBase64String($key.ExportSubjectPublicKeyInfo()))
        "Clave pública para Build-Release.ps1: $publicFile"
        return
    }

    $secret = ConvertTo-SecureString ([IO.File]::ReadAllText($keyFile))
    try {
        $bytes = [Convert]::FromBase64String([Net.NetworkCredential]::new('', $secret).Password)
        try {
            $consumed = 0
            $key.ImportPkcs8PrivateKey($bytes, [ref]$consumed)
            if ($consumed -ne $bytes.Length) { throw 'Clave privada inválida.' }
        } finally { [Array]::Clear($bytes, 0, $bytes.Length) }
    } finally { $secret.Dispose() }

    $now = [DateTimeOffset]::UtcNow
    $issued = $now.ToUnixTimeMilliseconds().ToString([Globalization.CultureInfo]::InvariantCulture)
    $expiry = if ($CloudRunEndpointsFile -and !$PSBoundParameters.ContainsKey('Minutes')) {
        $now.AddDays($CloudRunDays)
    } else {
        $now.AddMinutes($Minutes)
    }
    $expires = $expiry.ToUnixTimeMilliseconds().ToString([Globalization.CultureInfo]::InvariantCulture)
    $statement = @('deepsource-endpoints-v1', $FirebaseProjectId, $issued, $expires, $projects, $tasks) -join "`n"
    $signature = $key.SignData([Text.Encoding]::UTF8.GetBytes($statement), [Security.Cryptography.HashAlgorithmName]::SHA256,
        [Security.Cryptography.DSASignatureFormat]::Rfc3279DerSequence)
    [ordered]@{
        projects_base_url = $projects
        tasks_base_url = $tasks
        backend_endpoint_lease = "$issued.$expires.$([Convert]::ToBase64String($signature))"
    } | ConvertTo-Json
} finally { $key.Dispose() }
