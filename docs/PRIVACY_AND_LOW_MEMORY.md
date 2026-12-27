# Privacy, Android Go and F-Droid readiness

## Network and telemetry

A source review of the Android Gradle dependencies and application code found no analytics or telemetry SDK (for example Firebase Analytics, Crashlytics, Sentry or Mixpanel). The translation service no longer writes a sample of translated screen text into its diagnostic preferences; diagnostics retain status, counts and errors locally.

The app still requests INTERNET for specific user-facing jobs:

- Download OCR model files on first use and verify their SHA-256 hashes.
- Download a GGUF only when the user explicitly selects/imports one from a source they control.
- Fetch Atlas Academy glossary data only when the user starts the optional glossary synchronization.

The OCR frame, recognized dialogue and translated dialogue are processed locally. The app does not need to send gameplay screenshots or translated text to Atlas Academy. Learned glossary candidates are stored in app-private files and are not automatically uploaded.

This is a static source/dependency review, not a packet-capture audit of every device and OS build. A future release should still include a reproducible network audit.

## FGO gameplay mode and memory handoff

The floating translator is designed to leave Fate/Grand Order in the foreground:

- The screen capture loop uses a change gate and reads only the dialogue ROI rather than running OCR on every full-screen frame.
- On Android devices flagged as low-RAM, capture polling is relaxed to about 0.9 seconds, forced dialogue refreshes to about 3.5 seconds, OCR output is capped at 20 regions per frame and translation batches at two segments.
- While a dialogue is translated, capture pauses, the OCR session is closed, and only then is the GGUF mapped. After the batch, the GGUF is unloaded before the selected OCR engine is recreated.
- The main screen no longer loads the GGUF just because the app opens or a model is imported. Manual translation loads it only when the user presses Translate.
- A small translated overlay remains visible while the game continues. New dialogue is picked up by the next clean capture; on low-RAM devices this trades some reaction speed for a smaller memory footprint.

This is sequential memory use, not simultaneous OCR + LLM inference. It reduces ChaldeaTranslator's peak memory pressure while FGO is running, but cannot force Android to reserve RAM for the game or prevent the OS from killing either app. A 1 GB Android device may not have enough memory to run FGO itself, Android's screen-capture service, OCR and even a 0.5B quantized model. The app should show the available-memory guard error rather than pretend that every 1 GB phone is supported.

## Low-memory operation

On devices Android marks as low-RAM:

- OCR uses PaddleOCR alone rather than keeping MeikiOCR and PaddleOCR sessions resident together.
- PaddleOCR uses one inference thread.
- llama.cpp uses one CPU thread and a 1,024-token context instead of the normal 2,048-token context.
- The GGUF is loaded only after a stable dialogue needs translation.
- Before mapping the GGUF, the OCR session is released and available RAM is checked. After that translation batch, the GGUF is unloaded and PaddleOCR is recreated.

The experimental Qwen2.5 0.5B Q4_0 profile is provided as a smaller general multilingual option. It is not a Fate-specific or translation-specialized model; its output quality must be benchmarked on Japanese FGO dialogue before being treated as a recommended translator. The app does not bundle model weights.

These techniques reduce simultaneous memory pressure, but they do not certify operation on every phone with 1 GB RAM. Actual available RAM, the selected GGUF's file size, Android version, OEM memory policy and OCR model memory all affect whether a translation can run. The preflight guard should fail with a clear message rather than risk an out-of-memory kill.

## Supported Android ABIs

Debug builds produce separate APKs for `arm64-v8a` and `armeabi-v7a`. The APKs are smaller than a universal APK containing both native architectures. Other ABIs are not currently built.

## F-Droid status

Google ML Kit has been removed. English and Japanese are routed through the project's local PaddleOCR/MeikiOCR stack. The OCR runtimes and models are open-source.

The project is **not yet F-Droid-ready**. The current Android build still consumes ONNX Runtime and OpenCV as prebuilt Maven Android artifacts. A reproducible F-Droid build should compile native dependencies from source or migrate the relevant OCR path to an engine packaged from source (for example MNN or NCNN), then verify that no prebuilt binaries are bundled.

For a practical reference, MakeACopy's F-Droid listing describes offline PaddleOCR and source-built native libraries: https://f-droid.org/en/packages/de.schliweb.makeacopy/

## Licensing before redistribution

The repository's `THIRD_PARTY_NOTICES.md` records GPL-3.0-derived Chaldea-OCR code, Apache-2.0 PaddleOCR code and LGPL-3.0 MeikiOCR model weights downloaded on demand. Before distributing an APK, the combined application's licensing, complete corresponding source and model-weight obligations must be reviewed. This change does not choose a root licence on the project owner's behalf.
