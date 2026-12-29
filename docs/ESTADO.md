# Estado de `fix/traduccion-es-ocr-terminologia`

Actualizado: 25 de diciembre de 2026. Base: `main` en `2f41af4`. Sin fusionar.

## Encargo

| # | Punto | Estado |
|---|---|---|
| 1 | PR #47 (disparo oficial, reintento, corte de eco, sin plantilla de chat) | Integrado |
| 2 | PR #48 (auto-captura, `OverlayLayoutSolver`, OCR híbrido, `AtlasNames`, docs) | Portado |
| 3 | MeikiOCR+Paddle, corrector, calentado, `GlossarySync`, benchmark | Conservado en el código; sin prueba en dispositivo |
| 4 | Glosario unido (180 términos, sin ids duplicados, versión 1.7.0) | Hecho |
| 5 | Base de nombres de Atlas Academy (`f673ef1`) | Incluida |
| 6 | Capítulos por `areaBoardShortcut`; notas de licencias y límites OCR | Hecho |
| 7 | `PRISON_TOWER` ya no se envía; `eventProfile` es opcional | Hecho |

Añadido fuera del encargo (commit aparte, reversible): la huella de estabilidad ya no
incluye coordenadas, porque un temblor de 1 px del OCR impedía confirmar la línea.
Contrapartida: si el mismo texto solo cambia de sitio, el parche no se recoloca.

## Pruebas

- Python (`python3 -m unittest discover -s tests`): 64 de 64.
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
