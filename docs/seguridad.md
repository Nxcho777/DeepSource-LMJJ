# Controles de seguridad de DeepSource

Los cambios se contrastan con [OWASP MASVS](https://mas.owasp.org/MASVS/) y [OWASP ASVS](https://owasp.org/projects/asvs).

| Referencia | Control comprobable |
| --- | --- |
| MASVS-STORAGE y PRIVACY | Room y temporizador separados por UID. Archivos privados del proceso. Copias y transferencias Android excluidas. Las notificaciones públicas de sesión se limpian al salir. |
| MASVS-NETWORK y RESILIENCE | Release exige HTTPS, un par de destinos firmado y vigente, y rechaza redirecciones. El entorno debug usa loopback. App Check con Play Integrity permanece en observación en el piloto. |
| MASVS-AUTH y ASVS Auth/Access Control | Token Firebase, estado de la cuenta, correo y roles actuales, autorización por recurso. App Check verifica la aplicación por separado y opera por defecto en observación. |
| ASVS API, monitoreo y errores | Cuotas por dirección de transporte y lectura/escritura por UID, respuesta 429 con `Retry-After`, auditoría de mutaciones, rechazos y resultados de App Check. Se registra la ruta parametrizada y los identificadores validados. Se omiten tokens, credenciales, consultas, cuerpos y nombres de usuarios. |
| ASVS almacenamiento y privacidad | Firestore deniega el acceso directo. El backend deja de enviar avisos a los vínculos que llevan 30 días sin renovarse. Los documentos vencidos se conservan hasta su revocación, reemplazo o una limpieza administrativa. El mensaje FCM contiene solo el tipo de aviso y la vinculación opaca. |

## Modelo de seguridad

DeepSource distribuye las responsabilidades de seguridad entre el cliente Android, los microservicios Projects y Tasks y los servicios administrados de Firebase y Google Cloud.

La autorización de las operaciones de negocio se realiza en el servidor. La interfaz adapta las acciones disponibles al rol del usuario, pero no sustituye las comprobaciones del backend.

## Autenticación y autorización

Firebase Authentication administra la identidad de los usuarios. Spring Security comprueba los tokens, el estado de la cuenta y los permisos vigentes.

Los roles ADMIN, PROJECT_MANAGER, COLLABORATOR y SUPERVISOR delimitan las operaciones disponibles. Los microservicios comprueban adicionalmente la autorización sobre los recursos solicitados.

Referencias: [FirebaseIdentity](../backend/security/src/main/java/cl/duoc/deepsource/security/FirebaseIdentity.java) y [ApiSecurity](../backend/security/src/main/java/cl/duoc/deepsource/security/ApiSecurity.java).

## Protección y persistencia de datos

Room mantiene la persistencia local separada por UID. Las reglas de Firestore restringen el acceso directo desde clientes, mientras los microservicios administran las operaciones de negocio y sus transacciones.

La sincronización conserva identificadores estables para recuperar operaciones pendientes sin duplicar registros.

Referencias: [Reglas de Firestore](../firestore.rules), [BusinessStore](../backend/security/src/main/java/cl/duoc/deepsource/security/BusinessStore.java) y [WorklogSync](../app/src/main/java/cl/duoc/deepsource/data/repository/WorklogSync.kt).

## Comunicaciones seguras

La variante release exige HTTPS y valida criptográficamente la autorización de los destinos de Projects y Tasks mediante ECDSA P-256 y SHA-256.

El cliente verifica la vigencia de la autorización, rechaza redirecciones y comprueba la identidad del servicio esperado antes de aceptar sus respuestas.

Referencias: [EndpointLease](../app/src/main/java/cl/duoc/deepsource/data/remote/EndpointLease.kt) y [operación de producción](../RELEASE.md).

## Identidades y credenciales de producción

Los microservicios desplegados utilizan identidades administradas y permisos IAM. Las claves privadas, las credenciales administrativas y el almacén de firma Android permanecen fuera del repositorio público.

App Check opera en modo de observación. Su resultado se registra sin presentar este mecanismo como un bloqueo obligatorio de todas las solicitudes.

Referencias: [Firebase en producción](firebase-produccion.md) y [Cloud Run](CLOUD_RUN.md).

## Integridad del registro desde el widget

El temporizador y sus borradores se mantienen separados por UID. Las acciones del selector comprueban la cuenta y el estado vigente, descartando respuestas obsoletas.

La recuperación de guardados utiliza un UUID estable y las comprobaciones idempotentes de Room y del servidor para evitar incrementos duplicados. Los registros rechazados o inciertos conservan el borrador para revisión, sin emitir una confirmación de horas registradas.

Los guardados heredados sin UUID permiten revisar el historial y descartar explícitamente el borrador.

## Endurecimiento del backend

- **S01.** El filtro rechaza cabeceras Authorization duplicadas o incompletas y tamaños declarados superiores a 4 MiB antes de consultar Firebase. El formato compacto se comprueba antes de invocar Firebase Admin SDK. El tope declarado deja margen para el JSON UTF-8 de hasta 100 tareas iniciales con los límites vigentes. El cuerpo sin longitud declarada sigue sujeto al lector y a los límites de plataforma. El agotamiento por dirección sale sin log de aplicación. Los 429 de UID y los rechazos tempranos registran solo estado, hasta 12 veces por estado y minuto por proceso. Las mutaciones que llegan a la aplicación conservan la auditoría. Cloud Run puede registrar y contabilizar las solicitudes aunque el filtro las rechace.
- **S02.** El historial consulta los perfiles por lotes de hasta 100 referencias en la misma transacción. Se conserva el conjunto de documentos consultados, los filtros por rol y la respuesta completa. El lote reduce viajes de red y deja pendiente el volumen de lecturas, los listados sin paginar y los viajes adicionales del catálogo de tareas.
- **S04.** Las cuotas de transporte y de UID usan almacenes acotados separados. La cuota de UID distingue lectura y escritura tras verificar la cuenta vigente. Se conserva 429 con `Retry-After: 60`. La atribución usa la dirección que ve el contenedor y omite `X-Forwarded-For`. El estado se reinicia con cada proceso. Queda por medir en Cloud Run si usuarios de redes diferentes comparten una dirección de proxy.
- **S08.** Los fallos de obtención de certificados de Auth y los códigos transitorios reconocidos del SDK devuelven 503 sin detalles. Un rechazo definitivo o no clasificado conserva 401. La cuenta autenticada que incumple una condición de autorización conserva 403. Se mantiene la comprobación de revocación, cuenta habilitada y rol vigente por solicitud. El WorkManager de la APK actual reintenta 429 y 5xx.

La auditoría se emite a los registros de proceso. El entorno de ejecución decide acceso, integridad y retención. Room se beneficia del aislamiento y de la protección del dispositivo. Los avisos FCM se despachan después de la escritura en una cola en memoria de mejor esfuerzo.

## Monitoreo y respuesta sin servicios nuevos

Revisa las métricas existentes de Cloud Run por servicio y código HTTP, las instancias activas y los errores de Auth. Contrasta los picos de 401, 429 y 503 con el consumo en Billing y las cuotas de Firebase. Conserva la ventana de tiempo y los agregados sin recopilar tokens, cuerpos ni datos de prueba. Una alerta de presupuesto ordinaria informa del gasto y carece de un tope automático. [Costos y alertas de Cloud Run](https://docs.cloud.google.com/run/docs/tips/services-cost-optimization)

En un incidente confirmado, el operador autorizado puede restringir temporalmente el ingreso del servicio afectado a `internal` con los controles existentes de Cloud Run. La APK pierde acceso público a ese servicio durante el aislamiento. Registra la configuración anterior y restáurala cuando termine el incidente. Este procedimiento no añade servicios de pago y queda fuera de la ejecución local de fase 1. [Controles de ingreso de Cloud Run](https://docs.cloud.google.com/run/docs/securing/ingress)

**Validación local de fase 1.** Con Auth y Firestore Emulator en loopback y el proyecto `demo-deepsource`, ejecutamos `gradlew.bat --offline --no-daemon -p backend/projects test --rerun bootJar`, el mismo comando para `backend/tasks` y `scripts/Test-BackendPersistence.ps1`. Pasaron 11 pruebas de Projects, 4 de Tasks y el recorrido HTTP antes y después de reiniciar ambos servicios. Gradle usó JDK 17 y Emulator Suite usó el JDK 26 disponible en este equipo.

## Inventariar dependencias y consultar OSV

Desde la raíz, con Gradle y Node.js disponibles, genera el inventario de los runtime classpaths. El script envía únicamente coordenadas Maven públicas. Advierte por separado sobre dependencias sin resolver.

```powershell
$init = (Resolve-Path scripts/security/dependency-inventory.init.gradle).Path
.\gradlew.bat -I $init :app:securityDependencyInventory
.\gradlew.bat -I $init -p backend/projects securityDependencyInventory
.\gradlew.bat -I $init -p backend/tasks securityDependencyInventory
node scripts/security/scan-osv.mjs build/osv.json app/build/security-dependencies.json backend/projects/build/security-dependencies.json backend/tasks/build/security-dependencies.json
```

Para secretos, ejecuta Gitleaks sobre el historial (`gitleaks git . --redact=100`) y sobre una copia temporal de los archivos que devuelva `git ls-files --cached --others --exclude-standard`. Evita copiar almacenes privados, dependencias y artefactos. Conserva los resultados redactados.

## Auditoría en GitHub Actions (S10)

El workflow [Auditoría de seguridad](../.github/workflows/security.yml) se activa en PR dirigidas a `eft` y en push a `eft`. La ejecución manual estará disponible cuando GitHub reconozca el workflow en la rama predeterminada. Usa un runner estándar Ubuntu 24.04 y cancela la ejecución anterior de la misma referencia. Mantiene un solo trabajo con un límite de 20 minutos. Los runners estándar son gratuitos para repositorios públicos. En repositorios privados consumen la cuota incluida y pueden generar cargos si se sobrepasa. [Facturación de GitHub Actions](https://docs.github.com/en/actions/concepts/billing-and-usage)

| Control | Criterio de aprobación |
| --- | --- |
| Gitleaks | Historial alcanzable desde el commit comprobado y archivos del checkout sin hallazgos. El binario tiene versión y SHA-256 fijados. Las reglas predeterminadas se usan con redacción del 100 %. El escaneo del workflow omite listas de exclusión del repositorio y comentarios de exención en el código. |
| Dependencias | Inventarios de `debugRuntimeClasspath` y `releaseRuntimeClasspath` de Android y `runtimeClasspath` de Projects y Tasks. OSV debe responder con un inventario completo y sin avisos. Un aviso, un alcance vacío, una dependencia sin resolver o un error de consulta falla el trabajo. El API recibe coordenadas Maven y versiones. |
| Pruebas | Android JVM, Projects y Tasks deben producir informes JUnit nuevos en sus directorios de Gradle. Gradle fuerza la ejecución de cada tarea de pruebas. El [verificador](../scripts/security/verify_junit.py) exige todas las clases de referencia y su mínimo de casos por clase. La integración HTTP comprueba persistencia antes y después del reinicio con Auth y Firestore Emulator en loopback. También se comprueban los manifiestos locales y Remote Config con transporte simulado. |

Para revisar un fallo, abre **Actions → Auditoría de seguridad** y consulta el paso correspondiente. Un hallazgo de Gitleaks exige revisar la ruta redactada y tratar la credencial según corresponda antes de aprobar. Para OSV, revisa el identificador y la versión en el log, y vuelve a ejecutar después de corregir la dependencia. Un servicio de consulta indisponible deja el control fallido. Los logs de Firebase Emulator y las credenciales ficticias quedan en el runner efímero. El workflow no configura publicación de artefactos.

Los pasos de acciones externas usan SHA completos. El workflow comienza sin permisos y concede al único trabajo `contents: read`. El checkout desactiva la persistencia de credenciales. Se usa `pull_request` y los comandos reciben valores fijos. Los JDK y Android SDK provienen de la imagen del runner, cuyas revisiones reciben actualizaciones. Firebase CLI fija la versión directa y su instalación conserva dependencias transitivas de npm. La instrumentación Android, la firma DPAPI de Windows y la entrega FCM real siguen en sus procedimientos específicos. [Uso seguro de GitHub Actions](https://docs.github.com/en/actions/reference/security/secure-use)

**Validación local de fase 2.** Pasaron `actionlint`, la sintaxis Bash, Gitleaks sobre 19 commits y el árbol de trabajo candidato, y la consulta de 338 dependencias a OSV sin avisos ni resoluciones pendientes. Un valor sintético comprobó que Gitleaks bloquea y redacta el hallazgo. Las simulaciones de OSV comprobaron los fallos por avisos, inventarios incompletos y servicio no disponible. Pasaron 77 pruebas JVM de Android, 11 de Projects, 4 de Tasks, persistencia HTTP con reinicio y las pruebas de manifiestos y Remote Config simulado. El script Bash de backend se probó con Git Bash en Windows y Emulator Suite local. Esta validación corresponde a una fase histórica. La [auditoría #11](https://github.com/Nxcho777/DeepSource-LMJJ/actions/runs/49777853782) aprobó posteriormente los controles de seguridad, las 86 pruebas JVM de Android, las 14 pruebas de Projects, las 6 de Tasks y la integración HTTP.

### Evidencia JUnit y protección de `eft`

Cada módulo crea un marcador temporal inmediatamente antes de ejecutar Gradle. En el directorio de informes de cada tarea se verifica la fecha del archivo y la fecha de ejecución registrada en el XML. Informes ausentes, antiguos, inválidos o con casos omitidos, fallidos o con errores bloquean el trabajo. Si cambia una suite, revisa junto con el cambio cualquier ajuste de su mínimo. Esta comprobación detecta omisiones accidentales. Una PR aún puede intentar modificar el workflow, el verificador, la configuración Gradle o las propias pruebas.

**Validación local de fase 2.1.** El control aceptó informes nuevos de Android JVM (77 pruebas), Projects (12) y Tasks (4). Pasaron cinco pruebas del verificador y la integración HTTP con reinicio. En la simulación del workflow, Gradle devolvió éxito sin generar XML y el paso falló tanto en Android como en el recorrido de backend. El YAML pasó `actionlint` y los scripts pasaron la comprobación de sintaxis Bash.

Para proteger el repositorio público con GitHub Free, un administrador autorizado puede aplicar estos controles en GitHub:

1. En **Settings → Rules → Rulesets**, crea una regla de ramas activa dirigida a `eft`. Exige PR para las actualizaciones, bloquea eliminaciones y force pushes, y deja vacía la lista de excepciones. Activa la revocación de aprobaciones cuando cambie la PR y exige revisión de los propietarios de código.
2. Coloca `.github/CODEOWNERS` en la rama protegida con revisores de confianza con acceso de escritura. Protege ese archivo y todos los archivos que puedan cambiar el resultado. Una regla global `*` con propietario de confianza cubre también cambios de configuración, scripts, dependencias y nuevas rutas.
3. Tras la primera ejecución hospedada, exige el check **Secretos, dependencias y pruebas** con **GitHub Actions** como origen esperado y con la rama al día. Confirma que una PR sin ese check, con evidencia fallida o sin la revisión requerida permanezca bloqueada.

La revisión externa y el check obligatorio se complementan. Seleccionar el origen del check sigue permitiendo que otra definición de GitHub Actions emita un resultado con el mismo nombre. Si la organización ya dispone de GitHub Enterprise Cloud, la regla **Require workflows to pass before merging** permite fijar un workflow en un repositorio, rama o SHA de confianza. Para que la comprobación sea independiente, el verificador y sus mínimos también deben provenir de esa fuente protegida. Esta opción requiere un plan de pago y queda fuera de esta fase. Las protecciones descritas quedan pendientes de autorización y activación remota. [Protección de ramas](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches) · [CODEOWNERS](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/about-code-owners) · [Workflows obligatorios](https://github.blog/changelog/2023-10-11-requiring-workflows-with-repository-rules-is-generally-available/)

## Resultados de validación de DeepSource 1.4.0

| Verificación | Resultado |
| --- | --- |
| Gitleaks | Sin secretos detectados en el contenido publicable y el historial escaneado. |
| OSV | Control aprobado en integración continua. |
| Pruebas JVM Android | 86 aprobadas. |
| Pruebas Projects | 14 aprobadas. |
| Pruebas Tasks | 6 aprobadas. |
| Cobertura de lógica seleccionada | 86,10 %. |
| Integración HTTP | Aprobada con Firebase Emulator Suite. |
| Firma digital del APK | Verificada. |
| Integridad SHA-256 | Verificada y publicada. |
| GitHub Actions | Auditoría #13 aprobada. |

La cobertura corresponde a la ejecución documentada de JaCoCo sobre las fuentes de lógica seleccionadas.

La auditoría automatizada no constituye una prueba de penetración integral ni garantiza la ausencia de vulnerabilidades. App Check permanece en observación. La recepción de avisos remotos mediante FCM fue comprobada por el operador en un dispositivo físico.

- [Auditoría #13](https://github.com/Nxcho777/DeepSource-LMJJ/actions/runs/49789581869)
- [Evidencias del proyecto](PROJECT_CONTEXT.md)
- [Verificación del APK](../RELEASE.md#verificación-de-deepsource-140)
- [Resumen de seguridad](../SECURITY.md)
