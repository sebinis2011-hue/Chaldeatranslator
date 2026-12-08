# Android local inference backend

## Native engine

The Android application now has a JNI adapter backed by upstream llama.cpp, fetched at the immutable commit:

`ee3a81919c06e80d264a0d5ce3b5df6e5f49d722`

CMake builds only the llama.cpp library and the Chaldea JNI bridge for `arm64-v8a`. GPU backends are intentionally disabled in this first native integration; CPU is the portable baseline. Android NDK 27.2 and CMake 3.31.6 are pinned in Gradle.

## Model lifecycle

- The app must receive an accessible local GGUF path and call `LlamaCppEngine.loadModel(File)`.
- Only one model/context can be loaded by this engine.
- Inference calls are serialized by a coroutine Mutex and a native mutex.
- Each generation clears the KV cache and uses the model's declared chat template when available. Prompt prefill is split into chunks no larger than the configured batch size, and output length is capped to the remaining context window.
- The configured context defaults to 2048 tokens and 4 threads; both are bounded.
- The optional translation review reuses this same engine/model sequentially.

## Limitations

- This initial backend is CPU-only; GPU acceleration is not enabled or claimed.
- Mid-token cancellation is not implemented yet.
- The Compose UI includes a document picker, copies the selected GGUF into app-private storage, loads it through `LlamaCppEngine`, and invokes the translation pipeline. Import and load are implemented in code but still require device validation.
- The GGUF must be compatible with the pinned llama.cpp revision. The pin includes upstream Qwen3.5 support, but Index Translate 2B must still be loaded and tested on a physical device. Actual translation quality, speed, and memory use remain unverified.
- Successful CI compilation validates the JNI and APK build, not speed, RAM use, or output quality on the user's phone.

## Build

CI installs Android SDK 35, NDK 27.2.12479018, and CMake 3.31.6, then builds the arm64 APK. The first native build downloads the pinned llama.cpp source via CMake FetchContent.
