# Controles de seguridad de DeepSource

Los cambios se contrastan con [OWASP MASVS](https://mas.owasp.org/MASVS/) y [OWASP ASVS](https://owasp.org/projects/asvs).

| Referencia | Control comprobable |
| --- | --- |
| MASVS-STORAGE y PRIVACY | Room y temporizador separados por UID. Archivos privados del proceso. Copias y transferencias Android excluidas. Las notificaciones públicas de sesión se limpian al salir. |
| MASVS-NETWORK y RESILIENCE | Release exige HTTPS, un par de destinos firmado y vigente, y rechaza redirecciones. El entorno debug usa loopback. App Check con Play Integrity permanece en observación en el piloto. |
| MASVS-AUTH y ASVS Auth/Access Control | Token Firebase, estado de la cuenta, correo y roles actuales, autorización por recurso. App Check verifica la aplicación por separado y opera por defecto en observación. |
| ASVS API, monitoreo y errores | Cuotas por dirección de transporte y lectura/escritura por UID, respuesta 429 con `Retry-After`, auditoría de mutaciones, rechazos y resultados de App Check. Se registra la ruta parametrizada y los identificadores validados. Se omiten tokens, credenciales, consultas, cuerpos y nombres de usuarios. |
| ASVS almacenamiento y privacidad | Firestore deniega el acceso directo. El backend deja de enviar avisos a los vínculos que llevan 30 días sin renovarse. Los documentos vencidos se conservan hasta su revocación, reemplazo o una limpieza administrativa. El mensaje FCM contiene solo el tipo de aviso y la vinculación opaca. |

Las cuotas tienen ventanas de un minuto, almacenamiento acotado y estado por proceso. El límite previo a la autenticación usa la dirección de transporte que ve el contenedor. Usuarios que lleguen con la misma dirección de proxy pueden compartir esa cuota. En Cloud Run queda por medir la atribución y los 429 desde redes independientes. Cualquier cambio para usar cabeceras reenviadas requiere validar primero qué proxies se consideran de confianza. La auditoría se emite a los registros de proceso. El entorno de ejecución decide acceso, integridad y retención de esos registros. Room se beneficia del aislamiento y de la protección del dispositivo. El proyecto no incorpora cifrado de base de datos independiente del sistema operativo. Los avisos FCM se despachan después de la escritura en una cola en memoria de mejor esfuerzo.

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
