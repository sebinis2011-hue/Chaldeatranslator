# Evaluación de motores OCR: japonés e inglés (FGO)

Rama: `fix/traduccion-es-ocr-terminologia` · Issue: #13 (hallazgo 5) · Actualizado: 30 dic 2026

## Objetivo

Decidir qué motor OCR lee japonés y cuál inglés en la pantalla de FGO, adoptando lo mejor de cada uno y gestionando sus desventajas. Este documento sustituye al borrador del PR #48, que se escribió antes de que MeikiOCR estuviera integrado.

## Motores evaluados

### 1. MeikiOCR (integrado, PR #43)

- Especialista en texto japonés de videojuegos (`meiki.text.detect.v0` + `meiki.text.recognition.v0`, ONNX Runtime), re-implementado de forma independiente en `dev/chaldea/ocr/meiki/`.
- **Licencias:** el código de referencia del proyecto MeikiOCR es Apache-2.0 y aquí no se copia ningún fichero suyo; los **pesos de los modelos son LGPL-3.0**. No van dentro del APK: se descargan en el primer uso a almacenamiento privado, con verificación SHA-256 (`MeikiOcrModelManager`). Quien distribuya una compilación con los pesos incluidos debe cumplir la LGPL-3.0 para esos ficheros (véase `THIRD_PARTY_NOTICES.md`).
- **Límites documentados:** máximo **64 cajas** por imagen y **48 caracteres por línea**; texto vertical en beta (menos preciso que el horizontal); sin soporte documentado de inglés.
- **Rol:** motor principal de japonés dentro de la fusión.

### 2. PaddleOCR PP-OCRv6 ONNX (integrado)

- Cubre japonés e inglés con un único modelo det+rec fijado por SHA-256; no depende de Google Play Services. Código vendorizado bajo Apache-2.0.
- La detección por cuadriláteros reconoce cajas horizontales y rotadas/verticales, pero el motor no expone la dirección de escritura y el texto vertical largo pierde precisión.
- **`PP-OCRv6-tiny` no soporta japonés** (sí lo hace la variante small, que es la que se usa). No se debe sustituir por tiny para ahorrar tamaño.
- **Rol:** respaldo dentro de la fusión y motor único si el usuario elige «Solo PaddleOCR» o si MeikiOCR no se puede preparar.

### 3. Fusión Meiki + Paddle por región (`FusionOcrEngine`)

Un único motor unificado. No se elige el resultado de un motor entero: cuando ambos
se ejecutan, sus regiones se emparejan por solape de caja (`overlapRatio` ≥ 0,3,
intersección sobre la caja menor) y **cada línea conserva la mejor lectura**
(`chooseRegion`):

- Solo un lado leyó japonés → gana ese lado (Meiki es el especialista JP; Paddle recupera japonés que Meiki perdió).
- Ambos leyeron japonés → gana Meiki, salvo que su línea llegue al límite de ajuste (~48 caracteres) y Paddle haya leído más: entonces Meiki la truncó.
- Ninguno leyó japonés → gana Paddle (consciente de espacios), pero solo si no perdió más de la mitad de las letras que Meiki vio. Esto repara el inglés sin espacios y con erratas de Meiki («Butwemightbeabletogetsomeinformationfomthe» → «But we might be able to get some information from the»).

Las líneas que solo aparecen en Paddle recuperan texto que Meiki no detectó (se
descartan si son ruido de un solo carácter o duplican una línea con solape).

**Cuándo se paga la segunda pasada.** Por defecto es perezosa (`needsSecondaryOpinion`):
solo se ejecuta Paddle cuando el resultado de Meiki es poco fiable — vacío, solo latino
sin japonés, alcanza el tope de 64 cajas, o tiene una línea cerca del límite de ajuste.
Un diálogo japonés normal con SKIP/LOG/AUTO **no** la activa.

**Modo precisión.** `OcrOptions.preferAccurateRecognition` fuerza la segunda pasada en
cada fotograma y fusiona siempre. Medido en escritorio sobre 38 imágenes reales de
capítulos (Fuyuki→Solomón de la Parte 1.0, Pseudo-Singularidades 1.5 y Lostbelts 2.0)
descargadas de Atlas Academy: el recall sube de **0,916** (perezoso) a **0,958**
(forzado). La mejora viene de líneas que Meiki descarta o lee mal en arte estilizado
(p. ej. `war101_header`: Meiki leyó `邪竜有年戦争オルレアン` y perdió `第一特異点 A.D.1431`;
Paddle leyó `邪竜百年戦争オルレアン` + la línea que faltaba).

**Por qué no es el modo por defecto.** El coste de la segunda pasada es real: medido en
la misma máquina, Paddle tarda aproximadamente lo mismo que Meiki (≈0,5-1,3 s por
captura), de modo que fusionar siempre **duplica la latencia por fotograma**. Además,
en el diálogo de historia (el caso de uso real) fusionar siempre produce **el mismo
texto** que la política perezosa —el emparejamiento JP/JP devuelve la línea de Meiki—,
así que no aporta nada ahí. Por eso el modo precisión queda opt-in para pantallas con
arte estilizado, no activado por defecto.

**Límite conocido:** una pantalla inglesa donde Meiki lea por error un carácter japonés
conserva el resultado de Meiki. Para jugar en NA sigue siendo mejor elegir el modo
Inglés (NA).

- **Rol:** motor por defecto en AUTO y JP.

### 4. ML Kit Text Recognition v2 Latin (`MlKitLatinOcrEngine`)

- El mejor lector on-device de texto latino de interfaz: rápido, líneas nítidas y modelo incluido en el APK.
- **Licencia y distribución:** ML Kit es **software propietario de Google**; no es de código abierto y por eso **la compilación no es apta para F-Droid** mientras la dependencia esté presente.
- No soporta japonés ni texto vertical. Con una pista explícita ja/zh/ko lanza `INVALID_INPUT` en lugar de devolver texto ilegible. No expone confianza (`TextRegion.confidence` queda `null`).
- **Rol:** motor del modo EN (`SOURCE_NA`), con respaldo al motor principal si no se puede inicializar.

### 5. ML Kit v2 Japanese (descartado)

- Añade un AAR grande por script y no soporta de forma fiable el japonés vertical (tategaki), común en cartas y Noble Phantasms.

### 6. Tesseract y OCR VLM de escritorio (descartados)

- Tesseract queda lejos en texto renderizado de juegos; los OCR VLM de escritorio ocupan varios GB y son inviables en el teléfono.

## Decisión

| Modo (ajuste «Idioma de la pantalla») | Motor | Pista de idioma |
| --- | --- | --- |
| Automático | Fusión Meiki + Paddle (o Paddle solo) | `ja` |
| Japonés (JP) | Fusión Meiki + Paddle (o Paddle solo) | `ja` |
| Inglés (NA) | ML Kit Latin → respaldo al motor principal | `en` |

- El orden de lectura (filas arriba→abajo, izquierda→derecha; columnas verticales derecha→izquierda) lo resuelve `ReadingOrderSorter`.
- `LanguageHeuristics` solo cuenta scripts (ja/en) para el diagnóstico; no registra contenido de pantalla.
- La inserción del español la resuelve `OverlayLayoutSolver` con autosize de 9 a 14 sp: el parche crece con la longitud traducida, reserva el doble de altura y se recorta a la pantalla. La zona ampliada se rellena con el color del panel.

## Auto-captura

La captura incluía la propia capa de traducción, de modo que el OCR leía su español y descartaba el diálogo («no traduce nada»). Ahora la capa se oculta 120 ms antes de leer el fotograma que va al OCR y se vuelve a mostrar enseguida. Un filtro de cambio de luminancia, calculado sobre el fotograma visible, evita parpadear en una pantalla quieta; con una traducción visible se fuerza una captura limpia cada 1,5 s para detectar que el diálogo de debajo cambió.

## Corpus de prueba y banco OCR de escritorio

El corpus real de imágenes vive en `ocr-tests/` y se descarga con
`scripts/fetch_ocr_corpus.py` desde Atlas Academy (JP). Solo baja **títulos y
arte promocional** (banners/cabeceras), nunca guiones ni texto de trama, así que
el corpus no filtra spoilers:

- `fgo_chapters/`: banners y cabeceras de la historia principal — Parte 1.0,
  Epic of Remnant (1.5), Parte 2.0 (Lostbelt) y Ordeal Call + Capítulo Final.
- `fgo_events/`: banners de evento (`event_war_*`), incluidos los del modo Main
  Interlude. Los ~68 banners de los eventos más antiguos **no están alojados** en
  el servidor estático de Atlas (404 definitivo) y no se pueden obtener de esa
  fuente.
- `fgo_jp/`, `fgo_en/`, `fgo_story/`: capturas reales de diálogo y UI (JP y NA).

`scripts/ocr_benchmark.py` mide sobre ese corpus, con **Tesseract JP/EN como
stand-in de escritorio**, el tiempo de reconocimiento por imagen y por carácter,
la tasa de detección de texto y la latencia de la capa de traducción local
(resolución de glosario + construcción de prompt). Es un arnés de línea base,
no el motor de la app.

Resultados (179 imágenes, Tesseract 5, PSM 3, reescalado x2, máquina de CI):

| Corpus | Motor | Imágenes | Detección | ms/imagen | ms/carácter | Recall títulos |
| --- | --- | --- | --- | --- | --- | --- |
| Global | jpn | 179 | 44 % | 119 | 15,2 | — |
| Global | eng | 179 | 44 % | 103 | 11,2 | — |
| Capítulos | jpn | 48 | 60 % | 168 | 12,0 | 0,138 |
| Eventos | jpn | 109 | 27 % | 115 | 16,1 | 0,041 |
| Diálogo JP | jpn | 6 | 83 % | 393 | 18,0 | — |
| Historia NA | eng | 13 | 92 % | 795 | 18,7 | — |

Traducción local (glosario + prompt): mediana **2,3 ms**.

**Conclusión.** Tesseract mide bien la **latencia** pero su **recall sobre el
arte de título estilizado de FGO es casi nulo**: el banner es arte con degradados
y brillos, no texto plano, y ni el reescalado ni el binarizado (gris/Otsu) lo
rescatan. Esto confirma por qué la app usa MeikiOCR/PaddleOCR y descarta
Tesseract. Sobre capturas de UI y diálogo (detección 83-100 %) Tesseract sí lee el
texto, de ahí que el corpus mezcle ambos tipos de imagen.

## Pendiente de validar en el dispositivo

La precisión, el parpadeo de la capa y los tiempos reales no se pueden medir en CI; deben comprobarse en un teléfono con FGO (JP y NA).

## Referencias

- ML Kit Text Recognition v2 (Android): https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- Idiomas soportados por ML Kit v2: https://developers.google.com/ml-kit/vision/text-recognition/v2/languages
- PP-OCRv5/v6 multilingüe (PaddlePaddle): https://paddlepaddle.github.io/PaddleOCR/main/en/version3.x/algorithm/PP-OCRv5/PP-OCRv5.html
- MeikiOCR (OCR japonés para videojuegos): https://github.com/rtr46/meikiocr
- Técnica de ocultar el overlay antes de capturar (referencia externa): https://github.com/ciddwd/overlay-translator
