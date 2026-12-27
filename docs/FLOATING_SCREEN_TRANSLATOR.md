# Continuous floating screen translator (Android)

## Intended use: Fate/Grand Order NA and JP

1. Import the GGUF once. ChaldeaTranslator stores it at `filesDir/models/index-translate-2b.gguf`.
2. Tap **Activar traductor flotante de pantalla**.
3. Grant the overlay permission and approve Android's screen-capture consent.
4. Switch to FGO NA or FGO JP. The floating panel remains available above the game.
5. The service samples screen frames continuously (throttled to about one frame per second), runs local OCR, waits for the recognized text to stabilize across two samples, then translates changed text.
6. Use the source selector to choose AUTO, FGO NA (Latin OCR), or FGO JP (Japanese OCR). Pause/resume and close are available in the panel.

## Architecture

- `FloatingTranslatorService`: foreground service with the `mediaProjection` service type.
- `MediaProjection` + `ImageReader`: continuous screen sampling, with a frame interval limit and only one OCR task in flight.
- Open-source OCR (MeikiOCR + PaddleOCR PP-OCRv6 on ONNX Runtime); the models are downloaded once with pinned SHA-256. No Google ML Kit and no telemetry.
- `ChaldeaRuntime`: one process-wide llama.cpp engine shared by the activity and service to avoid loading a second GGUF copy.
- `TranslationPipeline`: local translation with the bundled Fate glossary.
- OCR output is deduplicated and stabilized; if a translation is already running, only the latest changed screen text is queued.

## Privacy and limitations

- Capture begins only after Android's system consent dialog. Android requires consent again for each new MediaProjection session.
- Screenshots and recognized text are processed locally; this implementation does not upload them.
- The overlay's own visible area is filtered from OCR by its screen bounds.
- Android or a game may block capture of protected surfaces. In that case OCR can receive a blank or incomplete frame.
- Continuous sampling does not mean instantaneous subtitles. Translation latency depends on OCR and local GGUF inference speed; a new dialogue waits behind the current inference.
- The first version displays translations in the floating panel. It does not replace the game's original text pixels.
- Device testing is required for Vivo/Funtouch OS overlay behavior, battery use, sustained thermal performance, memory use, and native inference stability.
