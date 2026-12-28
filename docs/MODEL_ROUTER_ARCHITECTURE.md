# Chaldea model router foundation

Status: experimental architecture, isolated from production `main`.

## Goal

Use the best available engine for each subtask without loading every model at once. The router selects a single primary translation model and may request a second, sequential review pass only when the input is ambiguous or OCR reported warnings.

## Runtime policy

1. OCR runs through the selected primary adapter.
2. A fallback OCR adapter is called only if the primary throws or returns no non-empty text. It is not run on every frame.
3. The recognized dialogue is classified using cheap signals: length, sentence count, known ambiguous glossary entries, narrative markers and OCR warnings.
4. The translation router selects FAST for short dialogue, NARRATIVE for long/complex text, or BALANCED when a specialist is unavailable.
5. REVIEW is a second pass only when policy requests it. It is sequential, never parallel with the primary model.
6. Cache the final result using source text, model ID, glossary version and context fingerprint.

## Device and memory constraints

- Do not keep multiple GGUF models resident just to choose between them.
- A model is eligible only after its file, metadata, tokenizer/runtime compatibility and on-device load have been verified.
- Model downloads and validation happen before gameplay, not in the frame loop.
- Keep PaddleOCR as production default until a same-capture benchmark proves a replacement.
- Meiki MNN PRs #25 and #26 remain separate experiments. This branch starts from `main` and does not depend on either PR.
- A reviewer must not silently rewrite a translation. It returns advisory findings; a later policy may accept a correction only after deterministic checks or a user-selected quality mode.

## Candidate catalogue (not yet runtime-enabled)

Candidates to benchmark include PLaMo 3 Translate 0.8B for fast mode, Hy-MT3 1.8B and Index-Translate 2B for balanced/narrative modes, and a small independent reviewer. Their presence in research notes is not proof that a compatible GGUF is installed or that it runs on the Vivo V2436. Populate the runtime registry only after measuring load success, latency, memory and translation quality on the same FGO benchmark set.

## Metrics required

Record per request: OCR engine and latency, translation model and load state, prompt/input token counts, inference latency, generated tokens/sec, validation warnings, review invocation, total end-to-end latency and peak memory. Report p50 and p95, not only averages.

## Current implementation boundary

This PR adds pure routing policy and an OCR fallback wrapper. It does not yet replace the current `TranslationPipeline` or change the live overlay. That integration must be a follow-up after model adapters and device benchmarks exist; otherwise selecting a model ID would be a UI promise with no working loader behind it.
