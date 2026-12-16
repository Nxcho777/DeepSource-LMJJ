# Aprovisionamiento de DeepSource en Cloud Run

Projects y Tasks están desplegados como servicios independientes en Santiago (`southamerica-west1`). La APK firmada 1.4.0 conecta con ambos servicios. El operador comprobó el registro de horas y la sincronización tras recuperar la conexión. FCM está habilitado en producción y el operador confirmó la recepción de avisos remotos en un dispositivo físico. El par exacto de Cloud Run puede firmarse por hasta 365 días. [Cloudflare](../RELEASE.md#arranque-operación-y-detención) sirve de respaldo y la [auditoría inicial](CLOUD_RUN_AUDIT.md) conserva la matriz EFT.

## Límite entre proyectos

| Proyecto | Responsabilidades |
| --- | --- |
| `deepsource-eft` | Firebase Spark sin facturación, Auth, Firestore `(default)` en Santiago, App Check, FCM de la app y Remote Config. Aquí se asignan los permisos de acceso a Firebase. |
| `project-88cc9b2f-c548-4b0d-b2b` | Proyecto de alojamiento con prueba gratuita activa según el operador. Aloja Cloud Run, Artifact Registry, las cuentas de ejecución y, si se autoriza, el publicador gestionado. |

Para repetir el aprovisionamiento, comprueba las políticas IAM efectivas, APIs y vigencia de facturación. Spark admite Auth, Firestore dentro de sus cuotas, FCM y Remote Config. Cloud Run usa facturación del proyecto de alojamiento. Mantén `deepsource-eft` sin vincular y conserva allí el registro Android existente. [Planes Firebase](https://firebase.google.com/docs/projects/billing/firebase-pricing-plans) · [Remote Config](https://firebase.google.com/docs/remote-config/pricing)

## Región, cuotas y gasto

- **Santiago.** Ejecutar ambos servicios junto a Firestore y Artifact Registry evita el trayecto habitual entre regiones y acerca la entrada a los usuarios en Chile. Santiago es Tier 2. El ahorro de cómputo de una región Tier 1 tiene poco peso en este piloto y dejaría el backend lejos de la base actual. Falta medir latencia real. En el piloto compara desde una red chilena la primera llamada tras escalar a cero y las llamadas calientes, tanto al `401` de Spring como al CRUD autenticado. Registra tiempo al primer byte, latencia del CRUD y errores. [Regiones Cloud Run](https://docs.cloud.google.com/run/docs/locations) · [Ubicación y latencia de Firestore](https://docs.cloud.google.com/firestore/native/docs/real-time_queries_at_scale)
- **Servicios.** La medición conservada en el archivo local `build/DeepSource-HTTP-eft-85d5e54.txt` proyecta unas 1.500 llamadas REST al mes entre ambos servicios. FCM se envía desde un ejecutor Java después de responder. El plan habilita CPU fuera de las solicitudes mediante facturación por instancia, mínimo cero y máximo uno por servicio y revisión. El nivel gratuito mensual compartido por cuenta equivale a 240.000 vCPU-s y 450.000 GiB-s a precio de referencia. Con 1 vCPU y 1 GiB por instancia, 240.000 vCPU-s equivalen a unas 66,7 horas-instancia de referencia entre ambos servicios. Las 16 sesiones mensuales de 10 minutos de esa estimación sumarían unas 13,3 horas-instancia si ambos servicios estuvieran activos durante cada sesión y siguieran 15 minutos en espera, antes de incluir solicitudes fuera de sesión. Mide el tiempo real del piloto y el uso del resto de la cuenta. Los sondeos y sincronizaciones dispersos pueden mantener instancias vivas. Revisa la salida a internet desde Santiago y posibles excesos temporales del máximo. [Precios Cloud Run](https://cloud.google.com/run/pricing) · [CPU en segundo plano](https://docs.cloud.google.com/run/docs/configuring/billing-settings) · [Escalado máximo](https://docs.cloud.google.com/run/docs/configuring/max-instances)
- **Datos y artefactos.** Firestore Standard ofrece una base elegible por proyecto con 1 GiB, 50.000 lecturas diarias, 20.000 escrituras y 20.000 borrados diarios. Las llamadas REST al backend y las operaciones Firestore se contabilizan por separado. Artifact Registry ofrece 0,5 GiB-mes por cuenta y cobra aproximadamente USD 0,10 por GiB-mes adicional. Las dos imágenes sumaron 164,7 MiB de capas OCI únicas en local. Confirma el uso real del registro y el cupo compartido antes de estimar el saldo. Conserva las versiones activas y la última apta para reversión. [Firestore](https://docs.cloud.google.com/firestore/quotas#free-quota) · [Artifact Registry](https://cloud.google.com/artifact-registry/pricing)
- **Facturación.** Vigila consumo y crédito del alojamiento, además del presupuesto de USD 1. La prueba termina al agotar el crédito o vencer el plazo. Si no se autoriza una cuenta de pago, los recursos de alojamiento se detienen. Las alertas ordinarias no limitan el gasto. Las firmas de hasta 365 días usan el publicador local existente, fuera del camino de cada solicitud. [Prueba gratuita](https://docs.cloud.google.com/free/docs/free-cloud-features) · [Presupuestos](https://docs.cloud.google.com/billing/docs/how-to/budgets)

## Imágenes y pruebas locales

Estos comandos se ejecutan desde la raíz con PowerShell 7.5, JDK 17 y Docker en modo Linux.

```powershell
./scripts/Build-CloudRunImages.ps1
./scripts/Test-CloudRunPreparation.ps1 -CheckImages
```

El primer comando compila los `bootJar` y etiqueta `deepsource-projects:local` y `deepsource-tasks:local`. Admite `-Service projects` o `-Service tasks`. Con `-Offline`, Gradle usa su caché y Docker requiere la base `linux/amd64` local. Para una compilación trazable, pasa `-JavaImage` con el digest de la base Java 17 revisada. El contexto contiene solo el JAR del servicio y la receta. Spring Boot separa las dependencias y el código en capas reutilizables. En la prueba local, las dos imágenes compartieron ocho capas y la suma de capas OCI únicas fue de 164,7 MiB. La imagen ejecuta Java como UID 10001, escucha en `0.0.0.0` y toma `PORT`, con 8080 como valor de la imagen. [Dockerfile](../backend/Dockerfile) · [Capas de Spring Boot](https://docs.spring.io/spring-boot/reference/packaging/container-images/dockerfiles.html) · [Contrato de Cloud Run](https://docs.cloud.google.com/run/docs/container-contract)

Ejecuta `./scripts/Test-CloudRunPreparation.ps1` para comprobar los manifiestos con los dos IDs y artefactos simulados. `-CheckImages` también arranca ambas imágenes sin red y verifica la interfaz de escucha, un `PORT` distinto de 8080 y la respuesta `401` de Spring. Los JAR locales y Firebase Emulator Suite conservan la [configuración del README](../README.md#entorno-local).

## Aprovisionamiento y despliegue con autorización explícita

### 1. Confirmar cuenta, vinculación y APIs

Ejecuta desde la raíz con PowerShell y una cuenta humana de operación. `gcloud.cmd auth login` requiere intervención del titular. Usa proyectos explícitos en los comandos y deja las ADC de ejecución separadas de la sesión del operador.

```powershell
$firebaseProject = 'deepsource-eft'
$hostingProject = 'project-88cc9b2f-c548-4b0d-b2b'
$region = 'southamerica-west1'
$repo = 'deepsource-backend'
$deployer = 'user:CORREO_DEL_OPERADOR_AUTORIZADO'
$billing = 'ID_DE_LA_CUENTA_APROBADA'
$hostingNumber = gcloud.cmd projects describe $hostingProject --format='value(projectNumber)'
if ($LASTEXITCODE -or $hostingNumber -notmatch '^[1-9][0-9]+$') { throw 'No se pudo confirmar el número del alojamiento.' }
gcloud.cmd billing projects describe $hostingProject --format='value(billingEnabled)'
gcloud.cmd billing projects describe $firebaseProject --format='value(billingEnabled)'
gcloud.cmd services list --enabled --project=$hostingProject
gcloud.cmd services list --enabled --project=$firebaseProject
gcloud.cmd org-policies describe run.managed.requireInvokerIam --effective --project=$hostingProject
```

Espera `True` para alojamiento y `False` para Firebase. Si la API de facturación no permite leer el estado, compruébalo en las consolas antes de continuar. Si la política efectiva exige IAM de invocador, detén el despliegue y acuerda una entrada compatible con Firebase Auth. En Firebase verifica `identitytoolkit.googleapis.com`, `firestore.googleapis.com`, `firebaseremoteconfig.googleapis.com` y `fcm.googleapis.com`. Si falta FCM en el destino, habilítalo allí con `gcloud.cmd services enable fcm.googleapis.com --project=$firebaseProject` tras autorización. [Invocación pública](https://docs.cloud.google.com/run/docs/securing/managing-access) · [FCM entre proyectos](https://firebase.google.com/docs/cloud-messaging/send/admin-sdk#authorize_a_service_account_from_a_different_project)

```powershell
gcloud.cmd services enable run.googleapis.com artifactregistry.googleapis.com identitytoolkit.googleapis.com `
  firestore.googleapis.com fcm.googleapis.com --project=$hostingProject
gcloud.cmd billing budgets create --billing-account=$billing --display-name='DeepSource EFT' `
  --budget-amount=1USD --filter-projects="projects/$hostingNumber" --threshold-rule=percent=0.50 --threshold-rule=percent=1.00
```

Si la CLI de presupuestos falla por API o moneda, crea el equivalente en Facturación → Presupuestos y alertas. Confirma el filtro de alojamiento, el costo real neto y los destinatarios. [Comando de presupuestos](https://docs.cloud.google.com/sdk/gcloud/reference/billing/budgets/create)

**Diagnóstico del 401.** Un GET sin token debe devolver `401` con `X-DeepSource-Service` y confirma la llegada a Spring. Con un ID token válido y una cuenta habilitada y verificada, ese resultado ya indica un problema. En el despliegue actual, el operador lo resolvió habilitando **Identity Toolkit y Firestore también en el alojamiento**. Confirma esas APIs en ambos proyectos, `FIREBASE_PROJECT_ID=deepsource-eft`, la identidad ADC de la revisión y los permisos en Firebase antes de cambiar autorización o la configuración de Android. La sonda sin token no verifica el acceso de ADC a Firebase. [Habilitación de APIs](https://docs.cloud.google.com/service-usage/docs/enable-disable) · [ADC de Cloud Run](https://docs.cloud.google.com/run/docs/securing/service-identity)

### 2. Publicar las imágenes locales y fijar sus digests

Usa el repositorio regional `deepsource-backend`. Comprueba su existencia con `gcloud.cmd artifacts repositories describe $repo --location=$region --project=$hostingProject`. Solo ante `NOT_FOUND` y con autorización, ejecuta `gcloud.cmd artifacts repositories create $repo --repository-format=docker --location=$region --project=$hostingProject`. El operador de imágenes necesita `roles/artifactregistry.writer` en ese repositorio. Mantén el despliegue en la misma región y usa las imágenes Linux ya validadas.

```powershell
$hostName = "$region-docker.pkg.dev"
$registry = "$hostName/$hostingProject/$repo"
$tag = 'release-1.2.0-eft'
gcloud.cmd auth configure-docker $hostName
if ($LASTEXITCODE) { throw 'No se pudo configurar Docker para el registro.' }
$images = @{}
foreach ($service in 'projects','tasks') {
    $image = "$registry/deepsource-$service"
    docker tag "deepsource-${service}:local" "${image}:$tag"
    if ($LASTEXITCODE) { throw "Falta la imagen local de $service." }
    docker push "${image}:$tag"
    if ($LASTEXITCODE) { throw "Falló la publicación de $service." }
    $digest = gcloud.cmd artifacts docker images describe "${image}:$tag" --project=$hostingProject --format='value(image_summary.digest)'
    if ($LASTEXITCODE -or $digest -notmatch '^sha256:[0-9a-f]{64}$') { throw "Digest no confirmado para $service." }
    $images[$service] = "$image@$digest"
}
```

Usa un tag nuevo por entrega. Conserva tags `release-` para imágenes activas y `rollback-` para las anteriores verificadas. Retira tags de versiones que ya no se usen tras revisar qué digests refieren las revisiones. Para limpiar, guarda en un archivo local el JSON siguiente y ejecuta `gcloud.cmd artifacts repositories set-cleanup-policies $repo --location=$region --project=$hostingProject --policy=<archivo.json> --dry-run` con autorización para modificar el repositorio. Revisa la simulación antes de cambiar `--dry-run` por `--no-dry-run`. [Referencias por digest](https://docs.cloud.google.com/kubernetes-engine/docs/concepts/about-container-images) · [Políticas de limpieza](https://docs.cloud.google.com/artifact-registry/docs/repositories/cleanup-policy)

```json
[
  {"name":"conservar-activas-y-respaldo","action":{"type":"Keep"},"condition":{"tagState":"tagged","tagPrefixes":["release-","rollback-"]}},
  {"name":"conservar-dos-por-imagen","action":{"type":"Keep"},"mostRecentVersions":{"keepCount":2}},
  {"name":"borrar-sin-tag-antiguas","action":{"type":"Delete"},"condition":{"tagState":"untagged","olderThan":"14d"}}
]
```

### 3. Preparar el plan local y aplicar IAM mínimo

El generador usa digests del alojamiento, adjunta identidades de ese mismo proyecto y configura Auth, App Check, Firestore y FCM para Firebase. Extrae el App ID público de la configuración local. Las credenciales salen de ADC mediante el servidor de metadatos de Cloud Run. Conserva las identidades existentes de Cloudflare. [ADC en Cloud Run](https://docs.cloud.google.com/run/docs/securing/service-identity) · [IAM por base de datos](https://docs.cloud.google.com/firestore/native/docs/manage-databases#configure_per-database_access_permissions)

```powershell
$firebase = Get-Content -Raw app/google-services.json | ConvertFrom-Json
$android = @($firebase.client | Where-Object { $_.client_info.android_client_info.package_name -ceq 'cl.duoc.deepsource' })
if ($firebase.project_info.project_id -cne $firebaseProject -or $android.Count -ne 1) { throw 'Configuración Firebase no verificada.' }
./scripts/Prepare-CloudRun.ps1 -HostingProjectId $hostingProject -FirebaseProjectId $firebaseProject `
  -FirebaseAppId $android[0].client_info.mobilesdk_app_id `
  -ProjectsImage $images.projects -TasksImage $images.tasks
$dir = 'build/cloud-run/plan'
$plan = Get-Content -Raw "$dir/iam-plan.json" | ConvertFrom-Json -AsHashtable
if ($plan.hostingProjectId -cne $hostingProject -or $plan.firebaseProjectId -cne $firebaseProject -or $plan.region -cne $region) {
    throw 'El plan no corresponde a los proyectos y región seleccionados.'
}
```

En Firebase, Auth y FCM tienen alcance de proyecto. Firestore se limita a `(default)` con la condición del plan. Projects requiere además actualizar usuarios y borrar documentos. El rol FCM solo contiene `cloudmessaging.messages.create`, que autoriza el envío HTTP v1 que usan ambos servicios. Antes de aplicar IAM, confirma que el permiso admite rol personalizado en el proyecto destino y que las políticas de organización permiten agregar estas identidades externas. En la consulta IAM, `SUPPORTED` o un nivel vacío con el permiso presente permiten continuar. Si falta el permiso, el nivel impide usarlo o la política rechaza la identidad, detén el bloque. El rol predefinido `roles/firebasecloudmessaging.admin` recomendado por el proveedor cubre más operaciones y requiere evaluación y autorización separadas. [Permisos FCM](https://firebase.google.com/docs/projects/iam/permissions) · [Método de envío](https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages/send) · [Roles personalizados](https://docs.cloud.google.com/iam/docs/creating-custom-roles)

```powershell
gcloud.cmd iam list-testable-permissions "//cloudresourcemanager.googleapis.com/projects/$firebaseProject" `
  --filter='name=cloudmessaging.messages.create' --format='table(name,customSupportLevel,stage)'
```

Tras autorizar IAM, ejecuta el bloque siguiente. Las cuentas se crean en el alojamiento. El operador recibe `actAs` sobre cada cuenta alojada y necesita permisos para desplegar y configurar la invocación prevista. La publicación de Remote Config conserva una identidad distinta.

```powershell
$accounts = @(gcloud.cmd iam service-accounts list --project=$hostingProject --format='value(email)')
if ($LASTEXITCODE) { throw 'No se pudo inventariar IAM.' }
$roles = @(gcloud.cmd iam roles list --project=$firebaseProject --format='value(name)')
if ($LASTEXITCODE) { throw 'No se pudo inventariar los roles personalizados.' }
foreach ($identity in $plan.identities) {
    $account = $identity.serviceAccount
    if ($account -cnotin $accounts) {
        gcloud.cmd iam service-accounts create ($account.Split('@')[0]) --project=$hostingProject
        if ($LASTEXITCODE) { throw "Falló la cuenta $account." }
    }
    foreach ($grant in @($identity.auth, $identity.firestore, $identity.fcm)) {
        if ($grant.scope -cne "projects/$firebaseProject") { throw 'Alcance IAM Firebase inesperado.' }
        $role = "$($grant.scope)/roles/$($grant.roleId)"
        if ($role -cin $roles) {
            $raw = gcloud.cmd iam roles describe $grant.roleId --project=$firebaseProject --format=json | Out-String
            if ($LASTEXITCODE -or (Compare-Object $grant.includedPermissions (($raw | ConvertFrom-Json).includedPermissions))) {
                throw "Revisa el rol existente $role antes de vincularlo."
            }
        } else {
            gcloud.cmd iam roles create $grant.roleId --project=$firebaseProject "--title=$($grant.roleId)" --stage=GA `
              "--permissions=$($grant.includedPermissions -join ',')"
            if ($LASTEXITCODE) { throw "Falló el rol $role." }
            $roles += $role
        }
        $condition = if ($grant.condition) { "expression=$($grant.condition),title=SoloFirestoreDefault" } else { 'None' }
        gcloud.cmd projects add-iam-policy-binding $firebaseProject --member="serviceAccount:$account" --role=$role --condition=$condition
        if ($LASTEXITCODE) { throw "Falló la asignación de $role." }
    }
    gcloud.cmd iam service-accounts add-iam-policy-binding $account --project=$hostingProject `
      --member=$deployer --role=roles/iam.serviceAccountUser
    if ($LASTEXITCODE) { throw "Falló el permiso para adjuntar $account." }
}
```

### 4. Desplegar, verificar y revertir

Los manifiestos fijan mínimo 0, máximo 1 por servicio y revisión, CPU disponible después de responder, 1 vCPU, 1 GiB, concurrencia 8 y arranque TCP en 8080. Spring sigue validando el ID token y los roles de Firebase. App Check queda en `observe` y FCM está habilitado. El ejecutor actual es de mejor esfuerzo y un apagado puede interrumpir su cola en memoria. Antes de actualizar, registra las revisiones y digests actuales. [Referencia YAML](https://docs.cloud.google.com/run/docs/reference/yaml/v1) · [Auth de usuarios](https://docs.cloud.google.com/run/docs/authenticating/end-users)

```powershell
foreach ($service in 'projects','tasks') {
    gcloud.cmd run services replace "$dir/$service.service.yaml" --region=$region --project=$hostingProject
    if ($LASTEXITCODE) { throw "Falló el despliegue de $service. Conserva el par vigente en Remote Config." }
    gcloud.cmd run services describe "deepsource-$service" --region=$region --project=$hostingProject `
      --format='yaml(status.url,status.latestReadyRevisionName,status.traffic,spec.template.spec.containers.image,spec.template.spec.serviceAccountName,metadata.annotations,spec.template.metadata.annotations)'
}
```

- Verifica URL, revisión con 100 % del tráfico, digest, identidad y anotaciones. Comprueba `401` sin token con el `X-DeepSource-Service` correspondiente y sin redirecciones. Con una cuenta de prueba autorizada, verifica Auth, CRUD e índice. Con un dispositivo registrado en `deepsource-eft`, comprueba una asignación de Projects y un cambio de catálogo de Tasks que disparen FCM. Confirma recepción tras la respuesta y revisa errores IAM, API o de proyecto emisor. Mantén el par anterior hasta aprobar ambos servicios. [Aceptación de release](../RELEASE.md#distribución-y-comprobación)
- Si falla una revisión y existe una anterior verificada, ejecuta `gcloud.cmd run services update-traffic deepsource-<servicio> --to-revisions=<revision-anterior>=100 --region=$region --project=$hostingProject`. La URL del servicio se conserva. Si falla la salida a Cloud Run, activa Cloudflare con el BAT de inicio. El reemplazo firmado se publica después de comprobar los dos túneles. Revertir tráfico no revierte datos Firestore. Conserva la evidencia del incidente y los digests activos. [Reversión de tráfico](https://docs.cloud.google.com/run/docs/rollouts-rollbacks-traffic-migration)

## Destinos firmados y respaldo

Confirma que las URL deterministas coinciden con los servicios desplegados. Puedes reutilizar el JSON validado que se usó para compilar la APK y copiarlo a `build/cloud-run/plan/cloud-run-endpoints.json`. Si necesitas recrearlo, ejecuta desde la raíz. [URL de servicio en Cloud Run](https://docs.cloud.google.com/run/docs/triggering/https-request)

```powershell
$firebaseProject = 'deepsource-eft'
$hostingProject = 'project-88cc9b2f-c548-4b0d-b2b'
$region = 'southamerica-west1'
$hostingNumber = gcloud.cmd projects describe $hostingProject --format='value(projectNumber)'
if ($LASTEXITCODE -or $hostingNumber -notmatch '^[1-9][0-9]+$') { throw 'No se pudo confirmar el número del alojamiento.' }
$dir = 'build/cloud-run/plan'
New-Item -ItemType Directory -Path $dir -Force | Out-Null
$endpointFile = "$dir/cloud-run-endpoints.json"
$projectsUrl = "https://deepsource-projects-$hostingNumber.$region.run.app/"
$tasksUrl = "https://deepsource-tasks-$hostingNumber.$region.run.app/"
@{
    firebase_project_id = $firebaseProject
    hosting_project_id = $hostingProject
    hosting_project_number = $hostingNumber
    projects_base_url = $projectsUrl
    tasks_base_url = $tasksUrl
} | ConvertTo-Json | Set-Content -LiteralPath $endpointFile
```

El par exacto de Cloud Run usa ECDSA P-256 y conserva el formato de firma y los tres parámetros de Remote Config. La APK acepta hasta 365 días para ese par y hasta 120 minutos para Quick Tunnels o una revocación. Cambiar el par autorizado o la clave pública requiere otro APK. Emulator Suite conserva sus destinos propios.

### Corte definitivo

1. Genera y conserva `build/cloud-run/plan/cloud-run-endpoints.json` con el bloque anterior. Usa el mismo par para compilación, publicación y respaldo. Compila la APK con el certificado y la clave pública de destinos existentes, según [Firma y artefactos](../RELEASE.md#firma-y-artefactos). Conserva una copia de la APK anterior y verifica el certificado con el script de release.
2. Mantén el lease actual o publícalo con `-LeaseMinutes 120` durante la actualización si aún quedan APK anteriores. Instala la nueva APK y valida ambas rutas, roles y sincronización con una firma corta. Si debes volver desde Cloudflare mientras conviven APK, invoca `StopBackup` con el mismo JSON e IDs y agrega `-LeaseMinutes 120`. El BAT de detención restaura por 365 días y se usa a partir del corte definitivo. Las APK anteriores rechazan ese lease.
3. Con todos los clientes actualizados, ambos servicios comprobados y sin un supervisor heredado activo, ejecuta este comando desde la raíz en el perfil que custodia la clave y la ADC de operador.

```powershell
$firebaseProject = 'deepsource-eft'
$hostingProject = 'project-88cc9b2f-c548-4b0d-b2b'
$endpointFile = 'build/cloud-run/plan/cloud-run-endpoints.json'
./scripts/Infrastructure.ps1 PublishCloudRun -AuthorizeRemote -FirebaseProjectId $firebaseProject `
    -HostingProjectId $hostingProject -CloudRunEndpointsFile $endpointFile -CloudRunDays 365
```

El publicador exige HTTPS sin redirecciones y el `401` con identidad esperada antes del PUT. Solo renueva un par propio o reclama un par vacío o vencido. Confirma la escritura por lectura y conserva `build/production/cloud-run-deepsource-eft.json`. Vuelve a emitir antes del vencimiento o para acortar la vigencia. Si hay que regresar a APK anteriores, emite un lease nuevo con `-LeaseMinutes 120` en lugar de `-CloudRunDays 365`.

Para revocar de forma explícita ejecuta `./scripts/Infrastructure.ps1 RevokeCloudRun -AuthorizeRemote -FirebaseProjectId $firebaseProject`. La revocación usa una firma nueva para ambos destinos vacíos. La app conserva la última emisión verificada, incluso si una revocación válida llega después de vencer. Un cliente que nunca vio el reemplazo aún puede aceptar un lease original vigente si se le vuelve a presentar. Conserva la protección de la clave y evita restaurar plantillas históricas. [Concurrencia en Remote Config](https://firebase.google.com/docs/remote-config/automate-rc#etag_usage_and_forced_updates)

### Respaldo y vuelta a Cloud Run

Ejecuta [los BAT de respaldo](../RELEASE.md#arranque-operación-y-detención) desde dos terminales del mismo perfil. Conserva el JSON de destinos y los registros de propiedad. Si se pierde el registro con un lease activo, el publicador se niega a sobrescribirlo. Recupera la copia local del registro antes de operar el relevo. Si el retorno a Cloud Run falla por sonda, propiedad o confirmación remota, deja los túneles abiertos y reintenta el BAT de detención cuando se resuelva el problema.
