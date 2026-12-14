#requires -Version 7.4
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Init','Lease','Revoke')][string]$Action,
    [string]$Project = 'deepsource-eft',
    [string]$KeyDirectory = (Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'DeepSource/endpoint-signing'),
    [ValidateRange(5,120)][int]$Minutes = 60
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$directory = [IO.Path]::GetFullPath($KeyDirectory)
$relative = [IO.Path]::GetRelativePath($root, $directory)
if (!$relative.StartsWith('..\') -and ![IO.Path]::IsPathRooted($relative)) { throw 'Guarda la clave fuera del repositorio.' }
if ($Project -notmatch '^[a-z][a-z0-9-]{4,28}[a-z0-9]$' -or $Project.StartsWith('demo-')) { throw 'Especifica el proyecto Firebase real.' }
$keyFile = Join-Path $directory 'private.clixml'
$publicFile = Join-Path $directory 'public.txt'
$key = [Security.Cryptography.ECDsa]::Create([Security.Cryptography.ECCurve+NamedCurves]::nistP256)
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

    $projects = $tasks = ''
    if ($Action -eq 'Lease') {
        $routes = & (Join-Path $PSScriptRoot 'Production.ps1') Routes | ConvertFrom-Json
        $projects = [string]$routes.projects_base_url
        $tasks = [string]$routes.tasks_base_url
        $pattern = '^https://[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.trycloudflare\.com/$'
        if ($projects -cnotmatch $pattern -or $tasks -cnotmatch $pattern -or $projects -eq $tasks) { throw 'Los orígenes del túnel son inválidos.' }
    }
    $now = [DateTimeOffset]::UtcNow
    $issued = $now.ToUnixTimeMilliseconds().ToString([Globalization.CultureInfo]::InvariantCulture)
    $expires = $now.AddMinutes($Minutes).ToUnixTimeMilliseconds().ToString([Globalization.CultureInfo]::InvariantCulture)
    $statement = @('deepsource-endpoints-v1', $Project, $issued, $expires, $projects, $tasks) -join "`n"
    $signature = $key.SignData([Text.Encoding]::UTF8.GetBytes($statement), [Security.Cryptography.HashAlgorithmName]::SHA256,
        [Security.Cryptography.DSASignatureFormat]::Rfc3279DerSequence)
    [ordered]@{
        projects_base_url = $projects
        tasks_base_url = $tasks
        backend_endpoint_lease = "$issued.$expires.$([Convert]::ToBase64String($signature))"
    } | ConvertTo-Json
} finally { $key.Dispose() }
