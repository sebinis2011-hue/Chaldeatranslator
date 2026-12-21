# FGO scene-aware translation routing

## Why this change exists

The screen OCR pipeline already groups adjacent visual fragments into paragraph blocks and retains a separate screen rectangle for each block. The translation stage previously sent each OCR batch with instructions that explicitly prohibited combining context, then cached a result by source text alone. That made ambiguous Japanese lines vulnerable to losing the subject, pronoun reference, speaker continuity, and scene tone.

## New flow

1. OCR still detects and assembles visual blocks. DialogueBlockAssembler remains responsible for reading order and geometry.
2. Once the frame is stable, FgoDialogueContextBuilder collects all recognized blocks from that frame in reading order.
3. Every batch translation receives the shared scene context while retaining stable [[OCR_NNN]] markers. The model is asked to translate each segment separately but use neighboring fragments to interpret references and tone.
4. The renderer still places each Spanish result over its own original OCR bounds. The contextual text is never used to change geometry.
5. Cache keys now include the scene-context fingerprint. A short ambiguous line from a different scene cannot silently reuse a translation produced under unrelated context.

## Routing policy

FgoTranslationRouter currently chooses between a fast prompt and a scene-context prompt. Both use the already loaded local GGUF engine. This is intentionally a low-memory first stage: it does not load multiple large models concurrently.

A future multi-model registry can route the same task to separate installed GGUF engines (for example, a small fast translator and a larger narrative model), but that must wait until each model has a verified Android runtime, memory profile, and FGO benchmark result. Model names are not treated as integrated merely because they appear in the research shortlist.

## Current limitations

- Speaker-name extraction is not yet a dedicated structured field. The full frame text is shared as context, but explicit speaker attribution still needs its own OCR/layout tests.
- The active model is selected from the persistent local model catalog (Index-Translate 2B, Hy-MT3 1.8B, PLaMo 3 Translate 0.8B or 2B). Models are imported manually and only one is loaded at a time.
- OCR remains PaddleOCR in this branch. Meiki PRs #25 and #26 remain isolated and untouched.
- The change has not yet been validated against live FGO on the Vivo V2436.

## Validation gates

- Unit tests verify reading-order context, empty-fragment filtering, and fast/contextual route selection.
- Android CI must compile the app and run unit tests.
- On-device tests must compare the same FGO captures before/after: OCR text, segment order, Japanese residuals, translation fidelity, per-dialogue latency, peak memory, and stale-overlay behavior.
- Do not merge into main until the Vivo test confirms that dialogue continuity improves without an unacceptable latency increase.
