# Evaluación de motores OCR: japonés e inglés (FGO)

Rama: `fix/traduccion-es-ocr-terminologia` · Issue: #13 (hallazgo 5) · Actualizado: 25 dic 2026

## Objetivo

Decidir qué motor OCR lee japonés y cuál inglés en la pantalla de FGO, adoptando lo mejor de cada uno y gestionando sus desventajas. Este documento sustituye al borrador del PR #48, que se escribió antes de que MeikiOCR estuviera integrado.

## Motores evaluados

### 1. MeikiOCR (integrado, PR #43)

- Especialista en texto japonés de videojuegos (`meiki.text.detect.v0` + `meiki.text.recognition.v0`, ONNX Runtime), re-implementado de forma independiente en `dev/chaldea/ocr/meiki/`.
- **Licencias:** el código de referencia del proyecto MeikiOCR es Apache-2.0 y aquí no se copia ningún fichero suyo; los **pesos de los modelos son LGPL-3.0**. No van dentro del APK: se descargan en el primer uso a almacenamiento privado, con verificación SHA-256 (`MeikiOcrModelManager`). Quien distribuya una compilación con los pesos incluidos debe cumplir la LGPL-3.0 para esos ficheros (véase `THIRD_PARTY_NOTICES.md`).
- **Límites documentados:** máximo **64 cajas** por imagen y **48 caracteres por línea**; texto vertical en beta (menos preciso que el horizontal); sin soporte documentado de inglés **ni de chino**.
- **Rol:** motor principal de japonés dentro de la fusión.

### 2. PaddleOCR PP-OCRv6 ONNX (integrado)

- Cubre **chino, japonés e inglés** con un único modelo det+rec fijado por SHA-256 (el diccionario de PP-OCRv6 incluye los ideogramas Han, compartidos por chino y kanji); no depende de Google Play Services. Código vendorizado bajo Apache-2.0.
- La detección por cuadriláteros reconoce cajas horizontales y rotadas/verticales, pero el motor no expone la dirección de escritura y el texto vertical largo pierde precisión.
- **`PP-OCRv6-tiny` no soporta japonés** (sí lo hace la variante small, que es la que se usa). No se debe sustituir por tiny para ahorrar tamaño.
- **Rol:** respaldo dentro de la fusión y motor único si el usuario elige «Solo PaddleOCR» o si MeikiOCR no se puede preparar.

### 3. Fusión Meiki + Paddle (`FusionOcrEngine`, PR #43)

- MeikiOCR primero, pero **solo se confía en él cuando la lectura parece japonés natural**: al menos dos kana y kana al menos la mitad de frecuentes que los ideogramas. MeikiOCR solo conoce japonés, así que en cualquier otro caso (sin texto, fallo, solo letras latinas o **ideogramas Han sin la proporción de kana propia del japonés, es decir chino**) se consulta Paddle. Se usa Paddle salvo que falle o devuelva menos de la mitad de las letras que vio Meiki.
- Motivo, medido en escritorio con los modelos fijados y las capturas de `ocr-tests/`: Meiki lee inglés sin espacios y con erratas («Butwemightbeabletogetsomeinformationfomthe»), y Paddle lo lee bien («But we might be able to get some information from the»). No se filtra por confianza: el inglés sin espacios de Meiki puntúa 0,78-0,82 y el japonés bien leído desde 0,90, un margen estrecho y medido con muy pocas capturas; el alfabeto es una señal más directa.
- **Chino (cliente CN/TW), hallazgo de la simulación Fuyuki→Salomón:** las capturas de `ocr-tests/fgo_story/` son chinas. MeikiOCR las destroza («Dr要曼», «汰・芳奇», «戈介徳島夫») y Paddle las lee bien («Dr.罗曼», «达·芬奇», «戈尔德鲁夫»). Antes de este arreglo la fusión elegía siempre Meiki —cualquier ideograma Han se clasificaba como japonés— y sobrescribía el chino correcto. Con la regla de la proporción de kana, 11 de 13 capturas usan ya Paddle.
- Coste: una segunda pasada de OCR en pantallas sin japonés. Un diálogo japonés con SKIP/LOG/AUTO no la activa.
- Límite: una pantalla **bilingüe chino + japonés** real (misma proporción de kana que el japonés auténtico, p. ej. `ex_5.jpg`/`ex_13.jpg`) conserva el resultado de Meiki; el japonés queda correcto y la parte china puede quedar maltrecha. Para jugar en NA sigue siendo mejor elegir el modo Inglés (NA).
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

## Pendiente de validar en el dispositivo

La precisión, el parpadeo de la capa y los tiempos reales no se pueden medir en CI; deben comprobarse en un teléfono con FGO (JP y NA).

## Referencias

- ML Kit Text Recognition v2 (Android): https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- Idiomas soportados por ML Kit v2: https://developers.google.com/ml-kit/vision/text-recognition/v2/languages
- PP-OCRv5/v6 multilingüe (PaddlePaddle): https://paddlepaddle.github.io/PaddleOCR/main/en/version3.x/algorithm/PP-OCRv5/PP-OCRv5.html
- MeikiOCR (OCR japonés para videojuegos): https://github.com/rtr46/meikiocr
- Técnica de ocultar el overlay antes de capturar (referencia externa): https://github.com/ciddwd/overlay-translator
