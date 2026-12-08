# Excepciones extraordinarias del calendario de mercado

**Fecha:** 8 de diciembre de 2026  
**Ámbito:** precios EOD, cierres decretados, cierres anticipados no programados y suspensiones.

## Principio operativo

El calendario publicado por un proveedor de datos como EODHD sirve para las sesiones programadas y las excepciones que el proveedor haya incorporado. No garantiza reflejar a tiempo una decisión gubernamental extraordinaria ni el horario operativo que finalmente aplique el mercado.

AportIQ debe tratar estas incidencias como excepciones explícitas por mercado y fecha. Un decreto gubernamental puede ser el origen jurídico, pero el comunicado del operador del mercado es la fuente operativa que confirma cómo se aplica a la negociación. Por ello, un override exige el enlace HTTPS al boletín oficial del operador; el enlace al decreto se conserva como evidencia complementaria cuando exista.

## Tipos de excepción

| Tipo | Tratamiento de la barra diaria |
|---|---|
| `FULL_CLOSURE` | No publicar precio para esa sesión, aunque EODHD devuelva una barra o su calendario indique sesión ordinaria. |
| `EARLY_CLOSE` | Asignar el timestamp de observación a la hora local de cierre indicada por el operador. Esta hora prevalece sobre la de EODHD. |
| `SUSPENSION` sin cierre final confirmado | No publicar la barra como cierre oficial. |
| `SUSPENSION` con hora final confirmada | Solo entonces se puede asignar el timestamp al cierre final confirmado. |

Los timestamps se convierten desde la hora local de la sesión usando la zona horaria IANA del listing. No se usa medianoche ni la hora de recepción como sustituto del cierre efectivo.

## Persistencia y precedencia

- Los overrides son registros append-only identificados por ID; no se sobrescribe el anuncio anterior.
- Se conserva exchange, fecha de sesión, tipo, hora final si está confirmada, URL del boletín del operador, URL del decreto si procede, instante de anuncio e instante de registro.
- Para un mismo exchange y fecha, la revisión más reciente por instante de anuncio (y después por instante de registro) es la vigente.
- Una excepción oficial prevalece sobre el calendario normal o una excepción programada comunicada por EODHD.
- La excepción debe corresponder exactamente al exchange y a la fecha de la barra; un registro fuera de ámbito se rechaza.

## Ausencia de información y frescura

- Si no hay override y EODHD no publica una barra, AportIQ no deduce por sí solo que hubo un cierre extraordinario: registra ausencia de precio y mantiene el último precio válido sujeto a la política de frescura.
- Si existe una suspensión sin hora final oficial, se conserva el último precio válido como desactualizado y no se inventa un cierre.
- Una barra de una sesión incompleta no se considera un cierre normal.
- Un precio antiguo no se convierte en fresco por el mero hecho de que el mercado haya cerrado.

## Alcance actual y límites

PR #168 incorpora el modelo de excepción, persistencia Room append-only, lookup por exchange/fecha y precedencia en el adaptador EODHD, con pruebas para cierre total, cierre anticipado que contradice el calendario del proveedor y suspensión sin cierre final.

La detección automática de decretos, lectura de boletines, verificación de autenticidad y captura automática de anuncios del operador **no están implementadas**. Los registros deben proceder de una fuente oficial verificada por una capa de ingestión futura o por una operación explícita. No se debe presentar la mera existencia del modelo como monitorización automática de mercados.

El CI unitario valida reglas de dominio, persistencia y selección del timestamp. No prueba que EODHD conozca o publique a tiempo una incidencia extraordinaria, ni sustituye una fuente oficial del operador.
