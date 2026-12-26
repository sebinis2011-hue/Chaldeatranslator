# Evaluación de motores OCR: japonés e inglés (FGO)

Rama: `fix/traduccion-es-ocr-terminologia` · Issue: #13 (hallazgo 5) · Actualizado: 26 dic 2026

## Objetivo

Decidir qué motor OCR lee japonés y cuál inglés en la pantalla de FGO, adoptando lo mejor de cada uno y gestionando sus desventajas, sin integrar dependencias nuevas pesadas. La integración conserva el pipeline propio de `main` (MeikiOCR + PaddleOCR) y añade el enrutado híbrido de PR #48.

## Motores evaluados

### 1. PP-OCRv6-small ONNX (vendido, descargado por `PaddleOcrModelManager`)

- Cubre japonés e inglés con un único modelo det+rec ya fijado por SHA-256; no depende de Google Play Services.
- La detección por quads reconoce cajas horizontales y cajas rotadas/verticales, pero el motor no expone la dirección de escritura y el texto vertical largo pierde precisión.
- Limitación declarada: `OcrOptions.writingDirection` y `preferAccurateRecognition` no son consumibles por el motor vendido. El orden de lectura se resuelve fuera del motor con `ReadingOrderSorter` (hallazgo 5: parcial, no se declara soporte falso).
- **PP-OCRv6-tiny no soporta japonés**: es la variante ligera para latín/chino y queda descartada para FGO; el modelo empaquetado es la variante multilingüe `small`, que sí incluye japonés.
- **Rol adoptado: respaldo dentro de la fusión con MeikiOCR y en el modo EN**, motor único si se elige «Solo PaddleOCR», y recuperación cuando MeikiOCR lee solo letras latinas sin carácter japonés: Meiki no separa bien las palabras en inglés («Iaskyou!AreyoumyMaster?») y Paddle sí; en ese caso se usa Paddle salvo que falle o devuelva menos de la mitad de las letras vistas por Meiki. En AUTO/JP sin ese caso especial, MeikiOCR tiene prioridad.

### 2. ML Kit Text Recognition v2 Latin (dependencia `com.google.mlkit:text-recognition` ya presente)

- El mejor lector on-device de texto latino de UI: rápido, líneas nítidas y modelo incluido con el APK (sin descarga ni GMS para el reconocimiento bundled).
- No soporta japonés ni texto vertical. Con un hint explícito ja/zh/ko, `MlKitLatinOcrEngine` lanza `INVALID_INPUT` en lugar de devolver texto ilegible en silencio.
- No expone valores de confianza: `TextRegion.confidence` queda `null` (el contrato del paquete lo permite).
- **Propietario de Google**: ML Kit es software cerrado y no puede distribuirse en F-Droid sin renunciar a esta dependencia; se mantiene porque ya estaba en el proyecto y aporta el mejor reconocimiento latino.
- **Rol adoptado: motor del modo EN (`SOURCE_NA`) con fallback a Paddle/fusión si la inicialización falla.**

### 3. ML Kit v2 Japanese (descartado hoy)

- Existe un reconocedor japonés on-device (solo en v2), pero añade un AAR adicional grande por script y el texto vertical japonés (tategaki), común en cartas y Noble Phantasms de FGO, no está soportado de forma fiable: justo el caso que el juego necesita.

### 4. MeikiOCR (integrado en `main`: fusión MeikiOCR + PaddleOCR)

- Especialista en texto japonés de videojuegos (`meiki.text.detect.v0` + `meiki.text.recognition.v0`, ONNX Runtime), arquitectura pareto-óptima para CPU/GPU.
- **Límites del modelo**: máximo 64 cajas detectadas y 48 caracteres por línea; texto vertical en beta (menos preciso que horizontal), sin soporte documentado de inglés y sin port Android oficial upstream (la app usa una reimplementación propia del pipeline).
- **Licencias**: el código de referencia de MeikiOCR (`rtr46/meikiocr`) es Apache License 2.0; los pesos ONNX publicados (`meiki.text.detect.v0`, `meiki.txt.recognition.v0`) están bajo GNU **LGPL-3.0** por decisión de su autor. Los pesos no se empaquetan en el APK: `MeikiOcrModelManager` los descarga bajo demanda a almacenamiento privado tras verificar SHA-256. Quien los preempaquete debe cumplir LGPL-3.0 para los archivos del modelo.
- **Rol adoptado: motor JA primario de la fusión (`FusionOcrEngine`); si MeikiOCR no está disponible, se degrada a PP-OCRv6. PaddleOCR se consulta cuando Meiki no devuelve texto, falla o solo lee letras latinas.**

### 5. Tesseract jpn/eng y OCR VLM de escritorio (descartados)

- Tesseract queda lejos en texto renderizado de juegos (UI pequeña, antialiasing, capas translúcidas).
- Los OCR VLM que hoy lideran benchmarks en japonés vertical son modelos de escritorio de varios GB, inviables on-device en este proyecto.

## Decisión (lo mejor de ambos)

| Modo | Motor | Hint |
| --- | --- | --- |
| AUTO | Motor seleccionado en ajustes: fusión MeikiOCR → PP-OCRv6 por defecto (PP-OCRv6 puro si se elige) | `ja` |
| JP (`SOURCE_JP`) | Motor seleccionado en ajustes (fusión MeikiOCR → PP-OCRv6 por defecto; PP-OCRv6 puro si se elige) | `ja` |
| EN (`SOURCE_NA`) | ML Kit v2 Latin → fallback Paddle/fusión | `en` |

- El orden de lectura (filas horizontales arriba→abajo, izquierda→derecha; columnas verticales derecha→izquierda) lo resuelve `ReadingOrderSorter` para que el lote `[[OCR_NNN]]` respete tategaki.
- El etiquetado ja/en y los contadores por script los hace `LanguageHeuristics` (conteo de script), útil para diagnósticos y trazabilidad sin registrar contenido de pantalla (hallazgo 9). La pantalla de ajustes permite fijar el idioma de la pantalla: Automático, Inglés (NA) o Japonés (JP).
- La inserción del español sobre el hueco japonés/inglés la resuelve `OverlayLayoutSolver` + autosize 9-14 sp: el español es más largo, así que el parche crece con la longitud traducida, reserva el doble de altura y se recorta a los límites de pantalla.
- La captura oculta la capa de traducción y la burbuja durante 120 ms antes de `acquireLatestImage`, en un bucle por temporizador que siempre toma el último fotograma, para que el OCR nunca lea los parches de la propia app.

## Problemas y desventajas gestionados

- **PP-OCRv6 vertical:** menor precisión; mitigado con orden de lectura correcto y documentado como parcial (el motor no expone dirección de escritura). `PP-OCRv6-tiny` no se usa porque no soporta japonés.
- **ML Kit Latin:** solo latín, sin confidence, sin vertical y propietario (incompatible con F-Droid); mitigado con `INVALID_INPUT` explícito, router y fallback a Paddle.
- **MeikiOCR:** pesos LGPL-3.0, 64 cajas y 48 caracteres por línea como límites del modelo, vertical en beta, sin port oficial y sin soporte documentado de inglés; mitigado con la fusión (Paddle como opinión secundaria y rescate de texto solo latino) y descarga verificada de pesos sin empaquetarlos.
- **Auto-captura:** con el ciclo de captura limpia (hallazgos 1-2), ambos motores reciben frames sin los parches de traducción de la propia app.

## Referencias consultadas

- ML Kit Text Recognition v2 (Android): https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- Idiomas soportados por ML Kit v2: https://developers.google.com/ml-kit/vision/text-recognition/v2/languages
- PP-OCRv5/v6 multilingüe (PaddlePaddle): https://paddlepaddle.github.io/PaddleOCR/main/en/version3.x/algorithm/PP-OCRv5/PP-OCRv5.html
- meikiocr (OCR japonés para videojuegos): https://github.com/rtr46/meikiocr
- Modelos MeikiOCR (pesos LGPL-3.0): https://huggingface.co/rtr46/meiki.text.detect.v0 · https://huggingface.co/rtr46/meiki.txt.recognition.v0
- Port ONNX sin Python de meikiocr: https://github.com/hamstu/kimochi-meikiocr
- Técnica de ocultar el overlay antes de capturar (referencia externa): https://github.com/ciddwd/overlay-translator
