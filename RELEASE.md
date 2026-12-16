# Operación y release de DeepSource

[**Descargar la APK firmada de DeepSource 1.4.0**](https://github.com/Nxcho777/DeepSource-LMJJ/releases/download/v1.4.0/DeepSource.apk) · [SHA256SUMS.txt](https://github.com/Nxcho777/DeepSource-LMJJ/releases/download/v1.4.0/SHA256SUMS.txt) · [Publicación v1.4.0](https://github.com/Nxcho777/DeepSource-LMJJ/releases/tag/v1.4.0)

La [guía de Cloud Run](docs/CLOUD_RUN.md) describe el alojamiento principal, la publicación de destinos firmados y el diagnóstico del 401. Esta guía cubre la firma de la APK, su aceptación y la operación de Cloudflare como respaldo.

## Requisitos

Para firmar usa PowerShell 7.5 o posterior, JDK 17 y Android SDK 35 con Build-Tools. Añade `java.exe` y `keytool.exe` al `PATH`. Para publicar destinos desde Windows necesitas `gcloud.cmd`. El respaldo requiere además `cloudflared.exe`. [Descargas de Cloudflare](https://developers.cloudflare.com/tunnel/downloads/)

Usa la configuración Android registrada en `deepsource-eft` y guárdala en `app/google-services.json`, ignorado por Git. Para ejecutar los JAR de respaldo en Windows, usa `DeepSource/gcloud` en tu perfil, con una ADC de suplantación separada en cada subdirectorio `projects` y `tasks`. Cloud Run obtiene sus ADC de las identidades adjuntas en el alojamiento. [Configuración Firebase](docs/firebase-produccion.md) · [Identidades de Cloud Run](docs/CLOUD_RUN.md#3-preparar-el-plan-local-y-aplicar-iam-mínimo)

## Aprovisionamiento del operador

1. En **Google Cloud Console → APIs y servicios → Biblioteca**, verifica **Firebase Remote Config API** y **IAM Service Account Credentials API** para el operador, y **Firebase Remote Config Realtime API** para Android. Si la clave pública de API de Firebase aplica restricciones por servicio, comprueba que permita `firebaseremoteconfigrealtime.googleapis.com`. [Configuración de API](https://firebase.google.com/docs/remote-config/android/get-started) · [Restricciones de claves de API](https://firebase.google.com/docs/projects/api-keys)
2. Un administrador del proyecto crea `deepsource-config-operator` y un rol personalizado con `cloudconfig.configs.get` y `cloudconfig.configs.update`. Asigna ese rol únicamente a la cuenta nueva. Para el operador humano, crea un rol personalizado con `iam.serviceAccounts.getAccessToken` y asígnalo sobre la cuenta nueva. La autorización IAM aplica a la plantilla del proyecto, mientras que el script modifica tres parámetros. [Permisos de Remote Config](https://firebase.google.com/docs/remote-config/automate-rc) · [Permiso de suplantación](https://docs.cloud.google.com/docs/authentication/use-service-account-impersonation)

```powershell
$project = 'deepsource-eft'
$operator = "deepsource-config-operator@$project.iam.gserviceaccount.com"
$human = 'correo-del-operador@ejemplo.org'
gcloud.cmd iam service-accounts create deepsource-config-operator --project=$project
gcloud.cmd iam roles create deepsourceConfigOperator --project=$project `
  --title='DeepSource Remote Config publisher' `
  '--permissions=cloudconfig.configs.get,cloudconfig.configs.update' --stage=GA
gcloud.cmd projects add-iam-policy-binding $project --member="serviceAccount:$operator" `
  --role="projects/$project/roles/deepsourceConfigOperator"
gcloud.cmd iam roles create deepSourceOperatorAccessToken --project=$project `
  --title='DeepSource operator access token' `
  --permissions=iam.serviceAccounts.getAccessToken --stage=GA
gcloud.cmd iam service-accounts add-iam-policy-binding $operator --project=$project `
  --member="user:$human" --role="projects/$project/roles/deepSourceOperatorAccessToken"
```

3. En una terminal PowerShell dedicada, aprovisiona ADC para el operador. Cierra esa terminal al terminar. El supervisor usa ese directorio al solicitar tokens y la identidad de cada servicio para arrancar Spring Boot.

```powershell
$project = 'deepsource-eft'
$operator = "deepsource-config-operator@$project.iam.gserviceaccount.com"
$env:CLOUDSDK_CONFIG = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'DeepSource/gcloud/config-operator'
New-Item -ItemType Directory -Force $env:CLOUDSDK_CONFIG | Out-Null
Remove-Item Env:GOOGLE_APPLICATION_CREDENTIALS -ErrorAction SilentlyContinue
gcloud.cmd auth application-default login --project=$project --impersonate-service-account=$operator --disable-quota-project
gcloud.cmd auth application-default print-access-token --quiet | Out-Null
```

4. Ejecuta `./scripts/Endpoint-Config.ps1 Init` una vez. Windows protege la clave privada con DPAPI para ese perfil. Conserva `private.clixml` fuera del repositorio y usa el correspondiente `public.txt` al firmar el APK. La renovación conserva esa clave. Sustituir la clave pública de confianza requiere emitir otro APK.

Ejecuta `./scripts/Infrastructure.ps1 Check` para verificar la ADC de operador, los permisos efectivos y un `PUT` con el ETag exacto en modo `validate_only`. Esta comprobación no publica una versión de Remote Config ni arranca servicios.

## Arranque, operación y detención

El respaldo usa la clave, las ADC, los JAR y el [archivo de destinos de Cloud Run](docs/CLOUD_RUN.md#destinos-firmados-y-respaldo) en `build/cloud-run/plan/cloud-run-endpoints.json`. Conserva el registro de publicación de Cloud Run en `build/production`. Ambos BAT se ejecutan en el mismo perfil Windows. El inicio requiere que el par actual de Remote Config corresponda al par exacto de Cloud Run registrado por ese publicador.

Compila los servicios desde la raíz. Se generan `backend/projects/build/libs/projects.jar` y `backend/tasks/build/libs/tasks.jar`.

```powershell
.\gradlew.bat -p backend/projects bootJar
.\gradlew.bat -p backend/tasks bootJar
```

Para iniciar y comprobar ambos servicios solo en loopback, usa la configuración de la app Android registrada y las ADC propias de Projects y Tasks.

```powershell
$config = Get-Content -LiteralPath app/google-services.json -Raw | ConvertFrom-Json
$android = @($config.client | Where-Object { $_.client_info.android_client_info.package_name -eq 'cl.duoc.deepsource' })
if ($android.Count -ne 1) { throw 'Se esperaba una app Android cl.duoc.deepsource.' }
.\scripts\Production.ps1 Start -FirebaseProject $config.project_info.project_id `
  -FirebaseAppId $android[0].client_info.mobilesdk_app_id
.\scripts\Production.ps1 Check
```

Cuando se autorice el relevo, detén cualquier arranque local de prueba con `./scripts/Production.ps1 Stop` y ejecuta el BAT de inicio en una terminal dedicada.

```powershell
.\scripts\Start-CloudflareBackup.bat
```

El inicio comprueba la propiedad de Cloud Run sin revocarlo. Arranca los JAR en loopback, abre los túneles y sondea ambos por HTTPS. Solo entonces sustituye el par por una firma más reciente en un único PUT con ETag. Si cambia el par vigente durante el arranque, el supervisor se niega a tomar una autorización ajena. Tras el traspaso, la renovación solo acepta las autorizaciones de esa sesión. [ETags en Remote Config](https://firebase.google.com/docs/remote-config/automate-rc#etag_usage_and_forced_updates)

Mantén abierta la terminal del supervisor. Por defecto, las autorizaciones duran 60 minutos y se renuevan a mitad de su vigencia. `-LeaseMinutes` admite de 5 a 120 minutos. `-EnableFcm` activa la mensajería. App Check sigue en `observe`. El supervisor evita procesos duplicados, comprueba orígenes y conectores cada 15 segundos y reinicia el conjunto si pierde un proceso o acumula dos fallos de salud. Al volver a conectarse, valida y publica el nuevo par. Los logs locales quedan en `build/production`. Cada microservicio conserva sus límites por UID y dirección de origen. [Controles del servidor](docs/seguridad.md)

Quick Tunnels sirve para pruebas y demostraciones. Cloudflare asigna un nombre público temporal por conector, aplica un límite de 200 solicitudes simultáneas por túnel y no ofrece garantías de disponibilidad. El nombre cambia al reiniciar. Firebase Remote Config recibe las actualizaciones directamente de Firebase en la app. Su canal en tiempo real es independiente de los túneles. [Quick Tunnels](https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/) · [Remote Config en tiempo real](https://firebase.google.com/docs/remote-config/android/get-started)

Para volver a Cloud Run, ejecuta el BAT de detención desde otra terminal. Se comprueban ambos servicios, se emite una autorización nueva y se confirma por lectura antes de terminar los túneles y los JAR. Si falla la sonda o la confirmación, se conserva el respaldo para reintentar. Mantén abierta la terminal de inicio hasta que la detención confirme el retorno. Si se interrumpió el supervisor después de publicar, repite el BAT de detención desde el mismo perfil para recuperar el estado.

```powershell
.\scripts\Stop-CloudflareBackup.bat
```

Para una instalación exclusiva de Cloudflare, `Infrastructure.ps1 Start -AuthorizeRemote` conserva su operación por separado y exige un par vacío o de Quick Tunnels vencidos. `Stop -AuthorizeRemote` revoca esa sesión. Para verificar los traspasos y la publicación simulada, ejecuta `./scripts/Test-CloudRunEndpoints.ps1` y `./scripts/Test-RemoteConfig.ps1`.

El APK valida ambas URL HTTPS canónicas y la firma ECDSA, comprueba caducidad y rechaza retrocesos respecto a una versión verificada. Durante la ejecución, limita la vigencia con el reloj monotónico. Persiste el vencimiento observado para impedir que el mismo par vuelva a aceptarse tras un reinicio con el reloj atrasado. Retrofit resuelve la ruta actual antes de pedir los tokens y vuelve a comprobarla antes del envío. Los clientes autenticados rechazan redirecciones. Spring identifica sus respuestas con `X-DeepSource-Service`. Si falta esa cabecera o corresponde al otro servicio, la app trata la respuesta como un error de conexión. Así, un `404` del intermediario conserva las horas pendientes. Room y la cola de sincronización siguen disponibles sin un par de endpoints utilizable. Cuando la app intenta conectarse y carece de un par vigente, puede volver a consultar Remote Config como máximo una vez cada cinco minutos, además de escuchar las actualizaciones en tiempo real.

## Firma y artefactos

Configura `ANDROID_HOME` y usa el JKS original, su alias y el APK anterior firmado como referencia. Copia el APK y su checksum a un directorio de archivo por versión y usa esa copia como `-PreviousApk`. El script escribe en `build/release/DeepSource.apk`. Para el alojamiento principal, obtén `$hostingProject` y `$endpointFile` de la [guía de destinos firmados](docs/CLOUD_RUN.md#destinos-firmados-y-respaldo). El script lee contraseñas de la credencial cifrada o de la terminal y las retira del entorno al terminar.

```powershell
.\scripts\Build-Release.ps1 `
  -Keystore '<ruta privada al JKS>' -KeyAlias '<alias>' `
  -PreviousApk '<APK firmado anterior>' `
  -EndpointPublicKeyFile '<ruta al public.txt de Endpoint-Config.ps1>' `
  -HostingProjectId $hostingProject -CloudRunEndpointsFile $endpointFile
```

El script ejecuta `lintVitalRelease` y genera `build/release/DeepSource.apk` y `build/release/SHA256SUMS.txt`. `apksigner` comprueba la firma v2 y la coincidencia del certificado con la versión anterior. Para una APK exclusiva de Cloudflare, omite los dos argumentos de alojamiento. El JKS, los ADC, la clave privada de destinos y las contraseñas se custodian fuera del proyecto y de los artefactos. Para una prueba autorizada de Crashlytics, el script admite `-EnableCrashlyticsCollection`. La recopilación queda desactivada por defecto. [Verificación con apksigner](https://developer.android.com/tools/apksigner)

### Verificación de la APK publicada

La APK histórica 1.3.0 se compiló desde `33a5b6d` en `eft` con `Build-Release.ps1` y JDK 17 en Windows. Pasaron `:app:lintVitalRelease` y `:app:assembleRelease`. Se verificó la copia de compilación con `aapt`, `apksigner` de Android Build-Tools 36.0.0 y `Get-FileHash`. GitHub publicó la APK y su checksum bajo el tag `v1.3.0`, que apunta a `b414f16`, un commit posterior de documentación. [Archivos publicados](https://github.com/Nxcho777/DeepSource-LMJJ/releases/tag/v1.3.0) · [Comparación de commits](https://github.com/Nxcho777/DeepSource-LMJJ/compare/33a5b6d...v1.3.0)

| Comprobación | Resultado observado |
| --- | --- |
| Identidad del paquete | `cl.duoc.deepsource`, versión `1.3.0`, `versionCode 4`, API mínima 24 y objetivo 35 |
| Firma Android | APK Signature Scheme v2, un firmante, certificado «DeepSource EV4» |
| SHA-256 del certificado | `81792993ad70746f95f607705c2111462fadb49986e45089828da8422e958c65`. Coincide con el certificado original de las APK archivadas. |
| SHA-256 de la APK | `ffbc2dc36b2512608bf566fbf1a85214fa95309c9c49379315c8d7c010cfb32a`. Coincide con la copia de compilación, el checksum y el digest del archivo adjunto en GitHub. |

La actualización mediante `adb install -r` pasó en un teléfono con Android 15 (API 35). Se conservaron la fecha de instalación original y la sesión. El SHA-256 de la APK instalada coincide con el publicado. La evidencia local se conserva en `build/release/verification-33a5b6d-20261215-230125/`, en `device.json` y `app-smoke.json`. La copia de respaldo previa y su checksum se custodian en `build/release/archive/`. [Lecturas autenticadas y revisiones de Cloud Run](docs/PROJECT_CONTEXT.md#producción-y-distribución)

Para verificar la versión actual 1.4.0, descarga `DeepSource.apk` y `SHA256SUMS.txt` de su publicación en el mismo directorio. Ejecuta la comprobación desde allí y ajusta la versión de Build-Tools a tu instalación.

```powershell
$apk = './DeepSource.apk'
$buildTools = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
$checksumFile = Join-Path (Split-Path -Parent $apk) 'SHA256SUMS.txt'
$checksum = (Get-Content -LiteralPath $checksumFile -Raw).Trim().Split(' ', 2)[0]
if ((Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash -ine $checksum) { throw 'SHA-256 incorrecto.' }
$metadata = & "$buildTools/aapt.exe" dump badging $apk
if ($LASTEXITCODE -ne 0 -or -not ($metadata -match "^package: name='cl\.duoc\.deepsource' versionCode='5' versionName='1\.4\.0'")) {
    throw 'Paquete o versión inesperados.'
}
$signature = & "$buildTools/apksigner.bat" verify --verbose --print-certs $apk
if ($LASTEXITCODE -ne 0 -or -not ($signature -match 'APK Signature Scheme v2\): true$')) {
    throw 'Firma APK v2 inválida.'
}
$fingerprint = '81792993ad70746f95f607705c2111462fadb49986e45089828da8422e958c65'
if ($signature -notcontains "Signer #1 certificate SHA-256 digest: $fingerprint") {
    throw 'Certificado de firma inesperado.'
}
```

Si ya tienes un `PSCredential` guardado con `Export-Clixml` para el mismo usuario y equipo, pasa `-SigningCredentialFile` con su ruta externa. Esta opción espera el alias como nombre de usuario y una contraseña compartida por el almacén y la clave. Para contraseñas distintas, usa los prompts.

Para restringir Android key, abre **Google Cloud Console → APIs y servicios → Credenciales**. En **Restricciones de aplicación → Aplicaciones Android**, registra el paquete `cl.duoc.deepsource` junto a la huella SHA-1 del certificado que devuelve `apksigner verify --print-certs DeepSource.apk`. Conserva la lista de servicios Firebase requeridos por el cliente. El build debug normal usa Emulator Suite y su clave local. Antes de guardar una restricción Android, confirma en un teléfono la verificación de correo y recuperación de contraseña, incluidos los enlaces abiertos en el navegador. Firebase Auth elige la clave de esos enlaces. Si el flujo web usa la misma clave, comprueba la separación de claves antes de aplicar la restricción. [Restricciones Android](https://docs.cloud.google.com/api-keys/docs/add-restrictions-api-keys) · [Claves de los enlaces de correo](https://firebase.google.com/docs/auth/custom-email-handler/)

### Verificación de DeepSource 1.4.0

La versión está publicada en [GitHub Releases](https://github.com/Nxcho777/DeepSource-LMJJ/releases/tag/v1.4.0). El digest del APK publicado coincide con el SHA-256 de la compilación firmada y del APK instalado.


La actualización incorpora el nuevo widget adaptable, selector de tareas y recuperación segura del cronómetro. Conserva el paquete y el certificado de firma originales, sin cambios en los servicios de producción.

| Comprobación | Resultado observado |
| --- | --- |
| Versión | 1.4.0 |
| VersionCode | 5 |
| Compatibilidad | API mínima 24 y objetivo 35 |
| Compilación Release | Aprobada |
| Certificado original | Verificado |
| SHA-256 del APK | `b7f9522371ea8a869cb9991f9a16a5ee038a60519a9986531030773cfd3bc6df` |
| Actualización en Samsung Galaxy A14 5G | Aprobada mediante adb install -r |
| SHA-256 del APK instalado | Coincide con la compilación firmada |
| Recepción de avisos remotos mediante FCM | Confirmada por el operador en dispositivo físico |

## Distribución y comprobación

- En Android 7.0 o posterior, abre la APK verificada con el instalador de Android y permite la instalación desde esa fuente si el sistema lo solicita. Por USB, con la depuración habilitada y el dispositivo autorizado, ejecuta `adb devices` y `adb install -r ./DeepSource.apk` desde el directorio de descarga. Para una actualización, instala sobre la versión existente con el mismo paquete y certificado. Abre la app, comprueba la versión 1.4.0 y verifica que se conservan la sesión y los datos locales. [Verificación de la APK](#verificación-de-deepsource-140) · [Reglas de actualización de Android](https://developer.android.com/google/play/app-updates)
- Usa un dispositivo físico con una red independiente. Comprueba la conexión a Projects y Tasks con la autorización de 365 días, compatible con la APK actualizada. Desde **Perfil → Administrar usuarios**, comprueba roles y asignaciones con cuentas autorizadas y confirma que los otros roles carecen de acceso administrativo. Verifica altas, cambios y bajas, archivo, historial y sincronización al recuperar red. Comprueba la navegación, el teclado, los diálogos, las etiquetas y el widget en tamaños compactos y amplios con fuente normal y ampliada. [Estado de producción y validación](docs/PROJECT_CONTEXT.md#producción-y-distribución)
- Si se autoriza una distribución adicional a un grupo de pruebas, usa **Firebase Console → App Distribution** para subir `DeepSource.apk` con las notas de la versión e invitar al grupo autorizado. Comprueba la instalación en un teléfono físico desde otra red. [Distribución desde Firebase Console](https://firebase.google.com/docs/app-distribution/android/distribute-console)
- En el teléfono, verifica el registro con un buzón autorizado y abre los enlaces reales de verificación y recuperación. Para FCM, concede el permiso de notificaciones, activa la preferencia en Perfil y comprueba una asignación de Projects y un cambio de catálogo de Tasks. Repite con Cloudflare y `-EnableFcm` cuando se valide el respaldo. Comprueba también la recepción de un par firmado renovado y la conservación del trabajo offline. Una prueba de recopilación de Crashlytics usa un build de diagnóstico autorizado por separado. [Pruebas Firebase](docs/firebase-produccion.md)
