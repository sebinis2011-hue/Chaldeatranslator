# Estado de `fix/traduccion-es-ocr-terminologia`

Actualizado: 30 de diciembre de 2026. Base: `main` en `2f41af4`. Sin fusionar.

## Encargo

| # | Punto | Estado |
|---|---|---|
| 1 | PR #47 (disparo oficial, reintento, corte de eco, sin plantilla de chat) | Integrado |
| 2 | PR #48 (auto-captura, `OverlayLayoutSolver`, OCR híbrido, `AtlasNames`, docs) | Portado |
| 3 | MeikiOCR+Paddle, corrector, calentado, `GlossarySync`, benchmark | Conservado en el código; sin prueba en dispositivo |
| 4 | Glosario unido (209 términos, sin ids duplicados, versión 1.9.0) | Hecho |
| 4b | Módulo de capítulos `fgo_story_chapters.json` (Parte 1.0 Fuyuki→Solomón, 1.5, 2.0 y Ordeal Call) desde Atlas Academy, traducido al español | Hecho |
| 5 | Base de nombres de Atlas Academy (`f673ef1`); regenerada a 3.0.0 (8.735 registros con Skills y Noble Phantasms) | Incluida |
| 6 | Capítulos por `areaBoardShortcut`; notas de licencias y límites OCR | Hecho |
| 7 | `PRISON_TOWER` ya no se envía; `eventProfile` es opcional | Hecho |

Añadido fuera del encargo (commit aparte, reversible): la huella de estabilidad ya no
incluye coordenadas, porque un temblor de 1 px del OCR impedía confirmar la línea.
Contrapartida: si el mismo texto solo cambia de sitio, el parche no se recoloca.

## OCR unificado (Meiki + Paddle por región)

`FusionOcrEngine` ya no elige el resultado de un motor entero: fusiona las regiones de
Meiki y Paddle por solape de caja y conserva la mejor lectura de cada línea. La segunda
pasada sigue siendo perezosa por defecto (`needsSecondaryOpinion`) y ahora también se
fuerza con `OcrOptions.preferAccurateRecognition`, un parámetro que existía en la API y
que el motor ignoraba.

Verificación en escritorio (harness Python con los pesos ONNX reales, sobre 38 imágenes
de capítulos Fuyuki→Solomón + 1.5 + 2.0 descargadas de Atlas Academy): recall medio
**0,916** con la política perezosa y **0,958** con la segunda pasada forzada. En diálogo
real de historia ambas políticas producen el mismo texto; el coste de Paddle es similar al
de Meiki, así que el modo precisión queda opt-in. Detalle en `docs/OCR_ENGINE_EVALUATION.md`.

## Pruebas

- Python (`python3 -m unittest discover -s tests`): 57 de 58 (1 error: `test_api` necesita
  `fastapi`, ausente en el entorno; no es un fallo del código).
- Glosario (`python3 scripts/validate_glossary.py`): `VALIDACIÓN OK` (módulos coherentes y
  catálogo Atlas íntegro).
- Kotlin con Gradle 8.9 y Android SDK 35 (`:app:testDebugUnitTest`, JDK 21; CI usa 17): 143 casos, 0 fallos, 0 omitidos.
  Incluye las cuatro clases que faltaban: `FgoDialoguePipelineTest` (8), `TranslationLatencyTest` (6),
  `GlossarySyncTest` (3) y `ModelSelectionTest` (5). Pasaron sin cambios en el código.
- `:app:assembleDebug` compila el APK arm64 completo, con el C++ de llama.cpp. No se ha instalado en un teléfono.
- `TranslationLatencyTest` usa un motor simulado: comprueba el límite de tokens, no el tiempo real de traducción.

## Pendiente

1. Abrir un PR hacia `main` para que se ejecute CI (un push a `fix/*` no lo dispara).
2. Probar en el teléfono: que traduce, que el parche queda bien colocado y si el parpadeo al
   ocultar la capa molesta.
3. Confirmar en el teléfono el filtro de inglés del modo AUTO: si MeikiOCR solo lee letras latinas, la fusión
   consulta PaddleOCR. Medido en escritorio con los modelos reales; falta el coste de la segunda pasada en el
   dispositivo. Detalle y límites en `docs/OCR_ENGINE_EVALUATION.md`.
4. Ejecutar `:app:testDebugUnitTest` en CI: los casos nuevos de fusión (modo precisión) solo se pueden compilar
   y correr con el Android SDK, ausente en el entorno de escritorio de esta sesión.
5. Decidir si la UI del modo precisión (`preferAccurateRecognition`) se expone como opción de usuario para
   pantallas con arte estilizado; hoy está conectado pero no hay control visible.
