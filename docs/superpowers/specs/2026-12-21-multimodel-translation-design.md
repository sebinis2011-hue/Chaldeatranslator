# Multi-model local translation design

## Intent
Add an explicit, persistent model catalog for the Android translator so the user can import and switch between supported local GGUF translation models without replacing a single hard-coded file. The current process-wide native engine remains single-model: switching always unloads the old model before loading the new one.

## Goals
- Register Index-Translate 2B, Tencent Hy-MT3 1.8B, PLaMo 3 Translate 0.8B, and PLaMo 3 Translate 2B as distinct model profiles.
- Give each profile its own prompt adapter and generation defaults.
- Preserve the selected model across process restarts.
- Keep imported model files in app-private storage with stable per-model filenames.
- Show model-specific license notices and links before first activation.
- Retain the existing dialogue-context and glossary pipeline.
- Keep the current model usable as a fallback.

## Non-goals
- Do not download multi-gigabyte models automatically in this phase.
- Do not load multiple models simultaneously.
- Do not change OCR engines or touch PRs #19, #20, #21, #24, #25, or #26.
- Do not claim on-device speed or quality before testing on the Vivo V2436.

## Approaches
1. Replace the current GGUF with one preferred model: rejected because it removes user choice and makes benchmarking difficult.
2. Load all models at once and route requests between them: rejected because memory use is unsafe on the target 8 GB phone.
3. Model catalog + one active model + model-specific prompt adapters: selected because it preserves choice and benchmarkability while respecting device memory.

## Architecture
A ModelCatalog defines stable IDs, display names, roles, model file names, licenses, repository URLs, context limits and prompt adapter IDs. TranslationPromptAdapter builds model-specific requests. Hy-MT3 uses the official English translation instruction and the GGUF's chat template. PLaMo uses complete PFML3 tags directly; the official GGUF chat template recognizes the dataset prefix and passes the message through unchanged. The existing llama.cpp GGUF chat-template path is retained: Hy-MT3 uses its embedded chat template, while PLaMo's official template passes a PFML3-prefixed user message through unchanged. JNI generation stops at the next PFML3 element marker. The UI imports a selected GGUF into a model-specific private path, stores the selected model ID, unloads the previous model before switching, and restores only the selected model on startup.

## Constraints
- One native model/context loaded at a time.
- Preserve existing JNI serialization and mutex protection.
- PLaMo is governed by the PLaMo Community License, not Apache-2.0. The license requires a legally capable accepting party or guardian/representative consent for a minor.
- Hy-MT3 1.8B uses Apache-2.0; retain license notices on redistribution.
- Do not bundle model weights in the APK.
- Existing glossary remains authoritative for Fate terminology.
- No PR merge without explicit user authorization.

## Acceptance
- Unit tests cover catalog metadata, prompt adapters, PFML3 formatting, Hy-MT3 prompt formatting, persistent model IDs, safe model switching and single-model loading behavior.
- Android CI compiles the app and runs unit tests.
- The PR clearly states that physical-device latency, memory, and translation quality remain unverified until tested on the Vivo V2436.
