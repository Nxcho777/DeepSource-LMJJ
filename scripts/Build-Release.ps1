#requires -Version 7.4
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Keystore,
    [Parameter(Mandatory)][string]$KeyAlias,
    [Parameter(Mandatory)][string]$PreviousApk,
    [Parameter(Mandatory)][string]$EndpointPublicKeyFile,
    [string]$SigningCredentialFile,
    [string]$FirebaseConfig = (Join-Path (Split-Path -Parent $PSScriptRoot) 'app/google-services.json'),
    [switch]$EnableCrashlyticsCollection,
    [string]$CloudRunEndpointsFile,
    [string]$HostingProjectId
)

$ErrorActionPreference = 'Stop'
if ([bool]$CloudRunEndpointsFile -ne [bool]$HostingProjectId) {
    throw 'Indica -CloudRunEndpointsFile y -HostingProjectId juntos.'
}
$root = Split-Path -Parent $PSScriptRoot
$keystoreFile = (Resolve-Path -LiteralPath $Keystore).ProviderPath
$relative = [IO.Path]::GetRelativePath($root, $keystoreFile)
if (!$relative.StartsWith('..\') -and ![IO.Path]::IsPathRooted($relative)) { throw 'Guarda el JKS fuera del repositorio.' }
$signingCredential = $null
if ($SigningCredentialFile) {
    $credentialPath = (Resolve-Path -LiteralPath $SigningCredentialFile).ProviderPath
    $relative = [IO.Path]::GetRelativePath($root, $credentialPath)
    if (!$relative.StartsWith('..\') -and ![IO.Path]::IsPathRooted($relative)) { throw 'Guarda las credenciales de firma fuera del repositorio.' }
    try { $signingCredential = Import-Clixml -LiteralPath $credentialPath }
    catch { throw 'Windows no pudo abrir las credenciales cifradas de firma.' }
    if ($signingCredential -isnot [PSCredential] -or $signingCredential.UserName -cne $KeyAlias -or !$signingCredential.Password.Length) {
        throw 'Se esperaba una credencial cifrada con el alias y la contraseña compartida del almacén y de la clave.'
    }
}
$endpointPublicKey = (Get-Content -LiteralPath $EndpointPublicKeyFile -Raw).Trim()
$publicKeyBytes = [Convert]::FromBase64String($endpointPublicKey)
$verifyKey = [Security.Cryptography.ECDsa]::Create()
try {
    $consumed = 0
    $verifyKey.ImportSubjectPublicKeyInfo($publicKeyBytes, [ref]$consumed)
    if ($consumed -ne $publicKeyBytes.Length -or $verifyKey.ExportParameters($false).Curve.Oid.Value -ne '1.2.840.10045.3.1.7') {
        throw 'La clave pública de destinos debe usar P-256.'
    }
} finally { $verifyKey.Dispose() }

$firebase = Get-Content -LiteralPath $FirebaseConfig -Raw | ConvertFrom-Json
$app = @($firebase.client | Where-Object { $_.client_info.android_client_info.package_name -eq 'cl.duoc.deepsource' })
if ($app.Count -ne 1 -or $firebase.project_info.project_id -notmatch '^[a-z][a-z0-9-]{4,28}[a-z0-9]$' -or
    $firebase.project_info.project_id.StartsWith('demo-') -or !$app[0].api_key[0].current_key -or
    $app[0].client_info.mobilesdk_app_id -notmatch '^1:[0-9]+:android:[a-f0-9]+$') { throw 'Configuración Firebase Android inválida.' }
$cloudRun = @{}
if ($CloudRunEndpointsFile) {
    Import-Module (Join-Path $PSScriptRoot 'CloudRunEndpoints.psm1')
    $cloudRun = Read-DeepSourceCloudRunEndpoints -Path $CloudRunEndpointsFile `
        -FirebaseProjectId $firebase.project_info.project_id -HostingProjectId $HostingProjectId
}

$sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT) | Where-Object { $_ } | Select-Object -First 1
if (!$sdk) { throw 'Configura ANDROID_HOME con la ubicación del SDK.' }
$signer = Get-ChildItem -LiteralPath (Join-Path $sdk 'build-tools') -Directory |
    Where-Object Name -match '^\d+\.\d+\.\d+$' | Sort-Object { [version]$_.Name } -Descending |
    ForEach-Object { Join-Path $_.FullName 'apksigner.bat' } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (!$signer) { throw 'Instala Android SDK Build-Tools.' }

function Read-ApkSignature([string]$Path) {
    $result = & $signer verify --verbose --print-certs $Path
    if ($LASTEXITCODE -ne 0) { throw 'apksigner rechazó el APK.' }
    $digests = @($result | ForEach-Object { if ($_ -match '^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})$') { $Matches[1] } })
    if ($digests.Count -ne 1 -or !($result -match '^Verified using v2 scheme.*: true$')) { throw 'Se esperaba un firmante y una firma APK v2 válida.' }
    return $digests[0].ToLowerInvariant()
}

$previous = Read-ApkSignature (Resolve-Path -LiteralPath $PreviousApk).ProviderPath
$cert = New-TemporaryFile
$cloudRunArgs = @(
    "-PDS_RELEASE_CLOUD_RUN_PROJECTS_URL=$($cloudRun['projects_base_url'])"
    "-PDS_RELEASE_CLOUD_RUN_TASKS_URL=$($cloudRun['tasks_base_url'])"
)
$envValues = @{
    DS_RELEASE_STORE_FILE=$keystoreFile; DS_RELEASE_KEY_ALIAS=$KeyAlias
    DS_RELEASE_ENDPOINT_VERIFY_KEY=$endpointPublicKey
    DS_RELEASE_AUTH_PROJECT=$firebase.project_info.project_id; DS_RELEASE_AUTH_APP_ID=$app[0].client_info.mobilesdk_app_id
    DS_RELEASE_AUTH_API_KEY=$app[0].api_key[0].current_key; DS_CRASHLYTICS_BUILD='true'
    DS_RELEASE_CRASHLYTICS_COLLECTION=$EnableCrashlyticsCollection.IsPresent.ToString().ToLowerInvariant()
    DS_RELEASE_STORE_PASSWORD=$null; DS_RELEASE_KEY_PASSWORD=$null
}
$originalEnv = @{}
foreach ($name in $envValues.Keys) { $originalEnv[$name] = [Environment]::GetEnvironmentVariable($name) }
Push-Location $root
try {
    $storePassword = if ($signingCredential) { $signingCredential.Password } else { Read-Host 'Contraseña del JKS' -AsSecureString }
    $envValues.DS_RELEASE_STORE_PASSWORD = [System.Net.NetworkCredential]::new('', $storePassword).Password
    foreach ($name in $envValues.Keys) { [Environment]::SetEnvironmentVariable($name, $envValues[$name]) }
    $keytool = (Get-Command keytool.exe -CommandType Application | Select-Object -First 1).Source
    & $keytool -exportcert -keystore $keystoreFile -alias $KeyAlias '-storepass:env' DS_RELEASE_STORE_PASSWORD -file $cert.FullName
    if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $cert.FullName).Hash -ine $previous) {
        throw 'El certificado del alias no coincide con el APK anterior.'
    }
    $keyPassword = if (!$signingCredential) { Read-Host 'Contraseña del alias (Enter si coincide con la del JKS)' -AsSecureString }
    $env:DS_RELEASE_KEY_PASSWORD = if ($keyPassword.Length) { [System.Net.NetworkCredential]::new('', $keyPassword).Password } else { $env:DS_RELEASE_STORE_PASSWORD }
    & .\gradlew.bat --no-daemon --no-configuration-cache @cloudRunArgs :app:lintVitalRelease :app:assembleRelease
    if ($LASTEXITCODE -ne 0) { throw 'Falló la compilación release o lintVitalRelease.' }
    $apk = Join-Path $root 'app/build/outputs/apk/release/app-release.apk'
    if ((Read-ApkSignature $apk) -ne $previous) { throw 'El APK release no coincide con el certificado anterior.' }
    $resultDir = Join-Path $root 'build/release'
    New-Item -ItemType Directory -Path $resultDir -Force | Out-Null
    $artifact = Join-Path $resultDir 'DeepSource.apk'
    Copy-Item -LiteralPath $apk -Destination $artifact
    $hash = (Get-FileHash -LiteralPath $artifact).Hash.ToLowerInvariant()
    "$hash  DeepSource.apk" | Set-Content -LiteralPath (Join-Path $resultDir 'SHA256SUMS.txt') -Encoding ascii
    "APK verificado con apksigner y certificado original. SHA-256 $hash"
} finally {
    foreach ($name in $originalEnv.Keys) { [Environment]::SetEnvironmentVariable($name, $originalEnv[$name]) }
    Remove-Item -LiteralPath $cert.FullName -ErrorAction SilentlyContinue
    Pop-Location
}
