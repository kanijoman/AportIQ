# Operaciones y seguridad

## Entornos

Separar configuración y credenciales de desarrollo, paper y real. El entorno por defecto debe ser no operativo y sin capacidad de enviar órdenes reales. Los secretos se gestionan fuera del repositorio mediante variables seguras o un gestor de secretos.

## Configuración

Mantener un `.env.example` sin valores reales y documentar cada variable: propósito, entorno y nivel de sensibilidad. Validar configuración al arrancar; no imprimir secretos.

## Datos privados

Extractos bancarios, posiciones reales, saldos, identificadores personales y credenciales nunca se guardan en Git, Issues, fixtures o logs. Excluir datos locales con `.gitignore` y mantener backups cifrados fuera del repositorio.

## Observabilidad

Registrar ejecuciones de jobs, fuente y antigüedad de datos, versiones de estrategia, decisiones de riesgo, estado de órdenes y resultados de reconciliación. Evitar información personal y tokens en logs.

## Copias y recuperación

Definir frecuencia, cifrado, retención y prueba periódica de restauración de la base transaccional y configuración. Los backups deben permitir recuperar ledger y auditoría sin duplicar operaciones.

## Incidentes

Ante discrepancias, credenciales comprometidas, datos incorrectos o comportamiento anómalo: detener nuevas órdenes, activar kill switch, preservar trazas, revocar credenciales afectadas, reconciliar y reanudar solo con revisión explícita.
