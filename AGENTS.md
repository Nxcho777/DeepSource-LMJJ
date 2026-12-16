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

## Consistencia visual y tipográfica

- Usa la apariencia actual de DeepSource como referencia. Conserva textos, fuentes, tamaños, pesos, colores, logotipos, iconos, transparencias, formas y animaciones. Preserva el desenfoque híbrido y las pestañas horizontales manuales.
- Centra las etiquetas de botones y pestañas dentro de su área. Alinea los textos con sus iconos y campos y conserva la separación entre elementos vecinos.
- Corrige el espacio disponible antes de tocar el estilo tipográfico. Usa alturas mínimas, reparto de ancho y saltos de línea cuando hagan falta para que el texto se lea completo. Conserva las elipsis deliberadas en los resúmenes de una sola línea.
- Reutiliza los estilos locales con la misma apariencia y conserva la tipografía global de Material 3. Si un componente ya se lee y alinea bien, mantenlo como está.
- Comprueba el resultado en superficies compactas y amplias con fuente normal y ampliada. Incluye los diálogos y los estados que muestran textos de varias líneas.

## Jerarquía de acciones

- Usa turquesa sólido con texto tinta para Crear y Guardar. Usa texto turquesa con borde sutil para Editar y texto rojo legible con borde sutil para Eliminar. Distingue con rojo sólido la confirmación que ejecuta una eliminación.
- Reserva el ámbar para advertencias y el rojo para acciones destructivas y errores. Usa texto secundario neutral para Cancelar y un tratamiento secundario para Actualizar. Reutiliza la paleta de [Color.kt](app/src/main/java/cl/duoc/deepsource/ui/theme/Color.kt).
- Agrupa los filtros en chips o pestañas seleccionables, separados de las acciones. Equilibra los controles que comparten una fila y apílalos si su ancho impide leerlos con claridad. Centra las etiquetas y mantén áreas táctiles de al menos 48 dp.
- Mantén Editar y Eliminar dentro de la tarjeta a la que pertenecen. Conserva los permisos y las confirmaciones que controlan cada acción.

## Verificación y alcance

- Reutiliza primero la evidencia disponible. Ejecuta la comprobación más pequeña que cubra el cambio y anota entorno, alcance y resultado. Los artefactos de `build/` son locales y pueden faltar en otra copia de trabajo.
- Antes de tocar Firebase real, publicar Remote Config, abrir túneles, desplegar, activar facturación o distribuir artefactos, confirma que la solicitud autoriza esa acción. Haz commits y push cuando estén dentro del alcance solicitado.
