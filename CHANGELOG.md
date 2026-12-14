# Novedades de AportIQ

Una línea por cada cambio que el usuario nota, en español llano y sin números de issue ni jerga de código. La escribe el PR que hace el cambio, al final de «Sin publicar», con el formato `- [Novedad] …`, `- [Mejora] …` o `- [Corrección] …`. La release toma las líneas nuevas desde la versión anterior y las agrupa (`scripts/release.py changelog`). Un cambio interno (tests, docs, CI, refactor) no lleva línea. Tras publicar, el título «Sin publicar» se renombra a la versión.

## 0.2.0

- [Novedad] Copia de seguridad cifrada: exporta tus datos con una frase de paso y restáuralos desde la pestaña Informes.
- [Novedad] La app se organiza en pestañas (Cartera, Operaciones, Paper, Riesgo e Informes) y estrena tema propio.
- [Novedad] Las propuestas de paper trading muestran el coste estimado, el cambio de divisa y cómo variaría tu exposición antes de aprobarlas.
- [Novedad] La aprobación de una propuesta queda ligada a la cotización y los costes que viste, y se rechaza si el mercado se ha movido o ha caducado.
- [Mejora] Los resúmenes se leen en filas, con avisos más claros y mejor compatibilidad con TalkBack.
- [Mejora] El informe indica con qué datos calcula la rentabilidad TWR: número de valoraciones, periodo y mayor hueco.
- [Mejora] La cola de paper tiene controles de riesgo y caducidad, y el borrador del perfil de riesgo se puede guardar.
- [Corrección] Las rentabilidades TWR y MWR, el informe de riesgo con huecos, las reversiones y el cambio de divisa histórico se calculan con más exactitud.
- [Corrección] Una única convención de tipos de cambio y mejor redondeo en las operaciones simuladas.
- [Corrección] El valor medio negociado ya no se calcula con sesiones ausentes: en ese caso la orden se rechaza.

## 0.2.1

- [Mejora] Todas las pantallas muestran arriba la cartera y la cuenta activas, con su tipo en palabras (real o paper), y permiten cambiar de una a otra; en la pestaña Paper avisa si la cuenta activa no admite órdenes paper.
- [Mejora] Registrar operaciones es más simple: accesos «Depositar», «Retirar», «Comprar», «Vender» y «Transferir» en español, un formulario mínimo para cada uno, el aviso de qué falta cuando el botón está desactivado, y el alta de instrumentos y mercados recogida aparte.
- [Mejora] La pestaña Cartera empieza con una guía de primer uso (crear cartera y hacer el primer depósito) y un resumen arriba; los formularios de nueva cartera y de cuentas quedan plegados.
- [Corrección] La pantalla de arranque con el símbolo de AportIQ ya se ve un instante (menos de un segundo) en lugar de pasar sin notarse.
- [Novedad] La app avisa cuando hay una versión nueva en Google Play y puedes actualizarla sin salir de ella (descarga en segundo plano y reinicio solo cuando tú quieras).
- [Novedad] El informe periódico muestra la rentabilidad MWR (anualizada) junto al TWR, o explica por qué no puede calcularla.

## Sin publicar

