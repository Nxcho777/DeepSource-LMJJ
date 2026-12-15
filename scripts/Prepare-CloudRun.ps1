#requires -Version 7.5
[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('(?-i:\A[a-z][a-z0-9-]{4,28}[a-z0-9]\z)')]
    [string]$HostingProjectId,
    [Parameter(Mandatory)]
    [ValidatePattern('(?-i:\A[a-z][a-z0-9-]{4,28}[a-z0-9]\z)')]
    [string]$FirebaseProjectId,
    [Parameter(Mandatory)]
    [ValidatePattern('^1:[0-9]+:android:[0-9a-f]+$')]
    [string]$FirebaseAppId,
    [Parameter(Mandatory)]
    [string]$ProjectsImage,
    [Parameter(Mandatory)]
    [string]$TasksImage,
    [string]$OutputDirectory = (Join-Path $PSScriptRoot '../build/cloud-run/plan')
)

$ErrorActionPreference = 'Stop'
if ($HostingProjectId.StartsWith('demo-') -or $FirebaseProjectId.StartsWith('demo-')) {
    throw 'El proyecto demo pertenece a Emulator Suite.'
}
if ($HostingProjectId -eq $FirebaseProjectId) { throw 'Usa proyectos distintos para alojamiento y Firebase.' }

$region = 'southamerica-west1'
$registry = "${region}-docker.pkg.dev/$HostingProjectId"
$imagePattern = '^' + [regex]::Escape($registry) + '/[a-z][a-z0-9-]*/(?<name>[a-z-]+)@sha256:[a-f0-9]{64}$'
$images = [ordered]@{ projects = $ProjectsImage; tasks = $TasksImage }
foreach ($name in $images.Keys) {
    if ($images[$name] -cnotmatch $imagePattern -or $Matches.name -cne "deepsource-$name") {
        throw "Usa una imagen deepsource-$name del Artifact Registry $registry referenciada por digest SHA-256."
    }
}

$output = (New-Item -ItemType Directory -Force -Path $OutputDirectory).FullName
$authPermissions = @('firebaseauth.users.get')
$firestorePermissions = @(
    'datastore.databases.get', 'datastore.entities.get', 'datastore.entities.list',
    'datastore.entities.create', 'datastore.entities.update'
)
$identities = foreach ($name in $images.Keys) {
    $service = "deepsource-$name"
    $identity = "deepsource-run-$name@$HostingProjectId.iam.gserviceaccount.com"
    $manifest = [ordered]@{
        apiVersion = 'serving.knative.dev/v1'
        kind = 'Service'
        metadata = [ordered]@{
            name = $service
            annotations = [ordered]@{
                'run.googleapis.com/ingress' = 'all'
                'run.googleapis.com/invoker-iam-disabled' = 'true'
                'run.googleapis.com/minScale' = '0'
                'run.googleapis.com/maxScale' = '1'
            }
        }
        spec = [ordered]@{
            template = [ordered]@{
                metadata = @{ annotations = [ordered]@{
                    'autoscaling.knative.dev/maxScale' = '1'
                    # WorkspacePush processes FCM events asynchronously after the response.
                    'run.googleapis.com/cpu-throttling' = 'false'
                    'run.googleapis.com/startup-cpu-boost' = 'false'
                } }
                spec = [ordered]@{
                    serviceAccountName = $identity
                    containerConcurrency = 8
                    timeoutSeconds = 30
                    containers = @([ordered]@{
                        image = $images[$name]
                        ports = @(@{ containerPort = 8080 })
                        resources = @{ limits = @{ cpu = '1'; memory = '1Gi' } }
                        startupProbe = [ordered]@{
                            tcpSocket = @{ port = 8080 }
                            periodSeconds = 10
                            timeoutSeconds = 1
                            failureThreshold = 6
                        }
                        env = @(
                            @{ name = 'FIREBASE_PROJECT_ID'; value = $FirebaseProjectId }
                            @{ name = 'DS_APP_CHECK_MODE'; value = 'observe' }
                            @{ name = 'DS_APP_CHECK_APP_IDS'; value = $FirebaseAppId }
                            @{ name = 'DS_FCM_ENABLED'; value = 'true' }
                        )
                    })
                }
            }
            traffic = @(@{ latestRevision = $true; percent = 100 })
        }
    }
    $manifest | ConvertTo-Json -Depth 15 | Set-Content -LiteralPath (Join-Path $output "$name.service.yaml") -Encoding utf8

    $auth = $authPermissions
    $firestore = $firestorePermissions
    if ($name -eq 'projects') {
        $auth += 'firebaseauth.users.update'
        $firestore += 'datastore.entities.delete'
    }
    [ordered]@{
        service = $service
        serviceAccount = $identity
        auth = [ordered]@{
            roleId = "deepSourceRun_${name}_Auth"
            scope = "projects/$FirebaseProjectId"
            includedPermissions = $auth
        }
        firestore = [ordered]@{
            roleId = "deepSourceRun_${name}_Firestore"
            scope = "projects/$FirebaseProjectId"
            condition = "resource.name == 'projects/$FirebaseProjectId/databases/(default)'"
            includedPermissions = $firestore
        }
        fcm = [ordered]@{
            roleId = 'deepSourceRun_FcmSender'
            scope = "projects/$FirebaseProjectId"
            includedPermissions = @('cloudmessaging.messages.create')
        }
    }
}

$plan = [ordered]@{
    hostingProjectId = $HostingProjectId
    firebaseProjectId = $FirebaseProjectId
    region = $region
    identities = @($identities)
}
$plan | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $output 'iam-plan.json') -Encoding utf8
Write-Output "Plan local de Cloud Run e IAM generado en $output"
