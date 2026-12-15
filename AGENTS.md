# DeepSource

## Antes de trabajar

- Comprueba la rama, `HEAD` y `git status --short --branch`. Conserva los cambios ajenos y trabaja en la rama solicitada.
- Consulta [PROJECT_CONTEXT.md](docs/PROJECT_CONTEXT.md) para ubicar el código y la evidencia. Usa [README.md](README.md) para ejecución local, endpoints y pruebas, [CLOUD_RUN.md](docs/CLOUD_RUN.md) para producción y [RELEASE.md](RELEASE.md) para firma, distribución y respaldo. La matriz EFT y el diagnóstico inicial están en [CLOUD_RUN_AUDIT.md](docs/CLOUD_RUN_AUDIT.md).
- Mantén la documentación en español. Enlaza la fuente, el comando o la evidencia existente y distingue lo observado, lo histórico y lo propuesto. Actualiza el documento dueño del dato.

## Convenciones del proyecto

- Mantén `debug` aislado con Firebase Emulator Suite y conserva los orígenes locales en loopback. Usa JDK 17 para Gradle/Android y JDK 21 para Firestore Emulator. El entorno se describe en el README.
- Conserva el contrato REST, los roles y las comprobaciones de asignación en el servidor. Firestore es la fuente remota y sus reglas bloquean el acceso directo al negocio. Room y su cola pertenecen al UID activo. Al tocar sincronización, comprueba reintentos y escrituras idempotentes.
- En `release`, preserva el paquete y certificado para actualizaciones, HTTPS y la validación criptográfica de los destinos. Trata cambios de proyecto Firebase, de clave de verificación y de configuración remota como cambios de compatibilidad.
- Mantén Firebase en `deepsource-eft` (Spark) y el cómputo en el proyecto de alojamiento identificado en [CLOUD_RUN.md](docs/CLOUD_RUN.md). Los logs, manifiestos generados, APK y archivos de operación quedan fuera del árbol publicado.
- Mantén credenciales, ADC, JKS, claves de firma, contraseñas, tokens, configuración privada y datos de pruebas fuera de Git y de las respuestas. Usa las identidades separadas de ejecución y operación que describe la guía de Firebase.

## Verificación y alcance

- Reutiliza primero la evidencia disponible. Ejecuta la comprobación más pequeña que cubra el cambio y anota entorno, alcance y resultado. Los artefactos de `build/` son locales y pueden faltar en otra copia de trabajo.
- Antes de tocar Firebase real, publicar Remote Config, abrir túneles, desplegar, activar facturación o distribuir artefactos, confirma que la solicitud autoriza esa acción. Haz commits y push cuando estén dentro del alcance solicitado.
