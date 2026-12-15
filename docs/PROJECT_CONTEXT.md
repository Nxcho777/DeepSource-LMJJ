# Contexto de DeepSource

Rama `eft` con base `85d5e54`. El tag local `v1.2.0` apunta a esa base, anterior a los cambios de Cloud Run del árbol auditado. App `cl.duoc.deepsource`, versión 1.2.0, `versionCode 3`, mínimo API 24 y objetivo API 35. Contrato REST y ejecución local en el [README](../README.md).

| Zona | Dónde mirar | Responsabilidad |
| --- | --- | --- |
| Android | [`app/src/main`](../app/src/main/), [`app/build.gradle.kts`](../app/build.gradle.kts), [`gradle/libs.versions.toml`](../gradle/libs.versions.toml) | Kotlin, Compose, navegación, ViewModels, dominio, repositorios, Retrofit, Room y WorkManager. Incluye catálogo, tareas, registro e historial de horas, administración de usuarios y asignaciones, widget con cronómetro y notificaciones. Nager.Date alimenta el calendario de Chile. |
| Variantes | [`app/src/debug`](../app/src/debug/), [`app/src/release`](../app/src/release/) | `debug` usa proyecto demo, Auth Emulator y orígenes locales. `release` usa Firebase registrado, Remote Config y autorizaciones firmadas para ambos orígenes. Los adaptadores Firebase y manifiestos son específicos de variante. |
| Projects | [`backend/projects`](../backend/projects/) | Proyectos, altas con tareas iniciales, perfiles, directorio, roles, asignaciones, historial y registro de dispositivos. Puerto local 8081. |
| Tasks | [`backend/tasks`](../backend/tasks/) | CRUD de tareas y validación de la relación con el proyecto. Puerto local 8082. |
| Backend común | [`backend/security`](../backend/security/), [`firestore.rules`](../firestore.rules), [`firestore.indexes.json`](../firestore.indexes.json) | Los dos builds Spring Boot Java 17 compilan esta fuente. Comparten Firestore y transacciones, sin llamadas HTTP entre servicios. Spring valida el ID token y consulta el usuario vigente antes de aplicar rol y asignación. |
| Operación | [`scripts`](../scripts/), [Cloud Run](CLOUD_RUN.md), [RELEASE](../RELEASE.md), [seguridad](seguridad.md) | `Prepare-CloudRun.ps1` genera manifiestos e IAM entre proyectos. `Infrastructure.ps1` publica y revoca el par firmado y supervisa Cloudflare cuando se usa como respaldo. `Build-Release.ps1` incorpora el par autorizado y firma y verifica la APK. |

## Puntos de entrada

- Inicia Emulator Suite con JDK 21 mediante `firebase emulators:start --only auth,firestore --project demo-deepsource`. Sigue la receta para `bootRun`, Android debug y `adb reverse` en el [entorno local](../README.md#entorno-local). Las propiedades de ambas variantes están en [Gradle](../app/build.gradle.kts).
- Para el backend, usa las tareas `test` y `bootJar` con `-p backend/projects` o `-p backend/tasks`, y las comprobaciones de integración y persistencia. Los JAR de operación quedan en `backend/<servicio>/build/libs/<servicio>.jar`. [Pruebas](../README.md#pruebas)
- Para Android, usa `:app:ev4UnitCoverage`, `:app:lintDebug`, `:app:lintRelease` y `scripts/Measure-AndroidCoverage.ps1`. Para manifiestos, firma y publicación simulada, usa `Test-CloudRunPreparation.ps1`, `Test-CloudRunEndpoints.ps1` y `Test-RemoteConfig.ps1`. [Pruebas](../README.md#pruebas)

## Estado de validación

- Regresión local de preparación para GitHub, 14 de diciembre de 2026. Pasaron 74 pruebas JVM Android, incluidas 10 de destinos firmados. JaCoCo registró **85,42 %** en fuentes de lógica seleccionadas (2103/2462 líneas) y **62,81 %** global (4385/6981). Se generaron las APK debug, de instrumentación y release sin firmar con configuración ficticia. Pasaron `lintDebug` y `lintRelease` con advertencias, incluidas las de recursos sin uso. Las 32 pruebas instrumentadas ejecutadas corresponden a la etapa anterior. Pasaron 7 pruebas de Projects y 4 de Tasks, integración HTTP y persistencia tras reinicio con Emulator Suite, más manifiestos, arranque aislado de imágenes, destinos y Remote Config simulado.
- La APK firmada local de la auditoría anterior coincidió con su SHA-256 y el certificado previo. La conexión con Cloud Run fue confirmada por el operador. El límite de 365 días y el relevo del respaldo se prueban en el árbol actual y requieren [el corte con una APK actualizada](CLOUD_RUN.md#corte-definitivo). Quedan pendientes la aceptación física completa y la recepción FCM. App Check sigue en `observe` y la recopilación de Crashlytics se desactiva por defecto.
- Validación local del relevo sobre `2d237b5`. Pasaron 77 pruebas JVM (13 de destinos), compilaciones Android debug y release sin firma, lint de release y pruebas de Remote Config simulado. El relevo real y la firma de la APK definitiva están pendientes.
- Gitleaks 8.30.1 revisó el historial local alcanzable y el árbol candidato con resultados redactados. El inventario OSV del 13 de diciembre es histórico y registró 338 dependencias resueltas sin avisos. Las declaraciones de dependencias del árbol auditado coinciden con la base. Los informes bajo `build/` son locales e ignorados.
- La [matriz EFT](CLOUD_RUN_AUDIT.md#cumplimiento-del-eft-dsy1105) conserva la pauta y los criterios de cierre. La cobertura de lógica seleccionada supera el 80 % bajo el denominador documentado. La aceptación física y los entregables académicos requieren evidencia propia.
