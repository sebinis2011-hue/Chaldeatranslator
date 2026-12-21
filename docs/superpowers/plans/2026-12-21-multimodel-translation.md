# Multi-model translation implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** Add a persistent model catalog and model-specific prompt adapters for Index-Translate, Hy-MT3 1.8B, and PLaMo 3 Translate 0.8B/2B.

**Architecture:** Keep one process-wide llama.cpp engine and one loaded GGUF at a time. A catalog owns model metadata and prompt adapters own exact model-specific input formatting. The Compose UI imports each model to its own private path, persists the selected ID, and unloads before switching.

**Tech Stack:** Kotlin, Jetpack Compose, coroutines, llama.cpp JNI/C++, JUnit 4, GitHub Actions.

**Spec:** docs/superpowers/specs/2026-12-21-multimodel-translation-design.md

## Global Constraints
- Never load two model weights/contexts simultaneously.
- PLaMo prompt requests use complete PFML3 tags; the official GGUF chat template passes a PFML3-prefixed user message through unchanged.
- Hy-MT3 uses the official English translation instruction and the GGUF chat template.
- Model weights are imported by the user and never bundled in the APK.
- Keep existing OCR and unrelated PRs untouched.
- Do not claim device benchmark results without a Vivo V2436 run.

## Review Focus
- A corrupt or wrong-model GGUF must not replace a valid imported model.
- Switching models while inference is active must serialize unload/load and never overlap native contexts.
- PLaMo PFML3 tokens must not be wrapped a second time by the chat template.
- A model restored after process death must use the correct adapter and file path.
- License restrictions and minor-consent caveat must be visible without claiming the app grants a license.

---

### Task 1: Catalog and prompt adapters

**Files:**
- Create: app/src/main/java/com/sebinis2011/chaldeatranslator/translation/TranslationModels.kt
- Create: app/src/test/java/com/sebinis2011/chaldeatranslator/translation/TranslationModelsTest.kt

**Interfaces:**
- Produces ModelId, TranslationModelSpec, TranslationModelCatalog, TranslationPromptAdapter, and PromptRequest.
- Model IDs: index_translate_2b, hymt3_1_8b, plamo3_0_8b, plamo3_2b.
- Roles: existing, fast, main, quality.
- PLaMo 0.8B and 2B share PFML3 prompt formatting but distinct metadata and context sizes.

- [ ] Write tests for all four catalog entries, stable filenames, license IDs, Hy-MT3 instruction and PFML3 tags.
- [ ] Run the Android unit-test task and verify the new tests fail because catalog/adapters do not exist.
- [ ] Implement catalog and pure Kotlin prompt adapters.
- [ ] Run unit tests and verify green.
- [ ] Commit Task 1.

### Task 2: Native template mode and safe switching

**Files:**
- Modify: app/src/main/java/com/sebinis2011/chaldeatranslator/inference/InferenceEngine.kt
- Modify: app/src/main/java/com/sebinis2011/chaldeatranslator/inference/LlamaCppEngine.kt
- Modify: app/src/main/cpp/chaldea_llama.cpp
- Create: app/src/test/java/com/sebinis2011/chaldeatranslator/inference/ModelSwitchingTest.kt

**Interfaces:**
- InferenceEngine.loadModel(modelFile: File)
- LlamaCppEngine serializes unload then load; JNI stops PLaMo output at the next PFML3 element marker.
- All models use their GGUF chat template; PLaMo supplies a complete PFML3 user message.

- [ ] Write tests proving a model switch unloads the current model before loading the next and a failed load does not mark a model active.
- [ ] Run tests and verify expected failures.
- [ ] Implement explicit template mode and serialized switching.
- [ ] Run all Android unit tests.
- [ ] Commit Task 2.

### Task 3: Persistent model import and selection UI

**Files:**
- Modify: app/src/main/java/com/sebinis2011/chaldeatranslator/MainActivity.kt
- Modify: app/src/main/java/com/sebinis2011/chaldeatranslator/ChaldeaRuntime.kt
- Create: app/src/main/java/com/sebinis2011/chaldeatranslator/inference/ModelSelectionStore.kt
- Create: app/src/test/java/com/sebinis2011/chaldeatranslator/inference/ModelSelectionStoreTest.kt

**Interfaces:**
- ModelSelectionStore reads/writes the selected ModelId and imported model paths in SharedPreferences.
- Model files live under filesDir/models/<stable-file-name>.
- Model picker labels the selected model and displays license name, repository and consent note.
- Startup restores only the selected model if its file exists.
- Switching first unloads current engine, validates GGUF header, then loads with the selected adapter mode.

- [ ] Write persistence tests for default selection, selected ID and per-model path.
- [ ] Verify tests fail before implementation.
- [ ] Implement the store and update Compose UI with catalog selection/import.
- [ ] Run unit tests and Android assembleDebug.
- [ ] Commit Task 3.

### Task 4: Integration documentation and CI

**Files:**
- Create: docs/translation/MULTI_MODEL_TRANSLATION.md
- Create: docs/licenses/TRANSLATION_MODEL_LICENSES.md
- Modify: docs/translation/FGO_SCENE_CONTEXT_ROUTER.md

- [ ] Document exact roles, prompt adapters, import workflow, one-model memory policy and device validation checklist.
- [ ] Document Hy-MT3 Apache-2.0 and PLaMo Community License obligations, including guardian consent for underage acceptance.
- [ ] Run full Android CI and inspect every job result.
- [ ] Open a draft PR targeting main; do not merge.
