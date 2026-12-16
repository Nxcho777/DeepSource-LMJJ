# Contexto de DeepSource

La versión Android vigente es 1.4.0 (`versionCode 5`), publicada bajo el tag `v1.4.0` en el commit `01c2085`. Los microservicios conservan las revisiones de producción documentadas anteriormente.


DeepSource 1.3.0 se compiló y desplegó desde el commit `33a5b6d` de la rama `eft`. El tag publicado `v1.3.0` apunta a `b414f16`, cuyo único cambio respecto de `33a5b6d` afecta a los tres documentos de entrega. La APK histórica 1.3.0 usa el paquete `cl.duoc.deepsource`, `versionCode 4`, API mínima 24 y objetivo 35. [Comparación de commits](https://github.com/Nxcho777/DeepSource-LMJJ/compare/33a5b6d...v1.3.0) · [Configuración de Android](../app/build.gradle.kts) · [Publicación v1.3.0](https://github.com/Nxcho777/DeepSource-LMJJ/releases/tag/v1.3.0)

| Zona | Dónde mirar | Responsabilidad |
| --- | --- | --- |
| Android | [`app/src/main`](../app/src/main/), [`app/build.gradle.kts`](../app/build.gradle.kts), [`gradle/libs.versions.toml`](../gradle/libs.versions.toml) | Kotlin, Compose, navegación, ViewModels, dominio, repositorios, Retrofit, Room por UID y WorkManager. Incluye catálogo, tareas, registro e historial de horas, administración de usuarios y asignaciones, widget con cronómetro y notificaciones. Nager.Date alimenta el calendario de Chile. |
| Variantes | [`app/src/debug`](../app/src/debug/), [`app/src/release`](../app/src/release/) | `debug` usa proyecto demo, Auth Emulator y orígenes locales. `release` usa Firebase registrado, Remote Config y autorizaciones firmadas para ambos orígenes. Los adaptadores Firebase y manifiestos son específicos de variante. |
| Projects | [`backend/projects`](../backend/projects/) | Proyectos, altas con tareas iniciales, perfiles, directorio, roles, asignaciones, historial y registro de dispositivos. Puerto local 8081. |
| Tasks | [`backend/tasks`](../backend/tasks/) | CRUD de tareas y validación de la relación con el proyecto. Puerto local 8082. |
| Backend común | [`backend/security`](../backend/security/), [`firestore.rules`](../firestore.rules), [`firestore.indexes.json`](../firestore.indexes.json) | Los dos builds Spring Boot Java 17 compilan esta fuente. Comparten Firestore y transacciones, sin llamadas HTTP entre servicios. Spring valida el ID token y consulta el usuario vigente antes de aplicar rol y asignación. |
| Operación | [`scripts`](../scripts/), [Cloud Run](CLOUD_RUN.md), [RELEASE](../RELEASE.md), [seguridad](seguridad.md) | `Prepare-CloudRun.ps1` genera manifiestos e IAM entre proyectos. `Infrastructure.ps1` publica y revoca el par firmado y supervisa Cloudflare cuando se usa como respaldo. `Build-Release.ps1` incorpora el par autorizado y firma y verifica la APK. |
| Integración continua | [`.github/workflows/security.yml`](../.github/workflows/security.yml), [`scripts/security`](../scripts/security/) | Gitleaks, inventario de dependencias y consulta a OSV, JVM Android, pruebas Spring e integración HTTP con reinicio en Emulator Suite, manifiestos y Remote Config simulado. El verificador exige XML JUnit nuevos, los mínimos por suite y la ausencia de casos fallidos u omitidos. |

## Puntos de entrada

- Inicia Emulator Suite con JDK 21 para Firestore y ejecuta los servicios y Android debug con JDK 17. Usa los orígenes de loopback y la receta de `adb reverse` para un dispositivo USB. [Entorno local](../README.md#entorno-local)
- Las tareas `test` y `bootJar` de cada servicio se ejecutan con `-p backend/projects` o `-p backend/tasks`. Los JAR locales quedan en `backend/<servicio>/build/libs/<servicio>.jar`. Para Android, usa `:app:ev4UnitCoverage` y calcula el alcance de lógica seleccionada con `scripts/Measure-AndroidCoverage.ps1`. [Pruebas](../README.md#pruebas)
- Para manifiestos y publicación simulada, usa `Test-CloudRunPreparation.ps1`, `Test-CloudRunEndpoints.ps1` y `Test-RemoteConfig.ps1`. [Guía de Cloud Run](CLOUD_RUN.md) · [Firma y respaldo](../RELEASE.md)

## Widget y recuperación del cronómetro

DeepSource 1.4.0 incorpora un rediseño del widget Android con temporizador circular animado, selector de tareas desplazable y variantes adaptadas al espacio disponible. El temporizador conserva su estado por UID y widget.

Las transiciones del selector y del cronómetro se coordinan para descartar resultados obsoletos al cambiar de cuenta, proyecto o selección. La reconciliación del catálogo comprueba la disponibilidad de los proyectos y tareas.

El guardado conserva un UUID estable para recuperar operaciones interrumpidas sin duplicar minutos. Los registros rechazados o inciertos mantienen el borrador para revisión. Los estados heredados sin UUID requieren revisión y permiten un descarte explícito.

### Validación del widget 1.4.0

| Comprobación | Resultado |
| --- | --- |
| Pruebas JVM Android | 86 aprobadas, sin fallos, errores ni omisiones. |
| Cobertura de lógica escrita | 86,10 % (2398/2785 líneas). |
| Cobertura global | 61,09 % (4988/8165 líneas). |
| Pruebas de microservicios | 14 de Projects y 6 de Tasks aprobadas. |
| GitHub Actions en eft | [Auditoría #11 aprobada](https://github.com/Nxcho777/DeepSource-LMJJ/actions/runs/49777853782). |
| Lint Release | Aprobado. |
| Compilación de instrumentación | Aprobada. |
| Instrumentación dirigida al widget | Cuatro casos aprobados en Android API 37 durante la revisión técnica. |
| Dispositivo físico | Actualización firmada en Samsung Galaxy A14 5G. El operador comprobó el acceso al catálogo e historial, registro de horas desde la aplicación y el widget, notificaciones nativas, recepción de avisos remotos mediante FCM y sincronización tras recuperar la conexión, sin duplicados. |
| Instrumentación general | 31 de 37 casos aprobados durante la revisión técnica. Los seis fallos también se reprodujeron en el commit base 9e9aeda de eft. |

La actualización conserva la infraestructura de producción y los contratos REST existentes. Los resultados históricos de cobertura y backend corresponden a las ejecuciones documentadas a continuación.
## Estado de validación

### Evidencias históricas de DeepSource 1.3.0

| Alcance | Resultado registrado |
| --- | --- |
| GitHub Actions en `33a5b6d` | Gitleaks aprobado. OSV analizó el inventario completo de 338 dependencias sin avisos. Pasaron 78 pruebas JVM de Android, 14 de Projects y 6 de Tasks, la integración HTTP con reinicio de ambos servicios, los manifiestos y Remote Config simulado. [Ejecución](https://github.com/Nxcho777/DeepSource-LMJJ/actions/runs/49694442786) · [Registro del trabajo](https://github.com/Nxcho777/DeepSource-LMJJ/actions/runs/49694442786/job/153076039494) |
| Regresión en Windows con JDK 17 y Firebase Emulator Suite | Android aprobó 78 casos con los SDK instrumentados locales. JaCoCo registró **85,44 %** de líneas en las fuentes de lógica seleccionadas (2106/2465) y **59,70 %** global, incluido Compose (4663/7811). El informe local queda en `app/build/reports/coverage/test/debug/report.xml`. Projects y Tasks aprobaron 14 y 6 casos. La prueba HTTP comprobó los cuatro roles, la denegación de acceso directo a Firestore, la idempotencia y la persistencia tras reiniciar ambos servicios. [Medición de cobertura](../scripts/Measure-AndroidCoverage.ps1) · [Prueba de persistencia](../scripts/Test-BackendPersistence.ps1) |
| APK de `33a5b6d` | Pasaron `:app:lintVitalRelease` y `:app:assembleRelease` en Windows con JDK 17. Se verificaron paquete, versión, firma v2, continuidad del certificado y SHA-256. Pasó la actualización en un teléfono con Android 15. [Verificación del artefacto publicado](../RELEASE.md#verificación-de-la-apk-publicada) |

La versión 1.4.0 amplía las evidencias anteriores con pruebas funcionales realizadas por el operador en un dispositivo físico. El operador confirmó también la recepción de avisos remotos mediante FCM. La instalación limpia cuenta con su propio procedimiento de aceptación. [Procedimiento de aceptación](../RELEASE.md#distribución-y-comprobación) · [Matriz EFT](CLOUD_RUN_AUDIT.md#cumplimiento-del-eft-dsy1105)

### Regresiones corregidas antes de la entrega

- Robolectric 4.14.1 usa un descargador de SDK independiente de Gradle. Tras fallos de resolución en CI, el workflow pasó a descargar los JAR instrumentados de API 28 y 35 con sumas SHA-512 fijadas y a usar `DS_ROBOLECTRIC_SDK_DIR` para la resolución local en la JVM. En Windows se verificaron la descarga desde un directorio vacío y el rechazo ante HTTP 429 o checksum incorrecto. [Descarga verificada](../scripts/security/fetch-robolectric-sdks.sh) · [Verificador JUnit](../scripts/security/verify_junit.py)
- El SDK de Firestore normaliza la barra final de las rutas. Projects comprueba que la ruta del perfil corresponda al UID exacto y exige un UID de un solo segmento en el acceso por asignación. Se aisló el UID del caso de pertenencia del usado en la prueba administrativa. La ejecución de `33a5b6d` aprobó ambas regresiones con Emulator Suite. [Acceso a Firestore](../backend/security/src/main/java/cl/duoc/deepsource/security/BusinessStore.java) · [Suite de Projects](../backend/projects/src/test/java/cl/duoc/deepsource/projects/ProjectCrudTest.java)

## Producción y distribución

El registro de despliegue del 15 de diciembre de 2026 (hora de Santiago) asignó el 100 % del tráfico a las siguientes revisiones de Cloud Run en `southamerica-west1`, construidas desde `33a5b6d`. El respaldo de reversión conserva las revisiones anteriores y sus imágenes. [Guía de Cloud Run](CLOUD_RUN.md#4-desplegar-verificar-y-revertir)

| Servicio | Revisión con el 100 % del tráfico observado | Revisión de reversión | SHA-256 del manifiesto de imagen linux/amd64 |
| --- | --- | --- | --- |
| Projects | `deepsource-projects-git-33a5b6d` | `deepsource-projects-00001-rwj` | `58dc8c006ded921c94723e6524de4908793c14c7b584d9691d46c01c80dd9d49` |
| Tasks | `deepsource-tasks-git-33a5b6d` | `deepsource-tasks-00001-rpp` | `74c0a4d31c083f159ed3a54431441720ecfed691049a9aa9359a3d6aaa9136a9` |

- Se conservaron las URL, IAM, las identidades de ejecución, App Check en `observe`, FCM habilitado y la plantilla 34 de Remote Config con su ETag. Se comprobó el par HTTPS firmado con la clave pública incluida en la APK. Los servicios mantuvieron 1 vCPU, 1 GiB, concurrencia 8 y máximo una instancia por servicio. Las sondas sin token o con token inválido devolvieron HTTP 401 con `X-DeepSource-Service` y sin redirecciones. El registro local queda en `build/cloud-run/deploy-33a5b6d-20261215-224723/despliegue.md`.
- Tras actualizar a la APK definitiva, la sesión existente obtuvo HTTP 200 en cuenta, catálogo e historial de Projects y en catálogo y tareas de un proyecto de Tasks. Cloud Logging atribuyó las lecturas a las revisiones de la tabla. El registro local queda en `build/release/verification-33a5b6d-20261215-230125/app-smoke.json`. [Verificación de la APK](../RELEASE.md#verificación-de-la-apk-publicada)
- GitHub distribuyó `DeepSource.apk` y `SHA256SUMS.txt` como archivos del release histórico `v1.3.0`. [Descarga directa](https://github.com/Nxcho777/DeepSource-LMJJ/releases/download/v1.3.0/DeepSource.apk) · [Publicación](https://github.com/Nxcho777/DeepSource-LMJJ/releases/tag/v1.3.0)


La distribución vigente de Android es [DeepSource 1.4.0](https://github.com/Nxcho777/DeepSource-LMJJ/releases/tag/v1.4.0).
