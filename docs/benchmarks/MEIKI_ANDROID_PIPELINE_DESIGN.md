# Meiki Android pipeline design

## Goal

Integrate the community-converted MeikiOCR MNN 3.6.2 detector and horizontal reader into the local FGO OCR benchmark without replacing PaddleOCR or claiming accuracy gains before a reproducible A/B run.

## Module boundaries

1. **Capture coordinator**: owns the screenshot lifecycle and cancellation. It passes an immutable bitmap to the OCR pipeline and does not keep duplicate full-resolution copies.
2. **Image preprocessor**: performs aspect-preserving resize, BGR conversion, normalization and bottom/right zero-padding for the 960x544 detector input.
3. **Detector adapter**: owns only the detector MNN session. It returns candidate line boxes and confidence values, not text.
4. **Crop scheduler**: validates and clamps boxes, rejects empty crops, classifies horizontal versus vertical geometry, and sends only supported horizontal crops to the horizontal reader.
5. **Reader adapter**: owns only the horizontal reader session. It processes one line at a time on the first Android implementation to bound peak memory.
6. **Character decoder**: converts Unicode code points, maps character boxes back to screenshot coordinates, filters by confidence, suppresses overlapping duplicates and sorts characters in reading order.
7. **Result assembler**: restores original line order and returns structured text, boxes, confidence, per-stage timings and explicit unsupported-region warnings.
8. **Benchmark/report layer**: runs PaddleOCR and Meiki on the same local image set, records raw outputs and timing, and exports complete diagnostics independently of the visible text panel.

## Resource policy for the Vivo V2436

- CPU backend first; do not enable GPU until CPU inference and output parity are validated.
- Two native CPU threads maximum per active MNN session initially.
- Never hold detector and reader sessions simultaneously during the initial smoke/benchmark flow; release one before opening the other where session reuse is not required.
- Run detector and reader stages sequentially, not concurrently. Parallel model execution can increase memory pressure and thermal throttling on an 8 GB phone.
- Reader batch size is one line initially, matching the MNN model card's low-memory recommendation.
- Reuse bounded buffers where safe; avoid retaining multiple full-resolution bitmaps.
- Every stage must be cancellable at a safe boundary and report its own elapsed time and failure.
- Keep the existing PaddleOCR path independent as a fallback and benchmark baseline.

## Accuracy policy

- Port the upstream Meiki preprocessing and postprocessing rather than inventing new tensor transforms.
- Preserve detector confidence filtering, character confidence filtering, coordinate mapping, character ordering, overlap suppression and punctuation confidence handling.
- Start with upstream-compatible thresholds (detector 0.5, reader 0.1, punctuation factor 1.0) as explicit benchmark defaults. Expose tuning only after baseline results exist.
- Do not use glossary substitutions to hide OCR errors. OCR output must be measured before translation/glossary correction.
- Keep false-positive UI glyphs visible in raw benchmark output; report filtering separately so accuracy is not inflated.
- No vertical recognition claim: the currently pinned MNN package contains only detector + horizontal reader. Vertical regions must be marked unsupported until a separately pinned vertical model is added and validated.

## Validation gates

1. Full detector and reader model diagnostics are independently visible and exportable, even if one model fails.
2. Tensor input/output names and shapes match the pinned model card.
3. Unit tests cover resize/padding, coordinate mapping, invalid/empty crops, confidence filtering, overlap suppression and Japanese reading order.
4. A/B benchmark uses identical local captures and reference transcriptions; report CER, exact-line rate, false positives, missed lines, per-stage latency and peak memory where measurable.
5. Run Android CI and verify the APK installs and executes on the Vivo V2436 before considering any production switch.

## First real FGO reference set

The three user-supplied screenshots now have a provisional manual reference set and machine-readable manifest:

- `docs/benchmarks/FGO_OCR_BENCHMARK_V1.md`
- `docs/benchmarks/fgo_ocr_benchmark_v1.jsonl`

The manifest pins the original image filenames, dimensions and SHA-256 hashes. The screenshot binaries are not redistributed in the repository; import the exact originals from the user's local benchmark files and verify their hashes. The reference includes speaker nameplates and dialogue, excludes furigana and non-dialogue controls, and keeps raw OCR observations separate from ground truth. The three references are provisional until reviewed. The previously recorded PaddleOCR strings are retained as observations, not used as labels.

## Current implementation boundary

The current experimental branch now includes a first horizontal-only Meiki inference adapter, JNI MNN tensor execution, a separate benchmark action, and export of per-engine raw text/latency. Detector and reader sessions are opened sequentially; the current reader path creates one session per detected line, which bounds memory but may be slow. The app reports vertical detections as unsupported. This adapter is not yet build- or device-validated. Accuracy and latency improvements remain unproven until CI passes, tensor parity is tested, and the same three local captures are run through both engines on the Vivo V2436.
