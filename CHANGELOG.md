# Novedades de AportIQ

Una línea por cada cambio que el usuario nota, en español llano y sin números de issue ni jerga de código. La escribe el PR que hace el cambio, al final de «Sin publicar», con el formato `- [Novedad] …`, `- [Mejora] …` o `- [Corrección] …`. Cada línea, de 90 caracteres como máximo: las notas de la release caben en los 500 de Play Console. La release toma las líneas nuevas desde la versión anterior y las agrupa (`scripts/release.py changelog`); si no caben, el resto queda plegado en «Todos los cambios». Un cambio interno (tests, docs, CI, refactor) no lleva línea. Tras publicar, el título «Sin publicar» se renombra a la versión.

## 0.2.0

- [Novedad] Copia de seguridad cifrada: exportar y restaurar desde Informes.
- [Novedad] Pestañas Cartera, Operaciones, Paper, Riesgo e Informes, y tema propio.
- [Novedad] Las propuestas paper muestran coste, divisa y efecto en la exposición.
- [Novedad] Aprobar una propuesta la liga a la cotización y caduca si el mercado se mueve.
- [Mejora] Resúmenes en filas, avisos claros y mejor soporte de TalkBack.
- [Mejora] El informe indica la base del TWR: valoraciones, periodo y hueco máximo.
- [Mejora] Controles de riesgo y caducidad en la cola paper; el perfil admite borrador.
- [Corrección] TWR, MWR, riesgo y cambio de divisa histórico más exactos.
- [Corrección] Una sola convención de tipos de cambio y mejor redondeo en paper.
- [Corrección] Sin sesiones ausentes, el valor medio negociado rechaza la orden.

## 0.2.1

- [Novedad] Aviso de versión nueva en Google Play e instalación con un toque.
- [Novedad] El informe muestra el MWR junto al TWR.
- [Mejora] Cartera y cuenta activas siempre visibles, con su tipo.
- [Mejora] Atajos para depositar, retirar, comprar, vender y transferir.
- [Mejora] Guía de primer uso y resumen arriba en Cartera.
- [Corrección] El splash de arranque ya llega a verse.

## Sin publicar

- [Corrección] Al registrar una operación se ve el resultado y el efectivo cambia a la vista.
- [Novedad] «Acerca de» muestra la versión instalada.
