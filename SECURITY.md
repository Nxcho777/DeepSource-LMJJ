# Seguridad de DeepSource

DeepSource es un proyecto académico de desarrollo de aplicaciones móviles que incorpora controles de seguridad en Android, sus microservicios y la infraestructura de producción.

## Controles implementados

| Área | Protección |
| --- | --- |
| Autenticación | Firebase Authentication y validación de identidad en el servidor. |
| Autorización | Spring Security, cuatro roles y permisos por recurso. |
| Persistencia | Aislamiento de datos locales por UID y acceso a Firestore mediante los microservicios. |
| Comunicaciones | HTTPS y autorización criptográfica de los destinos del backend. |
| Integridad | Operaciones idempotentes y prevención de registros de horas duplicados. |
| API REST | Validación de solicitudes, limitación de tráfico y gestión de errores. |
| Credenciales | Custodia privada de claves, contraseñas y almacenes de firma. |
| Distribución | APK firmada digitalmente y verificación SHA-256. |
| Código fuente | Análisis de secretos, dependencias y pruebas automatizadas. |

## Verificación de seguridad

La integración continua utiliza Gitleaks para detectar posibles secretos y OSV para consultar vulnerabilidades conocidas en las dependencias.

La auditoría también verifica las pruebas automatizadas de Android, Projects y Tasks, además de la integración HTTP y la persistencia tras reiniciar los servicios.

Los controles se contrastan con OWASP MASVS y OWASP ASVS como referencias técnicas, sin constituir una certificación formal.

- [Auditoría de seguridad aprobada](https://github.com/Nxcho777/DeepSource-LMJJ/actions/runs/49789581869)
- [Historial de auditorías](https://github.com/Nxcho777/DeepSource-LMJJ/actions)

## Distribución segura

La versión 1.4.0 se distribuye mediante GitHub Releases. Su firma digital y suma SHA-256 permiten comprobar la autenticidad e integridad del artefacto.

- [Publicación oficial](https://github.com/Nxcho777/DeepSource-LMJJ/releases/tag/v1.4.0)
- [Verificación del APK](RELEASE.md#verificación-de-deepsource-140)

El repositorio público no debe contener claves privadas, contraseñas, almacenes JKS ni credenciales de producción.

## Documentación relacionada

- [Controles técnicos de seguridad](docs/seguridad.md)
- [Arquitectura y contexto](docs/PROJECT_CONTEXT.md)
- [Infraestructura Cloud Run](docs/CLOUD_RUN.md)
- [Firebase en producción](docs/firebase-produccion.md)
- [OWASP MASVS](https://mas.owasp.org/MASVS/)
- [OWASP ASVS](https://owasp.org/projects/asvs)
