# DeepSource

DeepSource organiza proyectos y tareas y registra horas mediante la aplicación Android o su widget. La app usa Kotlin, Jetpack Compose y Room. Dos servicios Spring Boot aplican las reglas del catálogo, el historial y el avance sobre Cloud Firestore. Firebase Authentication gestiona la identidad y Spring Security controla las operaciones del API.

La versión 1.2.0 usa el paquete `cl.duoc.deepsource` y `versionCode 3`. Desde el detalle de un proyecto se consultan y, con permisos, se gestionan sus tareas. Al crear un proyecto se pueden definir tareas iniciales o conservar la tarea «Trabajo general». El catálogo separa activos, completados y archivados. Los estados de carga mantienen visible la caché del usuario mientras se actualiza y muestran un esqueleto animado durante la carga inicial sin datos.

## Entorno local

Usa JDK 17 para Gradle y Android Studio, Android SDK 35, un emulador Android y Node.js 24. Firebase CLI 15.39.0 ejecuta Firestore Emulator con JDK 21. El proyecto incluye Gradle Wrapper.

Desde la raíz, abre una terminal dedicada a Firebase Emulator Suite. Sustituye la ruta de ejemplo por la de tu JDK 21. Usa otras terminales con JDK 17 para los builds Spring y Android.

```powershell
$env:JAVA_HOME = 'C:\ruta\jdk-21'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
npx.cmd --yes --package firebase-tools@15.39.0 firebase emulators:start --only auth,firestore --project demo-deepsource
```

En otras dos terminales, define las variables y ejecuta un servicio en cada una.

```powershell
$env:FIREBASE_PROJECT_ID = 'demo-deepsource'
$env:FIREBASE_AUTH_EMULATOR_HOST = '127.0.0.1:9099'
$env:FIRESTORE_EMULATOR_HOST = '127.0.0.1:8080'
.\gradlew.bat -p backend/projects bootRun
# En la otra terminal, repetir las variables y ejecutar:
# .\gradlew.bat -p backend/tasks bootRun
```

Abre `app` en la variante `debug` desde Android Studio. El emulador Android alcanza al host por `10.0.2.2`. La app usa Auth en el puerto 9099, proyectos en 8081 y tareas en 8082. Los servicios y la consola de Auth escuchan en loopback. En un dispositivo USB, utiliza `adb reverse` para los tres puertos y compila con las propiedades siguientes.

```powershell
adb reverse tcp:9099 tcp:9099
adb reverse tcp:8081 tcp:8081
adb reverse tcp:8082 tcp:8082
.\gradlew.bat :app:assembleDebug '-PDS_AUTH_EMULATOR_HOST=127.0.0.1' '-PDS_DEBUG_PROJECTS_URL=http://127.0.0.1:8081/' '-PDS_DEBUG_TASKS_URL=http://127.0.0.1:8082/'
```

Registra una cuenta en la app. Las acciones de correo generadas por Auth Emulator aparecen en la terminal del emulador. Abre el enlace de verificación o recuperación en el navegador y vuelve a la app. La consola local está en `http://127.0.0.1:4000/auth`.

## Acceso y persistencia

Los endpoints REST requieren el ID token de Firebase en `Authorization: Bearer …`. Ambos servicios comprueban identidad, correo verificado, estado de la cuenta y rol vigente. Los administradores gestionan catálogo, asignaciones y roles. Los jefes gestionan tareas y pueden cerrar proyectos asignados. Los colaboradores consultan proyectos asignados y registran sus propias horas. Los supervisores consultan el historial y avance de sus proyectos asignados. Los colaboradores ven sus propios registros y el total del proyecto. Administradores, jefes y supervisores autorizados reciben el detalle de equipo.

### Firestore y sincronización

- `projects` gestiona proyectos, perfiles, asignaciones e historial. `tasks` aplica el CRUD y las reglas de tareas. La relación proyecto–tarea se comprueba mediante transacciones de Firestore con la identidad del servicio. Los microservicios no requieren una ruta HTTP entre ellos.
- Firestore guarda perfiles, asignaciones, proyectos, tareas y las horas en `projects/{id}/entries/{entryId}`. La escritura idempotente y el incremento de minutos confirmados ocurren en la misma transacción. La baja lógica conserva los registros y el cierre comprueba el avance confirmado.
- Room usa una base privada por UID. El widget usa la misma cuenta y la misma cola local. Un registro nuevo queda `PENDING` con UUID estable. WorkManager reintenta al recuperar red y el refresco del catálogo concilia con Firestore. El registro pasa a `SYNCED` cuando aparece en el historial remoto. Una denegación definitiva lo marca `REJECTED`. Si el permiso al proyecto se retira, se purgan sus datos locales en la siguiente lectura autorizada. La app no puede observar una revocación mientras está desconectada.
- El historial de otros participantes y sus nombres se mantienen en memoria durante la sesión autorizada. Las horas preexistentes quedan como `LOCAL_ONLY`. Los datos históricos requieren asociación explícita de propietario antes de cualquier importación.
- `firestore.rules` deniega acceso directo al negocio y `firestore.indexes.json` define la consulta de historial por UID y fecha. Aplica ambos archivos al aprovisionar un proyecto real. Los SDK de servidor usan IAM, con identidades separadas y permisos de datos mínimos. `tasks` necesita lectura de usuarios de Firebase Auth y lectura, creación y actualización de documentos. `projects` requiere además actualizar roles de Auth y eliminar documentos de asignación. Firestore IAM se aplica al ámbito del recurso y la autorización por proyecto se aplica en los servicios.

| Operación | Método y ruta |
|---|---|
| Identidad y perfil | `GET /api/v1/accounts/me` y `PUT /api/v1/accounts/me/profile` con `{"name":"Nombre"}` |
| Administración de usuarios | `GET /api/v1/accounts?q=<consulta>&cursor=<cursor>` y `GET /api/v1/accounts/{uid}/assignments`. El directorio devuelve hasta 100 cuentas por página y solo está disponible para `ADMIN`. |
| Horas, historial y avance | `PUT /api/v1/projects/{id}/entries/{entryId}` con `taskId`, `minutes`, `date` y `note`. `GET /api/v1/projects/{id}/worklog` entrega un resumen coherente con el historial autorizado. |
| Cambio de rol | `PUT /api/v1/accounts/{uid}/role` con `{"role":"PROJECT_MANAGER"}` |
| Asignación de proyecto | `PUT /api/v1/projects/{id}/assignments/{uid}` con `{"assigned":true}`. Usa `false` para retirarla. |
| Proyectos | `GET /api/v1/projects`, `GET /api/v1/projects/{id}`, `POST /api/v1/projects`, `PUT /api/v1/projects/{id}`, `DELETE /api/v1/projects/{id}` |
| Alta con tareas iniciales | `POST /api/v1/projects/with-initial-tasks` crea el proyecto y sus tareas en una transacción e identifica reintentos |
| Tareas | `GET /api/v1/tasks`, `GET` y `POST /api/v1/projects/{id}/tasks`, `GET`, `PUT` y `DELETE /api/v1/projects/{id}/tasks/{taskId}` |
| Instalación de notificaciones | `PUT /api/v1/accounts/me/push-installation` y `POST /api/v1/accounts/me/push-installation/remove` vinculan o retiran la instalación de la cuenta autenticada |
| Feriados de Chile | Retrofit consulta `GET https://nagerholidays.com/api/v4/Holidays/CL/{year}`. El calendario sigue disponible si la consulta falla. |

Los roles de API son `ADMIN`, `PROJECT_MANAGER`, `COLLABORATOR` y `SUPERVISOR`. El registro comienza como colaborador sin proyectos asignados. El primer administrador de un entorno real se aprovisiona desde un entorno de confianza con Firebase Admin SDK y ADC. Para pruebas aisladas, el script de integración genera las cuentas necesarias en Auth Emulator.

En Android, `ADMIN` accede a **Perfil → Administrar usuarios**. El directorio permite buscar por nombre, correo o UID. Cada cambio de rol, asignación o baja de asignación requiere confirmación. El servidor valida el rol vigente para cada llamada y bloquea la modificación del rol propio.

## Pruebas

```powershell
.\gradlew.bat -p backend/projects test bootJar
.\gradlew.bat -p backend/tasks test bootJar
.\gradlew.bat :app:ev4UnitCoverage :app:assembleDebug :app:assembleDebugAndroidTest
.\scripts\Measure-AndroidCoverage.ps1
```

El XML de JaCoCo se genera en `app/build/reports/coverage/test/debug/report.xml`. El resumen incluye línea global y fuentes de lógica escrita. Los repositorios y pantallas tienen pruebas separadas.

La regresión de referencia para 1.2.0 pasó 71 pruebas JVM de Android, 32 instrumentadas, 7 de Projects y 4 de Tasks, además de dos recorridos HTTP contra Emulator Suite. La cobertura de fuentes de lógica escritas en el proyecto fue **85,38 % (2096/2455 líneas)**. La comprobación en un dispositivo físico pertenece al procedimiento de aceptación de release.

Las suites Spring esperan Auth y Firestore Emulator activos y las variables del apartado de entorno local. Sus datos se escriben en espacios de prueba independientes. Después de compilar los dos JAR, ejecuta `.\scripts\Test-BackendPersistence.ps1` para verificar permisos, escritura idempotente y persistencia tras reiniciar ambos procesos.

Con los dos servicios iniciados en los puertos 8081 y 8082, genera cuentas temporales en Auth Emulator. El emulador Android debe tener acceso a esos puertos y a Auth Emulator. Instala los APK debug y de instrumentación en el dispositivo de prueba seleccionado por ADB.

```powershell
$env:DS_TEST_EVIDENCE_DIR = 'build/integration'
node scripts/Test-FirestoreIntegration.mjs --android-roles
$testAccount = Get-Content "$env:DS_TEST_EVIDENCE_DIR/android-test-account.json" -Raw | ConvertFrom-Json
$roleData = Get-Content "$env:DS_TEST_EVIDENCE_DIR/android-role-accounts.json" -Raw
$roles = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($roleData))
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e deepSourceLive true -e eftTestEmail $testAccount.email -e eftTestPassword $testAccount.password -e eftRoleFixtures $roles cl.duoc.deepsource.test/androidx.test.runner.AndroidJUnitRunner
```

Las cuentas temporales sirven exclusivamente para Firebase Emulator Suite. Antes de repetir la instrumentación, ejecuta `node scripts/Test-FirestoreIntegration.mjs --android-fixtures-only` y vuelve a cargar los dos archivos JSON generados. Esto prepara cuentas y proyectos con historial vacío sin repetir la integración HTTP.

## Controles de producción

Consulta [protección y auditoría](docs/seguridad.md) y [configuración de Firebase para el APK firmado](docs/firebase-produccion.md). La [guía de operación y release](RELEASE.md) describe el arranque con ADC independientes y el piloto HTTPS con dos Cloudflare Quick Tunnels. Remote Config distribuye un par de destinos con autorización firmada y caducidad. La rotación de direcciones se aplica al siguiente uso de Retrofit sin recompilar. Los orígenes Java escuchan en loopback.

Una vez configurada la identidad de operador, inicia y supervisa el piloto con `./scripts/Infrastructure.ps1 Start -AuthorizeRemote`. Detén el piloto desde otra terminal con `./scripts/Infrastructure.ps1 Stop -AuthorizeRemote`. El primer comando expone los túneles y publica sus direcciones. El segundo revoca el par de la sesión y detiene sus procesos. Ejecuta `./scripts/Test-RemoteConfig.ps1` para comprobar en local la actualización atómica, los conflictos y la revocación con una plantilla simulada. App Check se mantiene en observación y Crashlytics se compila con recopilación desactivada por defecto.

## Firma y release

`scripts/Build-Release.ps1` usa una credencial cifrada del perfil local o solicita las contraseñas en la terminal. Compara el certificado JKS con el APK anterior, incorpora la clave pública de autorización de destinos y verifica el resultado con `apksigner`. El APK y su suma SHA-256 quedan en `build/release`. ADB Reverse se utiliza para conectar un dispositivo USB con los servicios de depuración.

El [release anterior](https://github.com/Nxcho777/DeepSource-LMJJ/releases/tag/v1.0-ev4) conserva su APK firmado y sus instrucciones de ejecución.

## Colaboración

- José Dolorier, Jonathan Illanes, Matías Rojas y Lucas Saá.
- [Repositorio GitHub](https://github.com/Nxcho777/DeepSource-LMJJ) y [tablero Trello](https://trello.com/b/Et6gt57B/deepsourceapp).
