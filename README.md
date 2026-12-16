# DeepSource

[**Descargar DeepSource 1.4.0 para Android (.apk firmada)**](https://github.com/Nxcho777/DeepSource-LMJJ/releases/download/v1.4.0/DeepSource.apk)

DeepSource organiza proyectos y tareas y registra horas mediante la aplicación Android o su widget. La app usa Kotlin, Jetpack Compose y Room. Dos servicios Spring Boot aplican las reglas del catálogo, el historial y el avance sobre Cloud Firestore. Firebase Authentication gestiona la identidad y Spring Security controla las operaciones del API.

La APK publicada admite Android 7.0 (API 24) o posterior. Usa el paquete `cl.duoc.deepsource` y `versionCode 5`. [Publicación v1.4.0](https://github.com/Nxcho777/DeepSource-LMJJ/releases/tag/v1.4.0) · [Instalación](RELEASE.md#distribución-y-comprobación) · [Verificación de firma y SHA-256](RELEASE.md#verificación-de-deepsource-140)

**Integrantes del EFT DSY1105:** José Dolorier, Jonathan Illanes, Matías Rojas y Lucas Saá. [Evidencia de colaboración](#colaboración)

## Contenido

- [Funcionalidades](#funcionalidades-e-interfaz)
- [Tecnologías](#tecnologías)
- [Arquitectura](#arquitectura-acceso-y-persistencia)
- [Instalación y ejecución local](#entorno-local)
- [Endpoints propios](#endpoints-propios)
- [API externa](#api-externa)
- [Pruebas y cobertura](#pruebas)
- [Producción](#controles-de-producción)
- [Firma y distribución](#firma-y-release)
- [Documentación técnica](#documentación-técnica)
- [Colaboración](#colaboración)

## Funcionalidades e interfaz

- **Cuenta y administración.** Registro, verificación de correo, inicio de sesión, recuperación de contraseña y edición de perfil. El directorio para administradores permite gestionar roles y asignaciones.
- **Proyectos y tareas.** El catálogo separa activos, completados y archivados. El detalle ofrece pestañas horizontales de Historial, Participantes, Detalles y Tareas. Las acciones disponibles dependen del rol y la asignación. Al crear un proyecto se pueden definir tareas iniciales o conservar «Trabajo general».
- **Registro de horas.** La app y el widget con cronómetro comparten la sesión y la cola de sincronización. Al aceptar el comprobante en la app, se vuelve a Proyectos con el filtro Activos. El calendario incorpora feriados de Chile. Las notificaciones nativas incluyen avisos de cambios mediante FCM cuando está habilitado.
- **Widget adaptable.** Cronómetro con anillo animado, selector de proyectos y tareas, inicio, pausa, reanudación y finalización. Incluye diseños adaptados al espacio disponible, persistencia por cuenta y recuperación de guardados interrumpidos sin duplicar horas.
- **Interfaz adaptable.** La navegación respeta los márgenes del sistema. Los formularios y diálogos se adaptan al teclado y al espacio disponible, con desplazamiento para el contenido y acciones que pueden ocupar varias líneas. Crear y Guardar usan turquesa sólido, Editar y Eliminar conservan acciones diferenciadas dentro de las tarjetas y la confirmación destructiva usa rojo sólido. Los diálogos conservan el desenfoque híbrido y el oscurecimiento del fondo.
- **Estados de carga.** La caché del usuario permanece visible durante la actualización. La carga inicial sin datos muestra un esqueleto animado.

## Tecnologías

| Componente | Tecnologías |
| --- | --- |
| Aplicación móvil | Kotlin, Jetpack Compose, Material 3 |
| Arquitectura Android | ViewModel, StateFlow, Navigation Compose |
| Persistencia local | Room, SQLite |
| Sincronización | WorkManager, Retrofit, OkHttp |
| Backend | Java 17, Spring Boot, Spring Security |
| Identidad | Firebase Authentication |
| Base de datos remota | Cloud Firestore |
| Servicios adicionales | Firebase Cloud Messaging, Remote Config, App Check |
| Infraestructura | Docker, Google Cloud Run, Artifact Registry |
| Calidad y seguridad | JUnit, Robolectric, JaCoCo, Gitleaks, OSV, GitHub Actions |

## Arquitectura, acceso y persistencia

Android organiza la interfaz Compose mediante navegación y ViewModels. Los repositorios coordinan Retrofit, Room y WorkManager. Projects y Tasks comparten la capa de seguridad Spring y acceden a Firestore con identidades de servicio. Las variantes Android separan Firebase Emulator Suite en `debug` de Firebase y los destinos HTTPS firmados en `release`. [Mapa del código](docs/PROJECT_CONTEXT.md)

Los endpoints REST requieren el ID token de Firebase en `Authorization: Bearer …`. Ambos servicios comprueban identidad, correo verificado, estado de la cuenta y rol vigente. Los administradores gestionan catálogo, asignaciones y roles. Los jefes gestionan tareas y pueden cerrar proyectos asignados. Los colaboradores consultan proyectos asignados y registran sus propias horas. Los supervisores consultan el historial y avance de sus proyectos asignados. Los colaboradores ven sus propios registros y el total del proyecto. Administradores, jefes y supervisores autorizados reciben el detalle de equipo.

### Firestore y sincronización

- `projects` gestiona proyectos, perfiles, asignaciones e historial. `tasks` aplica el CRUD y las reglas de tareas. La relación proyecto–tarea se comprueba mediante transacciones de Firestore con la identidad del servicio. Los microservicios no requieren una ruta HTTP entre ellos.
- Firestore guarda perfiles, asignaciones, proyectos, tareas y las horas en `projects/{id}/entries/{entryId}`. La escritura idempotente y el incremento de minutos confirmados ocurren en la misma transacción. La baja lógica conserva los registros y el cierre comprueba el avance confirmado.
- Room usa una base privada por UID. El widget usa la misma cuenta y la misma cola local. Un registro nuevo queda `PENDING` con UUID estable. WorkManager reintenta al recuperar red y el refresco del catálogo concilia con Firestore. El registro pasa a `SYNCED` cuando aparece en el historial remoto. Una denegación definitiva lo marca `REJECTED`. Si el permiso al proyecto se retira, se purgan sus datos locales en la siguiente lectura autorizada. La app no puede observar una revocación mientras está desconectada.
- El historial de otros participantes y sus nombres se mantienen en memoria durante la sesión autorizada. Las horas preexistentes quedan como `LOCAL_ONLY`. Los datos históricos requieren asociación explícita de propietario antes de cualquier importación.
- `firestore.rules` deniega acceso directo al negocio y `firestore.indexes.json` define la consulta de historial por UID y fecha. Aplica ambos archivos al aprovisionar un proyecto real. Los SDK de servidor usan IAM, con identidades separadas y permisos de datos mínimos. `tasks` necesita lectura de usuarios de Firebase Auth y lectura, creación y actualización de documentos. `projects` requiere además actualizar roles de Auth y eliminar documentos de asignación. Firestore IAM se aplica al ámbito del recurso y la autorización por proyecto se aplica en los servicios.

### Endpoints propios

En desarrollo, Projects escucha en `http://127.0.0.1:8081` y Tasks en `http://127.0.0.1:8082`. Tasks atiende las rutas de la fila Tareas y Projects atiende las demás. La APK firmada obtiene los orígenes HTTPS autorizados para cada servicio mediante Firebase Remote Config. [Código Android](app/src/main/) · [Projects](backend/projects/) · [Tasks](backend/tasks/) · [Destinos firmados](docs/CLOUD_RUN.md#destinos-firmados-y-respaldo)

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

Los roles de API son `ADMIN`, `PROJECT_MANAGER`, `COLLABORATOR` y `SUPERVISOR`. El registro comienza como colaborador sin proyectos asignados. El primer administrador de un entorno real se aprovisiona desde un entorno de confianza con Firebase Admin SDK y ADC. Para pruebas aisladas, el script de integración genera las cuentas necesarias en Auth Emulator.

En Android, `ADMIN` accede a **Perfil → Administrar usuarios**. El directorio permite buscar por nombre, correo o UID. Cada cambio de rol, asignación o baja de asignación requiere confirmación. El servidor valida el rol vigente para cada llamada y bloquea la modificación del rol propio.

### API externa

Retrofit consulta los feriados de Chile en Nager.Date mediante `GET https://nagerholidays.com/api/v4/Holidays/CL/{year}`. El calendario sigue disponible si la consulta falla. [Cliente HTTP Android](app/src/main/java/cl/duoc/deepsource/data/remote/CatalogApi.kt)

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

## Pruebas

DeepSource 1.4.0 registra 86 pruebas JVM de Android, 14 de Projects y 6 de Tasks aprobadas. JaCoCo acredita una cobertura del 86,10 % sobre las fuentes de lógica seleccionadas (2398/2785 líneas) y del 61,09 % global (4988/8165 líneas).

[Auditoría de seguridad aprobada en eft](https://github.com/Nxcho777/DeepSource-LMJJ/actions/runs/49777853782).


```powershell
.\gradlew.bat -p backend/projects test bootJar
.\gradlew.bat -p backend/tasks test bootJar
.\gradlew.bat :app:ev4UnitCoverage :app:assembleDebug :app:assembleDebugAndroidTest
.\scripts\Measure-AndroidCoverage.ps1
```

El XML de JaCoCo se genera en `app/build/reports/coverage/test/debug/report.xml`. El resumen incluye línea global y fuentes de lógica escrita. Los repositorios y pantallas tienen pruebas separadas.

GitHub Actions descarga y verifica los SDK instrumentados de API 28 y 35 antes de `:app:testDebugUnitTest`. Para reproducirlo desde Bash, ejecuta `bash scripts/security/fetch-robolectric-sdks.sh build/robolectric-sdks` y pasa `"-PDS_ROBOLECTRIC_SDK_DIR=$PWD/build/robolectric-sdks"` a Gradle. Con esa propiedad, la JVM lee ambos JAR del directorio local. La ejecución habitual sin esa propiedad usa el resolvedor Maven de Robolectric. [Descarga previa](scripts/security/fetch-robolectric-sdks.sh) · [Guía de Robolectric](https://robolectric.org/blog/2023/11/11/improving-android-all-downloading/)

Consulta el [estado de validación](docs/PROJECT_CONTEXT.md#estado-de-validación) para distinguir la última regresión local de la evidencia histórica. La [aceptación del APK](RELEASE.md#distribución-y-comprobación) se realiza en un dispositivo físico.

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

### GitHub Actions

El workflow **Auditoría de seguridad** se activa en push a `eft` y en PR dirigidas a esa rama. Declara también ejecución manual, disponible cuando el workflow existe en la rama predeterminada. Usa Ubuntu 24.04, un límite de 20 minutos y permiso `contents: read`. Gitleaks revisa el historial alcanzable y los archivos del checkout con redacción completa. El pipeline genera inventarios de las dependencias resueltas de Android, Projects y Tasks para contrastarlas con OSV. Ejecuta las pruebas JVM y comprueba sus informes JUnit, prueba la persistencia HTTP tras reiniciar los servicios con Firebase Emulator Suite y valida los manifiestos y Remote Config simulado. La firma y la distribución tienen su propio procedimiento. [Workflow](.github/workflows/security.yml) · [Resultados de validación](docs/PROJECT_CONTEXT.md#estado-de-validación)

## Controles de producción

Projects y Tasks se desplegaron en Cloud Run Santiago. Auth, Firestore, FCM y Remote Config pertenecen al proyecto Firebase Spark `deepsource-eft`. Cloudflare permanece como respaldo. [Revisiones y verificación del despliegue](docs/PROJECT_CONTEXT.md#producción-y-distribución) · [Cloud Run](docs/CLOUD_RUN.md) · [Configuración de Firebase](docs/firebase-produccion.md)

## Firma y release

La APK 1.4.0 corresponde al código Android integrado mediante el PR #4. El tag `v1.4.0` apunta a `01c2085`. El JKS original está bajo custodia privada, fuera del repositorio y de los artefactos públicos. El operador autorizado indica su ruta mediante `-Keystore` durante la firma. [Checksum publicado](https://github.com/Nxcho777/DeepSource-LMJJ/releases/download/v1.4.0/SHA256SUMS.txt) · [Procedimiento de firma](RELEASE.md#firma-y-artefactos)

## Documentación técnica

| Documento | Contenido |
| --- | --- |
| [Arquitectura y contexto](docs/PROJECT_CONTEXT.md) | Organización del código, componentes y validaciones. |
| [Operación y release](RELEASE.md) | Compilación, firma, instalación y distribución. |
| [Infraestructura Cloud Run](docs/CLOUD_RUN.md) | Aprovisionamiento, despliegue y recuperación. |
| [Auditoría y cumplimiento](docs/CLOUD_RUN_AUDIT.md) | Diagnóstico técnico y matriz de cumplimiento del EFT. |
| [Seguridad](docs/seguridad.md) | Controles, auditorías y protección de datos. |
| [Firebase en producción](docs/firebase-produccion.md) | Configuración de identidad, datos y servicios. |

## Colaboración

La planificación del equipo está en Trello. El historial de la entrega incluye, entre otros, los cambios de José Dolorier en el widget (`4ee8c3f`) y de Lucas Saá en perfiles y asignaciones (`33a5b6d`). En una copia local, `git shortlog -sn v1.4.0` muestra los commits por identidad de autor. [Historial de v1.4.0](https://github.com/Nxcho777/DeepSource-LMJJ/commits/v1.4.0/) · [Tablero Trello](https://trello.com/b/Et6gt57B/deepsourceapp)

Para el cierre documental del EFT, queda completar la atribución de aportes por integrante y confirmar con el docente el canal para acreditar la ubicación privada del JKS, la conformidad del equipo de cuatro y la exclusividad del tema. Queda por confirmar la entrega grupal y los formularios individuales en AVA. [Matriz EFT](docs/CLOUD_RUN_AUDIT.md#cumplimiento-del-eft-dsy1105)
