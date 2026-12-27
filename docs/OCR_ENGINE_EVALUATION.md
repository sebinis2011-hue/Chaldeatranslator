# Evaluación de motores OCR: japonés e inglés (FGO)

Rama: `fix/traduccion-es-ocr-terminologia` · Issue: #13 (hallazgo 5) · Actualizado: 25 dic 2026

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

### 3. Fusión Meiki + Paddle (`FusionOcrEngine`, PR #43)

- MeikiOCR primero; Paddle se consulta cuando Meiki no devuelve texto reconocible, falla o **solo lee letras latinas, sin ningún carácter japonés**. En ese último caso se usa Paddle salvo que falle o devuelva menos de la mitad de las letras que vio Meiki.
- Motivo, medido en escritorio con los modelos fijados y las capturas de `ocr-tests/`: Meiki lee inglés sin espacios y con erratas («Butwemightbeabletogetsomeinformationfomthe»), y Paddle lo lee bien («But we might be able to get some information from the»). No se filtra por confianza: el inglés sin espacios de Meiki puntúa 0,78-0,82 y el japonés bien leído desde 0,90, un margen estrecho y medido con muy pocas capturas; el alfabeto es una señal más directa.
- Coste: una segunda pasada de OCR en pantallas sin japonés. Un diálogo japonés con SKIP/LOG/AUTO no la activa.
- Límite: una pantalla inglesa en la que Meiki lea por error un solo carácter japonés conserva el resultado de Meiki. Para jugar en NA sigue siendo mejor elegir el modo Inglés (NA).
- **Rol:** motor por defecto en AUTO y JP.

### 4. ML Kit Text Recognition v2 Latin (RETIRADO)

- Se retiró en la rama `fix/ocr-libre-reemplazo-es`. ML Kit es **software propietario de Google** y envía métricas de uso, datos del dispositivo e identificadores por instalación a Google (lo dicen sus propios términos). IzzySoft lo clasifica como NonFreeComp + Tracking: «la biblioteca no debe incluirse en absoluto». Por eso la compilación no era apta para F-Droid.
- Sustituto: **PaddleOCR PP-OCRv6-small (Apache-2.0) sobre ONNX Runtime**, que el proyecto ya incluía y que cubre japonés e inglés. Sin dependencia nueva.
- Evidencia externa (no medida en este proyecto): Ente sustituyó ML Kit por PaddleOCR v5 sobre ONNX Runtime; MakeACopy y Sheet (F-Droid, sin telemetría) usan PaddleOCR vía NCNN. En un estudio de 2026 (Uzhhorod) PaddleOCR bajó el WER latino de 38,07 % (ML Kit) a 22,68 %, pero ML Kit es más rápido (≈200-240 ms frente a ≈1550 ms) y más ligero en memoria. Es decir: más preciso, más lento. No se ha medido en el Vivo Y39.

### 5. ML Kit v2 Japanese (descartado)

- Añade un AAR grande por script y no soporta de forma fiable el japonés vertical (tategaki), común en cartas y Noble Phantasms.

### 6. Tesseract y OCR VLM de escritorio (descartados)

- Tesseract queda lejos en texto renderizado de juegos; los OCR VLM de escritorio ocupan varios GB y son inviables en el teléfono.

## Decisión

| Modo (ajuste «Idioma de la pantalla») | Motor | Pista de idioma |
| --- | --- | --- |
| Automático | Fusión Meiki + Paddle (o Paddle solo) | `ja` |
| Japonés (JP) | Fusión Meiki + Paddle (o Paddle solo) | `ja` |
| Inglés (NA) | PaddleOCR solo (Meiki solo lee japonés) | `en` |

- El orden de lectura (filas arriba→abajo, izquierda→derecha; columnas verticales derecha→izquierda) lo resuelve `ReadingOrderSorter`.
- `LanguageHeuristics` solo cuenta scripts (ja/en) para el diagnóstico; no registra contenido de pantalla.
- La inserción del español la resuelve `OverlayLayoutSolver` con autosize de 9 a 14 sp: el parche crece con la longitud traducida, reserva el doble de altura y se recorta a la pantalla. La zona ampliada se rellena con un degradado vertical (color justo encima y justo debajo del texto, mediana por canal, `PanelColorModel`) que continúa el parche reconstruido sin costura.

## Auto-captura

La captura incluía la propia capa de traducción, de modo que el OCR leía su español y descartaba el diálogo («no traduce nada»). Ahora la capa se oculta 120 ms antes de leer el fotograma que va al OCR y se vuelve a mostrar enseguida. Un filtro de cambio de luminancia, calculado sobre el fotograma visible, evita parpadear en una pantalla quieta; con una traducción visible se fuerza una captura limpia cada 1,5 s para detectar que el diálogo de debajo cambió.

## Pendiente de validar en el dispositivo

La precisión, el parpadeo de la capa y los tiempos reales no se pueden medir en CI; deben comprobarse en un teléfono con FGO (JP y NA).

## Referencias

- ML Kit Text Recognition v2 (Android, retirado): https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- Idiomas soportados por ML Kit v2: https://developers.google.com/ml-kit/vision/text-recognition/v2/languages
- PP-OCRv5/v6 multilingüe (PaddlePaddle): https://paddlepaddle.github.io/PaddleOCR/main/en/version3.x/algorithm/PP-OCRv5/PP-OCRv5.html
- MeikiOCR (OCR japonés para videojuegos): https://github.com/rtr46/meikiocr
- Técnica de ocultar el overlay antes de capturar (referencia externa): https://github.com/ciddwd/overlay-translator

## Estado F-Droid y telemetría

- Sin ML Kit, Firebase ni `play-services` en el APK; un paso de CI falla si reaparecen (`scripts/check_no_telemetry.sh`).
- El permiso `INTERNET` solo se usa para descargar modelos desde Hugging Face (con SHA-256 fijado); no hay analítica.
- **Pendiente de revisión para F-Droid:** `onnxruntime-android` y `org.opencv:opencv` son binarios Maven precompilados; F-Droid exige compilar desde fuente. No está verificado que pasen.
