# Android translation pipeline and auxiliary reviewer

This module adds the application-layer orchestration between the Kotlin translation core and the existing `InferenceEngine` boundary.

## Translation flow

1. Build the translation prompt from the selected narrative profile, character/context hints, and relevant Fate glossary entries.
2. Call the configured `InferenceEngine` once for the actual translation.
3. Run deterministic terminology/structure validation.
4. If the user explicitly enables the auxiliary review, call the **same engine instance** a second time with a short review prompt (160-token ceiling).
5. Return the original candidate translation plus an advisory review. The reviewer never overwrites the translation.

## Memory and concurrency

- No second GGUF is loaded.
- A coroutine Mutex serializes translation/review requests against the single native model context.
- Review is opt-in and disabled by default; it adds latency and token generation only when requested.
- If review fails, the translation and deterministic validation are still returned.
- The review is not a substitute for the deterministic validator and does not prove semantic correctness.

## Current integration boundary

The `InferenceEngine` boundary is implemented by `LlamaCppEngine`, backed by the JNI bridge in `app/src/main/cpp/chaldea_llama.cpp`. The Compose translation screen imports a GGUF, loads it, and invokes `TranslationPipeline`. This is code-level integration; it does not by itself prove that the APK builds or that a particular GGUF works on a physical device.

## Validation

Unit tests use a fake engine to verify the number and order of inference calls, review opt-in behavior, preservation of the candidate translation, and graceful reviewer failure. They do not exercise JNI, parse a real GGUF, or measure model translation quality or device performance. The native bridge bounds prompt prefill to batches of 256 tokens and caps generated tokens to the remaining context window.
