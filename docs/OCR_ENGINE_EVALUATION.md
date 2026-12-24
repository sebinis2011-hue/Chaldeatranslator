# Evaluación de motores OCR: japonés e inglés (FGO)

Rama: `fix/ocr-self-capture-spanish-hybrid-ocr` · Issue: #13 (hallazgo 5) · Fecha: 24 dic 2026

## Objetivo

Decidir qué motor OCR lee japonés y cuál inglés en la pantalla de FGO, adoptando lo mejor de cada uno y gestionando sus desventajas, sin integrar dependencias nuevas pesadas.

## Motores evaluados

### 1. PP-OCRv6-small ONNX (vendido, descargado por `PaddleOcrModelManager`)

- Cubre japonés e inglés con un único modelo det+rec ya fijado por SHA-256; no depende de Google Play Services.
- La detección por quads reconoce cajas horizontales y cajas rotadas/verticales, pero el motor no expone la dirección de escritura y el texto vertical largo pierde precisión.
- Limitación declarada: `OcrOptions.writingDirection` y `preferAccurateRecognition` no son consumibles por el motor vendido. El orden de lectura se resuelve fuera del motor con `ReadingOrderSorter` (hallazgo 5: parcial, no se declara soporte falso).
- **Rol adoptado: motor por defecto en AUTO y JP.**

### 2. ML Kit Text Recognition v2 Latin (dependencia `com.google.mlkit:text-recognition` ya presente y sin usar)

- El mejor lector on-device de texto latino de UI: rápido, líneas nítidas y modelo incluido con el APK (sin descarga ni GMS para el reconocimiento bundled).
- No soporta japonés ni texto vertical. Con un hint explícito ja/zh/ko, `MlKitLatinOcrEngine` lanza `INVALID_INPUT` en lugar de devolver texto ilegible en silencio.
- No expone valores de confianza: `TextRegion.confidence` queda `null` (el contrato del paquete lo permite).
- **Rol adoptado: motor del modo EN (`SOURCE_NA`) con fallback a Paddle si la inicialización falla.**

### 3. ML Kit v2 Japanese (descartado hoy)

- Existe un reconocedor japonés on-device (solo en v2), pero añade un AAR adicional grande por script y el texto vertical japonés (tategaki), común en cartas y Noble Phantasms de FGO, no está soportado de forma fiable: justo el caso que el juego necesita.

### 4. MeikiOCR (benchmark propio ya en el repo: ramas `experiment/meiki-mnn-benchmark`, PR #25/#26)

- Especialista en texto japonés de videojuegos (`meiki.text.detect.v0` + `meiki.text.recognition.v0`, ONNX Runtime), arquitectura pareto-óptima para CPU/GPU.
- Desventajas verificadas en su documentación: máximo 64 cajas detectadas y 48 caracteres por línea, texto vertical en beta (menos preciso que horizontal), sin soporte documentado de inglés y sin port Android oficial (Python/Rust).
- **Rol adoptado: candidato JA puro para un port Android futuro; no integrado.**

### 5. Tesseract jpn/eng y OCR VLM de escritorio (descartados)

- Tesseract queda lejos en texto renderizado de juegos (UI pequeña, antialiasing, capas translúcidas).
- Los OCR VLM que hoy lideran benchmarks en japonés vertical son modelos de escritorio de varios GB, inviables on-device en este proyecto.

## Decisión (lo mejor de ambos)

| Modo | Motor | Hint |
| --- | --- | --- |
| AUTO | PP-OCRv6-small | sin hint |
| JP | PP-OCRv6-small | `ja` |
| EN (`SOURCE_NA`) | ML Kit v2 Latin → fallback PP-OCRv6-small | `en` |

- El orden de lectura (filas horizontales arriba→abajo, izquierda→derecha; columnas verticales derecha→izquierda) lo resuelve `ReadingOrderSorter` para que el lote `[[OCR_NNN]]` respete tategaki.
- El etiquetado ja/en sin hint lo hace `LanguageHeuristics` (conteo de script), útil para contadores y trazabilidad sin registrar contenido de pantalla (hallazgo 9).
- La inserción del español sobre el hueco japonés/inglés la resuelve `OverlayLayoutSolver` + autosize 9-14 sp: el español es más largo, así que el parche crece con la longitud traducida, reserva el doble de altura y se recorta a los límites de pantalla.

## Problemas y desventajas gestionados

- **PP-OCRv6 vertical:** menor precisión; mitigado con orden de lectura correcto y documentado como parcial (el motor no expone dirección de escritura).
- **ML Kit Latin:** solo latín, sin confidence y sin vertical; mitigado con `INVALID_INPUT` explícito, router y fallback.
- **MeikiOCR:** sin port Android y vertical en beta; queda como hallazgo bloqueado hasta disponer de port (no se declara integrado).
- **Auto-captura:** con el ciclo de captura limpia (hallazgos 1-2), ambos motores reciben frames sin los parches de traducción de la propia app.

## Referencias consultadas

- ML Kit Text Recognition v2 (Android): https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- Idiomas soportados por ML Kit v2: https://developers.google.com/ml-kit/vision/text-recognition/v2/languages
- PP-OCRv5/v6 multilingüe (PaddlePaddle): https://paddlepaddle.github.io/PaddleOCR/main/en/version3.x/algorithm/PP-OCRv5/PP-OCRv5.html
- meikiocr (OCR japonés para videojuegos): https://github.com/rtr46/meikiocr
- Port ONNX sin Python de meikiocr: https://github.com/hamstu/kimochi-meikiocr
- Técnica de ocultar el overlay antes de capturar (referencia externa): https://github.com/ciddwd/overlay-translator
