# UI y marca (para Claude)
Identidad visual de AportIQ y reglas para las pantallas. Decisión de dirección: [DECISIONS.md](DECISIONS.md). Épica de UI/UX: #304.

## Mapa del documento
- Concepto y tono -> qué transmite la marca y cómo se escribe en la UI.
- Paleta y contraste -> colores de marca, temas claro/oscuro y colores semánticos con su contraste.
- Tipografía -> fuente, pesos y cifras tabulares.
- Recursos gráficos -> qué hay en `design/brand/`, cómo se regeneran y de dónde sale cada uno.
- En la app -> icono adaptativo, splash y recursos Android.
- Play Console -> gráficos de la ficha y capturas.
- Tema, formato y navegación -> tema Material 3, formateador es-ES, componentes y mapa de pestañas.
- Pendiente -> rediseño de pantallas, accesibilidad y rondas en dispositivo (sub-issues de #304).

## Concepto y tono
- Herramienta privada, sobria y fiable. Sin gamificación, sin urgencia artificial, sin confeti. Coherente con «fail closed» y la aprobación humana.
- Símbolo (dirección C, «monograma»): una `q` geométrica con el punto de la `i` en ámbar; es el «IQ» de AportIQ. Se lee bien a 48 px.
- Nombre: **AportIQ** (la `Aport` en peso medio y la `IQ` en negrita).
- Tono de los textos: español, tuteo, frases cortas y concretas; dice lo que ocurre y lo que falta («Falta la cotización de hoy»), no culpa ni alarma. Los avisos de riesgo nombran el límite y su valor.
- El ámbar es la única nota cálida: marca, «paper» y avisos. No se usa para ganancia ni pérdida.

## Paleta y contraste
Marca (`app/src/main/res/values/colors.xml`):

| Nombre | Hex | Uso |
|---|---|---|
| Grafito | `#1F2328` | fondo del icono y del splash, tema oscuro |
| Crema | `#F2EFE9` | símbolo, fondo del tema claro |
| Ámbar | `#F2A93B` | punto de la `i`, «paper», avisos |
| Azul acero | `#5B7A99` | acento secundario, datos neutros |
| Gris | `#8A9099` | bordes y texto deshabilitado (nunca texto de lectura) |

Contraste medido (WCAG 2.x; mínimo AA: 4,5:1 en texto normal, 3:1 en texto grande y componentes):

| Combinación | Ratio |
|---|---|
| Grafito sobre crema | 13,8 |
| Texto secundario `#5A6168` sobre crema | 5,5 |
| Crema sobre grafito | 13,8 |
| Gris claro `#B4B9C0` sobre grafito | 8,0 |
| Ámbar sobre grafito | 7,9 |
| Grafito sobre ámbar (botón) | 7,9 |
| Ámbar sobre crema | **1,7: no usar como texto ni icono sobre claro** |

Colores semánticos (cada uno lleva además **signo, icono o etiqueta**; nunca solo color):

| Significado | Claro sobre crema | Oscuro sobre grafito | Acompañamiento obligatorio |
|---|---|---|---|
| Ganancia | `#1B6B43` (5,7) | `#6FCF97` (8,3) | signo `+` y flecha arriba |
| Pérdida | `#B3261E` (5,7) | `#FF8A80` (6,9) | signo `−` y flecha abajo |
| Riesgo / aviso | `#8A5A00` (5,2) | `#F2A93B` (7,9) | icono de aviso y texto del límite |
| Paper (simulado) | `#3F5D7A` (6,0) | `#9DB8D4` (7,7) | etiqueta «paper» siempre visible |

## Tipografía
- **Space Grotesk** (SIL Open Font License 1.1), pesos 500 y 700. Es la fuente del logotipo y la prevista para la UI (#298).
- Importes y porcentajes con cifras tabulares (`font-feature-settings: "tnum"` / `fontFeatureSettings = "tnum"`) y alineados a la derecha; formato es-ES (`1.234,56 €`).
- El archivo de la fuente no se versiona: el logotipo va convertido a trazados.

## Recursos gráficos
Fuentes en `design/brand/` (SVG, sin binarios opacos):

| Archivo | Qué es |
|---|---|
| `icon.svg` | icono completo (fondo grafito + símbolo), base del icono de Play |
| `symbol-foreground.svg` / `symbol-monochrome.svg` | capas del icono adaptativo |
| `wordmark-light.svg` / `wordmark-dark.svg` | solo el nombre, para fondo claro y oscuro |
| `lockup-light.svg` / `lockup-dark.svg` | símbolo + nombre |
| `feature-graphic.svg` | gráfico de funciones de Play (1024×500) |
| `play/icon-512.png`, `play/feature-graphic-1024x500.png` | exportaciones para Play Console (Chrome sin cabeza sobre los SVG) |
| `build_brand.py` | genera los SVG: `python -I design/brand/build_brand.py <SpaceGrotesk[wght].ttf>` (necesita `fontTools`) |

Origen y licencias: el símbolo es dibujo propio (geometría en `build_brand.py`); el nombre y el eslogan salen de Space Grotesk (© 2020 The Space Grotesk Project Authors, OFL 1.1) convertido a trazados; no hay fotos, iconos ni imágenes de terceros. Para regenerar los PNG: `chrome --headless=new --force-device-scale-factor=1 --window-size=512,512 --screenshot=icon-512.png file:///…/icon.svg` (1024×500 para el gráfico de funciones).

## En la app
- Icono adaptativo: `mipmap-anydpi-v26/ic_launcher*.xml` con fondo `brand_graphite`, primer plano `drawable/ic_launcher_foreground.xml` y capa `monochrome` para iconos temáticos (Android 13+). La carpeta debe seguir llamándose `-v26`: con AGP 8.13 la sin calificar no se empaqueta (lint `ObsoleteSdkInt` ignorado en `app/lint.xml`).
- Splash: `androidx.core:core-splashscreen`; `Theme.AportIQ.Starting` muestra el símbolo sobre grafito y pasa a `Theme.AportIQ` (`MainActivity` llama a `installSplashScreen()`).
- Si el símbolo cambia se actualizan a mano los dos vectores (mismas coordenadas que `build_brand.py`) y se regeneran los SVG y PNG.

## Play Console
- Icono 512×512 PNG y gráfico de funciones 1024×500: los de `design/brand/play/`.
- Capturas de teléfono (mínimo 2, 16:9 o 9:16): se hacen con las pantallas rediseñadas (#300).
- Textos de la ficha y política de privacidad: ver [OPERATIONS.md](OPERATIONS.md).

## Tema, formato y navegación
- `AportIqTheme(darkTheme)` aplica la paleta de marca en claro y oscuro; `AportIqTheme.semantic` expone `SemanticColors(gain, loss, warning, paper)` (ganancia/pérdida nunca solo por color: el formateador añade signo). Sin color dinámico: la marca manda.
- `UiFormat` formatea con separadores es-ES explícitos (no depende del locale del dispositivo): `money`, `percent`, `quantity`, `date`, `dateTime`. Todo importe o porcentaje mostrado pasa por él; los textos de resumen del ViewModel migran a él con #300.
- Componentes comunes (`UiComponents.kt`): `DataCard`, `MoneyText`, `PercentText`, `ModeChip`, `StatusChip`, `StaleDataNotice`, `ConfirmDialog`. Formularios con `Field`/`ChipRow`/`FieldRow` (`FormFields.kt`).
- Navegación: barra inferior con 5 pestañas (`AppTab`): Cartera, Operaciones, Paper, Riesgo e Informes. Cabecera fija con cartera, divisa y modo («libro REAL · N cuenta(s) paper aparte»); la pestaña Paper avisa de que es simulación. La pestaña seleccionada y los borradores de formulario se conservan con `rememberSaveable`.
- Cola de propuestas paper: cada propuesta `PENDING` muestra su coste esperado (`EstimateLines`, texto de `PaperEstimateText`; cálculo en dominio `PaperOrderEstimator`, que comparte con el gate `PaperOrderCosts`): precio de referencia con su base (límite, ask o bid observado), importe y costes en la divisa del listing y, si hay tipo de cambio de valoración reciente, en la divisa base; sin FX lo dice, sin cotización de mercado invita a consultar el bid/ask (`PaperProposalEstimates` lee la caché de cotizaciones y el FX; solo informativo, no autoriza nada). Debajo, el impacto en exposición (`PaperEstimateText.exposureLines`, dominio `PaperOrderExposureEstimator`, misma proyección que el gate): exposición al instrumento e invertida, antes → después, en divisa base y como % del patrimonio; sin valoración, sin FX o con una venta sin precio valorado no hay línea (`PortfolioValuationSource`, que implementa `PreTradeInputsReader`). `PaperProposalEstimates.previews` lee reloj y FX una sola vez (estimación, venta y valoración comparten instantánea) y el ViewModel lo repite tras cada refresco del libro o de los precios, para que el % del patrimonio no quede obsoleto. Cada tarjeta muestra el resultado de los controles de riesgo (`DecisionStatusLine`, texto de `PreTradeDecisionText.queueStatus`): sin decisión, «se evalúan al aprobar»; aprobada, hora de evaluación y «válida hasta», y debajo la cotización evaluada (`PreTradeDecisionText.basisLine`: bid/ask, fuente y hora, y la guarda que caduca la aprobación); aprobada y caducada (5 min, `PreTradeDecisionRecord.isExpired`), aviso de que se evaluará de nuevo; rechazada, los motivos en español con su código. El reloj de pantalla solo refresca el texto; caduca el dominio.
- Splash (#341): `SplashHold` mantiene el splash del sistema un mínimo de 800 ms desde que arranca la activity (`setKeepOnScreenCondition`), sin sumarse a un arranque lento; en caliente la app dibuja el primer frame casi al instante y antes no llegaba a verse. El valor es ajustable (`DEFAULT_MINIMUM_MILLIS`) tras probarlo en HyperOS/Android 16.
- Cartera (#344): sin movimientos, la tarjeta «Empieza por aquí» (`FirstUseGuide`: crear cartera → primer depósito, con atajo a Operaciones); después, el «Resumen» (estado contable y valoración) arriba, la lista de carteras y, plegados, «Nueva cartera» (abierto solo si no hay ninguna) y «Cuentas de la cartera»; el filtro de movimientos va al final.
- Operaciones (#343): arriba «¿Qué quieres hacer?» con los accesos Depositar / Retirar / Comprar / Vender / Transferir (`OperationKind`, textos en español) y un formulario mínimo por acceso. Depósito y retirada: solo el importe (la cuenta es la activa del encabezado y la divisa la base; atribución y divisa en «Opciones avanzadas»). Compra y venta: selector de instrumento y listing, cantidad, precio y comisión (0 por defecto). El botón se desactiva siempre con el motivo escrito debajo (`OperationReadiness`). El alta de instrumentos, listings, clasificación y calendarios queda plegada abajo en «Instrumentos y mercados».
- Resultado de un comando (#348): un `Snackbar` (`messageSeq` hace que repetir el mismo texto siga siendo un evento) y, en Operaciones, el mensaje bajo el botón y la tarjeta «Efectivo y posiciones» arriba; el texto dice qué se registró y dónde (`OperationOutcomeText`). Los importes se limpian cuando crece `ledgerRevision`, no por el texto del mensaje.
- «Acerca de» (#349): botón en el encabezado; diálogo con versión, código de versión, compilación (release/debug) y política de privacidad (`AboutDialog`, `AboutText`).
- Contexto (#342): `ContextHeader` encabeza todas las pestañas: cartera activa (con selector si hay varias), cuenta activa con su tipo en palabras («real» / «paper (simulada)», `ContextText`) y selector de cuenta. La cuenta activa es `operationAccountId`: donde se registran las operaciones y a la que van las órdenes paper (la pestaña Paper avisa si no es paper). El filtro «Ver movimientos de» de Cartera es solo de lectura.
- Actualización de la app (#336): aviso no modal arriba de cualquier pestaña (`UpdateBanner`) cuando Play tiene una versión mayor: «Actualizar» (descarga flexible en segundo plano) / «Ahora no» (se silencia hasta cerrar la app); al terminar la descarga, «Reiniciar» para instalarla. Nada se inicia ni se reinicia solo, así que no interrumpe una aprobación; sin Play o sin red no se muestra nada.
- Copia de seguridad (#256): sección al final de la pestaña Informes, disponible aunque no haya cartera (`BackupSection`, lógica en `BackupController`): contraseña y repetición (solo en memoria, `remember`, nunca `rememberSaveable`), exportar con el selector de documentos del sistema y restaurar con un `ConfirmDialog` que avisa de que sustituirá todos los datos al reiniciar; resultados en español por `StatusMessage`.
- Las acciones destructivas o correctoras piden confirmación (`ConfirmDialog`).
- Los resúmenes multilínea del ViewModel se muestran con `SummaryBlock` (`SummaryRows`): `etiqueta — valor` o `etiqueta: valor` en dos columnas, y las líneas de dato ausente («Sin precio…», «no disponible») como aviso `StaleDataNotice`. Con el interruptor de emergencia activo, la cabecera lo avisa en todas las pestañas.

## Lista de comprobación (accesibilidad y estados)
| Comprobación | Estado |
|---|---|
| Títulos de sección con semántica de encabezado (`SectionTitle`, `DataCard`) | hecho en todas las pestañas |
| Iconos de la barra sin lectura de glifos; avisos con descripción «Aviso: …» | hecho |
| Mensajes de resultado anunciados (`StatusMessage`, región viva educada) | hecho |
| Estado nunca solo por color (signo, flecha, texto en chips y avisos) | hecho |
| Zonas táctiles ≥ 48 dp | componentes Material 3 estándar; el interruptor con etiqueta es una sola fila `toggleable` (`Role.Switch`, `minimumInteractiveComponentSize`) y la lista de carteras `selectable` (`Role.RadioButton`) |
| Filas etiqueta/valor y de acciones con fuente grande | `SummaryBlock`: etiqueta y valor con peso y saltos de línea, leídos como una frase (`SummaryRow.spoken`); `ChipRow` es un `FlowRow` (chips y botones pasan a otra línea); los textos largos junto a un botón llevan `weight(1f)` |
| Rotación y muerte de proceso sin perder formularios | `rememberSaveable` en todos los formularios; el borrador del perfil de riesgo usa `RiskProfileFormInput.Saver` |
| Estados vacío/error | mensajes de texto por pantalla; sin estado de carga visual (cadenas «Cargando…») |
| Contraste AA | verificado por `ThemeContrastTest` para cada par texto/fondo de los dos temas, los semánticos sobre sus tres superficies y los bordes (3:1) |
| Escala de fuente 200 %, apaisado y pantallas pequeñas | maquetación adaptada (filas anteriores); por verificar en dispositivo (#303) |
| Tests de UI de lo crítico | tras reactivar la suite (#230) |

## Pendiente
- MWR sin pantalla ni informe: necesita las fechas exactas de los flujos del propietario, que el informe periódico no recibe (ver REPORTING).
- Comprobaciones en dispositivo con TalkBack, fuente al 200 % y apaisado (#303); tests de Compose reactivados (#230). `FieldRow` (campos en paralelo de Operaciones e Instrumentos) no envuelve: queda por revisar en pantallas estrechas con fuente grande.
