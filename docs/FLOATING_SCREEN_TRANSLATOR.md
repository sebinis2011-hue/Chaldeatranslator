# Floating screen translator (Android)

## User flow

1. Import the GGUF once. ChaldeaTranslator copies it to `filesDir/models/index-translate-2b.gguf`.
2. The app restores the same file and loads the shared process-wide `ChaldeaRuntime.engine` when it starts.
3. Tap **Activar traductor flotante de pantalla**.
4. Grant Android's **Display over other apps** permission if requested.
5. Approve the system screen-capture dialog. Android requires fresh consent for each MediaProjection session.
6. Switch to FGO and tap **Traducir pantalla** in the floating panel.
7. The service hides its own overlay, captures one frame, runs on-device Latin OCR, then passes recognized text to the local TranslationPipeline. The translated text is displayed in the overlay.

## Architecture

- `FloatingTranslatorService`: foreground service with the `mediaProjection` service type.
- `MediaProjection` + `ImageReader`: capture one user-requested frame. No continuous OCR loop is run.
- ML Kit bundled Latin text recognizer: OCR model is packaged with the APK and can run offline.
- `ChaldeaRuntime`: one process-wide llama.cpp engine shared by the activity and service to avoid loading a second copy of the GGUF.
- `TranslationPipeline`: translates OCR text using the bundled Fate glossary and the saved GGUF.

## Privacy and limitations

- Screen capture starts only after the Android system consent dialog.
- The floating panel is user-controlled and can be closed to stop the foreground service and release the projection.
- Screenshots and recognized text are processed locally; this implementation does not upload them.
- Android may restrict capture of protected/secure app content. If FGO presents a protected surface, OCR may receive a blank or incomplete image.
- The initial OCR dependency recognizes Latin script. Japanese-script OCR is not included in this first implementation.
- The first frame can be affected by resolution, scaling, animation, text contrast, or the floating overlay hiding.
- This is a one-shot capture/translate action, not live subtitle replacement and not automatic text detection.
- MediaProjection consent must be requested again for every new session on Android 14+.
- Device testing is still required for Vivo/Funtouch OS overlay behavior, service lifecycle, memory use, and native inference stability.
