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
- Kotlin con `kotlinc` 2.1.0 y un sustituto mínimo de JUnit y de clases Android: 116 casos, 0 fallos.
  No es la ejecución de Gradle.
- **No ejecutados:** `FgoDialoguePipelineTest`, `TranslationLatencyTest`, `GlossarySyncTest`, `ModelSelectionTest`.
- **No compilado:** el APK, el código C++ ni las clases que usan Android (incluido `FloatingTranslatorService`).
  No hay Android SDK en este entorno.

## Pendiente

1. Abrir un PR hacia `main` para que se ejecute CI (un push a `fix/*` no lo dispara).
2. Probar en el teléfono: que traduce, que el parche queda bien colocado y si el parpadeo al
   ocultar la capa molesta.
3. Revisar el modo OCR AUTO con inglés: la fusión acepta cualquier texto no vacío de MeikiOCR,
   que no tiene soporte documentado de inglés. El modo de origen NA usa ML Kit.
