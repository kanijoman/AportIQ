# Evaluación e integración de brokers

## Objetivo

Comparar una lista acotada de brokers y empezar por opciones de bajo coste. Evaluar primero la viabilidad real de consulta de cartera y ejecución; no asumir que una aplicación popular dispone de API pública apta para automatización.

## Matriz de evaluación

- países y residencia admitidos;
- mercados, bolsas, instrumentos y divisas;
- tarifas, comisiones, spread, cambio, custodia y otros costes;
- tipos de órdenes, fracciones, horarios y restricciones;
- calidad, retraso y licencia de los datos;
- API oficial, autenticación, permisos, sandbox y límites;
- documentación, estabilidad, disponibilidad y soporte;
- términos que permitan el uso automatizado;
- extractos, exportación y facilidad de reconciliación.

## Trade Republic y alternativas

Trade Republic es una opción a investigar, no una decisión. Distinguir acceso a través de su app, exportación de datos, APIs oficiales y soluciones no oficiales. No basar dinero real en scraping o APIs no autorizadas/inestables sin una revisión explícita de riesgo y términos.

## Abstracción

El dominio no dependerá de un broker específico. Definir contrato común para balances, posiciones, órdenes, cancelaciones, ejecuciones, estados y reconciliación. Cada adaptador documentará capacidades que no sean comunes.

## Reglas

No guardar credenciales en código ni logs. Separar credenciales paper y real. En la primera etapa, no se transmite ninguna orden real sin aprobación humana vigente.
