# Operación y release de DeepSource

## Requisitos

Usa PowerShell 7.5 o posterior, JDK 17, Android SDK 35 y Android SDK Build-Tools. Añade `java.exe`, `keytool.exe`, `gcloud.cmd` y `cloudflared.exe` al `PATH`. En Windows, instala el conector con `winget install --id Cloudflare.cloudflared --exact`. Abre una terminal nueva y ejecuta `cloudflared.exe --version`. [Descargas](https://developers.cloudflare.com/tunnel/downloads/)

Prepara el proyecto Firebase en Spark, registra la app `cl.duoc.deepsource` y aplica las reglas e índices del repositorio. El servidor usa dos credenciales ADC de suplantación guardadas fuera de la copia de trabajo. Usa el directorio `DeepSource/gcloud` de tu perfil de usuario, con los subdirectorios `projects` y `tasks`. Cada uno contiene `application_default_credentials.json` para la respectiva cuenta `deepsource-projects` o `deepsource-tasks`. Descarga la configuración de la app registrada a `app/google-services.json`. Git ignora ese archivo local. [Configuración Firebase](docs/firebase-produccion.md)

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

Este arranque sirve para verificar los orígenes locales. El APK release consume direcciones HTTPS firmadas. Cuando se autorice la publicación, detén el arranque local con `./scripts/Production.ps1 Stop` y usa el supervisor desde una terminal dedicada. El supervisor obtiene el App ID de `app/google-services.json` y admite una ubicación distinta con `-FirebaseConfig`.

```powershell
.\scripts\Infrastructure.ps1 Start -AuthorizeRemote
```

El comando lee Remote Config con la identidad de operador, comprueba que puede reclamar la configuración y verifica el acceso a Firestore de las dos ADC. Arranca Projects en `127.0.0.1:8081` y Tasks en `127.0.0.1:8082`, y verifica autenticación y auditoría en loopback. Luego abre los Quick Tunnels, comprueba por HTTPS el `401` y la identidad de cada origen, firma el par y publica `projects_base_url`, `tasks_base_url` y `backend_endpoint_lease` en un único `PUT`. Lee la plantilla completa y publica con `If-Match` y el ETag exacto. Si hay un conflicto, vuelve a leer y conserva los cambios ajenos. Los tres parámetros de enrutamiento se publican sin condiciones, conservando su grupo y descripción si ya existían. [ETags en Remote Config](https://firebase.google.com/docs/remote-config/automate-rc#etag_usage_and_forced_updates)

Mantén abierta la terminal del supervisor. Por defecto, las autorizaciones duran 60 minutos y se renuevan a mitad de su vigencia. `-LeaseMinutes` admite de 5 a 120 minutos. `-EnableFcm` activa la mensajería. App Check sigue en `observe`. El supervisor evita procesos duplicados, comprueba orígenes y conectores cada 15 segundos y reinicia el conjunto si pierde un proceso o acumula dos fallos de salud. Al volver a conectarse, valida y publica el nuevo par. Los logs locales quedan en `build/production`. Cada microservicio conserva sus límites por UID y dirección de origen. [Controles del servidor](docs/seguridad.md)

Quick Tunnels sirve para pruebas y demostraciones. Cloudflare asigna un nombre público temporal por conector, aplica un límite de 200 solicitudes simultáneas por túnel y no ofrece garantías de disponibilidad. El nombre cambia al reiniciar. Firebase Remote Config recibe las actualizaciones directamente de Firebase en la app. Su canal en tiempo real es independiente de los túneles. [Quick Tunnels](https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/) · [Remote Config en tiempo real](https://firebase.google.com/docs/remote-config/android/get-started)

Detén desde otra terminal cuando corresponda revocar la publicación. El comando firma la revocación de la sesión, la publica si el par vigente pertenece a esa sesión y cierra únicamente los procesos de DeepSource registrados por PID y hora de inicio. Si Firebase no confirma la revocación, los procesos igual se detienen y el estado se conserva para reintentar `Stop` cuando vuelva la conexión.

```powershell
.\scripts\Infrastructure.ps1 Stop -AuthorizeRemote
```

Para verificar la lógica de publicación sin red, ejecuta `./scripts/Test-RemoteConfig.ps1`. Para revisar los servicios localmente, ejecuta `./scripts/Production.ps1 Check` mientras el supervisor está activo.

El APK valida ambas URL HTTPS canónicas y la firma ECDSA, comprueba caducidad y rechaza retrocesos respecto a una versión verificada. Durante la ejecución, limita la vigencia con el reloj monotónico. Persiste el vencimiento observado para impedir que el mismo par vuelva a aceptarse tras un reinicio con el reloj atrasado. Retrofit resuelve la ruta actual antes de pedir los tokens y vuelve a comprobarla antes del envío. Los clientes autenticados rechazan redirecciones. Spring identifica sus respuestas con `X-DeepSource-Service`. Si falta esa cabecera o corresponde al otro servicio, la app trata la respuesta como un error de conexión. Así, un `404` del intermediario conserva las horas pendientes. Room y la cola de sincronización siguen disponibles sin un par de endpoints utilizable. Cuando la app intenta conectarse y carece de un par vigente, puede volver a consultar Remote Config como máximo una vez cada cinco minutos, además de escuchar las actualizaciones en tiempo real.

## Firma y artefactos

Configura `ANDROID_HOME` y usa el JKS original, su alias y el APK anterior firmado como referencia. Antes de compilar, copia el APK y su checksum a un directorio de archivo por versión. Usa esa copia como `-PreviousApk`, porque el script escribe sobre `build/release/DeepSource.apk`. Ejecuta el script desde tu terminal. Las contraseñas se leen desde el archivo cifrado o mediante prompts y se retiran del entorno de compilación cuando termina.

```powershell
.\scripts\Build-Release.ps1 `
  -Keystore '<ruta privada al JKS>' -KeyAlias '<alias>' `
  -PreviousApk '<APK firmado anterior>' `
  -EndpointPublicKeyFile '<ruta al public.txt de Endpoint-Config.ps1>'
```

El script ejecuta `lintVitalRelease` y genera `build/release/DeepSource.apk` y `build/release/SHA256SUMS.txt`. `apksigner` comprueba la firma v2 y la coincidencia del certificado con la versión anterior. El JKS, los ADC, la clave privada de destinos y las contraseñas se custodian fuera del proyecto y de los artefactos. Si autorizas la recogida de Crashlytics para una prueba controlada, el script admite `-EnableCrashlyticsCollection`. La recopilación queda desactivada por defecto. [Verificación con apksigner](https://developer.android.com/tools/apksigner)

Comprueba el checksum y la firma de la copia que vas a instalar. En el segundo comando, usa la versión de Build-Tools disponible en tu SDK.

```powershell
$apk = 'build/release/DeepSource.apk'
$checksum = (Get-Content 'build/release/SHA256SUMS.txt' -Raw).Trim().Split(' ', 2)[0]
if ((Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash -ine $checksum) { throw 'SHA-256 incorrecto.' }
& "$env:ANDROID_HOME/build-tools/36.0.0/apksigner.bat" verify --verbose --print-certs $apk
```

Si ya tienes un `PSCredential` guardado con `Export-Clixml` para el mismo usuario y equipo, pasa `-SigningCredentialFile` con su ruta externa. Esta opción espera el alias como nombre de usuario y una contraseña compartida por el almacén y la clave. Para contraseñas distintas, usa los prompts.

Para restringir Android key, abre **Google Cloud Console → APIs y servicios → Credenciales**. En **Restricciones de aplicación → Aplicaciones Android**, registra el paquete `cl.duoc.deepsource` junto a la huella SHA-1 del certificado que devuelve `apksigner verify --print-certs DeepSource.apk`. Conserva la lista de servicios Firebase requeridos por el cliente. El build debug normal usa Emulator Suite y su clave local. Antes de guardar una restricción Android, confirma en un teléfono la verificación de correo y recuperación de contraseña, incluidos los enlaces abiertos en el navegador. Firebase Auth elige la clave de esos enlaces. Si el flujo web usa la misma clave, comprueba la separación de claves antes de aplicar la restricción. [Restricciones Android](https://docs.cloud.google.com/api-keys/docs/add-restrictions-api-keys) · [Claves de los enlaces de correo](https://firebase.google.com/docs/auth/custom-email-handler/)

## Distribución y comprobación

- La versión **1.2.0** (`cl.duoc.deepsource`, `versionCode 3`) incorpora tareas desde el detalle, tareas iniciales, archivo separado de proyectos completados y Skeleton Loading. Usa los dos JAR del mismo árbol. Actualiza sobre la versión instalada conservando los datos, desde el instalador de Android o mediante `adb install -r build/release/DeepSource.apk` por USB. Comprueba en el teléfono que aparece 1.2.0 y se conserva la sesión o la información local. Android acepta para una actualización el mismo código de versión si coinciden el paquete y el certificado. [Reglas de actualización de Android](https://developer.android.com/google/play/app-updates)
- Usa una red distinta a la del host del supervisor. Desde **Perfil → Administrar usuarios**, comprueba roles y asignaciones con cuentas autorizadas y confirma que los otros roles carecen de acceso administrativo. Verifica tareas, archivo, historial y sincronización al recuperar red. Comprueba también aurora, etiquetas flotantes, iniciales dinámicas y widget en tamaños compactos y amplios.
- En **Firebase Console → App Distribution**, selecciona la app Android, sube `DeepSource.apk` y agrega las notas de la versión. Distribuye únicamente cuando el grupo y la invitación estén autorizados. Comprueba la instalación en un teléfono físico desde otra red. [Distribución desde Firebase Console](https://firebase.google.com/docs/app-distribution/android/distribute-console)
- En GitHub, prepara las notas con los cambios y requisitos de actualización. Cuando se autoricen el tag sobre el commit exacto y la publicación, adjunta `DeepSource.apk` y `SHA256SUMS.txt` a la misma versión. [GitHub Releases](https://docs.github.com/en/repositories/releasing-projects-on-github/managing-releases-in-a-repository)
- En el teléfono, verifica el registro con un buzón autorizado y abre los enlaces reales de verificación y recuperación. Para FCM, arranca el supervisor con `Start -AuthorizeRemote -EnableFcm`, concede el permiso de notificaciones, activa las preferencias en Perfil y confirma la recepción de una asignación de proyecto y una actualización de tarea. Comprueba que un nuevo par firmado llegue por Remote Config y que la app conserve el trabajo offline. La recopilación de Crashlytics está desactivada en el APK definitivo. La comprobación de recepción requiere una compilación de validación aprobada con recopilación habilitada.
