# FGO OCR benchmark: PaddleOCR baseline vs MeikiOCR MNN

## Purpose

Evaluate MeikiOCR with the MNN runtime as an isolated experiment before changing the production OCR path. The benchmark must answer two separate questions:

1. **Recognition quality:** does it read the Japanese text in Fate/Grand Order dialogue and UI more accurately?
2. **Android suitability:** does it run reliably and quickly on the target phone without excessive memory use, crashes, or thermal slowdown?

This branch is experimental. It must not modify `main`, PR #19, PR #20, or PR #21, and it must not replace the current OCR implementation.

## Current comparison target

- Baseline: the PaddleOCR implementation currently integrated in the Android app.
- Candidate: MeikiOCR detector/recognizer using MNN, built as a separate backend.
- Device for the first on-device run: vivo V2436, Android 16, ARM64, Snapdragon 4 Gen 2 / Adreno 613.
- App state, screenshot dimensions, crop coordinates, and image preprocessing must be identical for both engines.
- Record exact model filenames, model hashes, runtime versions, app commit SHA, build variant, and device build fingerprint in each run report. Never compare runs with unknown model versions.

## Dataset protocol

Use screenshots captured directly from FGO during ordinary gameplay. Do not use screenshots that contain account identifiers, friend codes, personal notifications, or unrelated private information.

Create a fixed, versioned dataset with these scene groups:

| Group | What it tests |
|---|---|
| dialogue_standard | Ordinary story dialogue with a clear text box |
| dialogue_long | Long dialogue lines, punctuation, and multiple lines |
| speaker_name | Speaker/name label, including short names |
| low_contrast | Text over bright, dark, or visually busy backgrounds |
| effects_and_furigana | Stylized text, ruby/furigana, unusual glyphs, or effects |
| mixed_ui | Dialogue plus visible game UI elements |
| partial_or_transition | Text during fades, transitions, or partially occluded frames |

Target at least 20 unique frames per group for an initial pilot, then expand to 50 or more per group before making a replacement decision. Keep near-identical consecutive frames in the same split so they cannot leak across development and evaluation sets.

### Ground truth

For every image, store:
- Stable sample ID.
- Relative image path.
- Image SHA-256.
- Scene group and image dimensions.
- Text region coordinates, if region-level evaluation is possible.
- Exact Japanese transcription, checked manually against the screenshot.
- Optional speaker-label transcription as a separate field.

Do not silently normalize away meaningful punctuation, small kana, long-vowel marks, dakuten/handakuten, or line breaks. If a normalized score is also reported, publish the normalization rules beside it. A second human review should verify the reference transcription for difficult samples.

### Dataset split

Use a fixed split by scene/session, not random individual frames:
- development: 20%
- validation: 20%
- held-out test: 60%

Do not tune preprocessing or model settings against the held-out test set. Store the split assignment in the manifest and keep it unchanged between candidate versions.

## Run protocol

1. Capture the original screenshot once and use the same file for both engines.
2. Run each engine on the same crop or full-frame input, with crop coordinates recorded.
3. Separate cold-start measurements (model load + first inference) from warm inference.
4. Run at least 5 warm repetitions per sample where practical; report per-sample median and p95, not only the fastest run.
5. Alternate engine order across runs to reduce order and thermal bias.
6. Record battery/charging state, approximate device temperature, free memory, Android version, and whether other apps were active.
7. Do not enable translation or overlay rendering during the OCR-only benchmark. OCR must be measured independently from translation latency.
8. After OCR-only results, run a separate end-to-end test to measure capture → OCR → translation → overlay.

## Metrics

### Recognition
- Character error rate (CER): Levenshtein distance divided by reference character count.
- Exact-line accuracy: percentage of lines with an exact transcription match.
- Empty/missed-region rate.
- False-positive region rate, where region annotations are available.
- Speaker-label accuracy, reported separately.

For Japanese, character-level scoring is the primary text metric. Word error rate is optional because Japanese word segmentation can vary by tokenizer.

### Performance and reliability
- Model load time (ms).
- Cold inference time (ms).
- Warm inference median and p95 (ms).
- Peak app memory (PSS/RSS, with measurement method recorded).
- Model and APK size.
- Crash/timeout count.
- Thermal degradation across repeated runs.
- End-to-end latency, reported separately from OCR-only latency.

Never combine OCR, translation, and overlay timings into one number without also reporting each stage separately.

## Result format

Each engine run should produce JSONL records accepted by `scripts/benchmark/evaluate_ocr.py`. Keep raw engine output and the final aggregate report as separate artifacts. Include the app commit SHA and dataset version in the report.

Suggested run directory:

```text
benchmark-data/
  fgo-v1/
    manifest.json
    images/
      <sample-id>.png
    ground-truth.jsonl
    runs/
      paddleocr-<device>-<date>.jsonl
      meiki-mnn-<device>-<date>.jsonl
    reports/
      comparison-<date>.md
```

The screenshot dataset is intentionally not committed until the user has supplied or approved the captures. The repository initially contains only the manifest template and evaluation tooling.

## Decision gate

MeikiOCR is not eligible to replace the baseline until:
- The held-out dataset and ground truth are complete and stable.
- CER, exact-line accuracy, and missed-region rate improve meaningfully over the baseline.
- Warm p95 latency, cold-start time, and memory use are acceptable on the target Vivo.
- Repeated FGO sessions complete without crashes or progressive slowdown.
- The complete dialogue box replacement is visually checked for residual Japanese and incorrect region alignment.
- The existing translation, glossary, overlay, and capture paths remain unchanged outside the isolated experiment.

A better OCR score alone is not enough if the candidate is too slow, too large, or unreliable on the actual phone.


## On-device capture collector (experimental Android screen)

The experimental APK adds a **Benchmark OCR local de FGO** entry on the translation dashboard.

1. Capture FGO dialogue screenshots on the phone using Android's screenshot controls.
2. Open the local benchmark screen and select several PNG/JPEG/WebP screenshots from the device picker.
3. The app copies them into its private app storage, calculates SHA-256 and records dimensions. The screenshots are not uploaded.
4. Tap **Ejecutar PaddleOCR** to run the current PP-OCRv6-small baseline locally. The first run downloads the pinned model files and therefore requires internet; later runs reuse the verified local copies.
5. Enter the exact Japanese reference transcription in each sample card.
6. Export **fgo-ocr-benchmark.md**. The report contains device metadata, hashes, OCR text, latency, CER and exact-line results where a reference was entered.

The report is text-only. Do not share it publicly without checking that OCR output does not contain private information. The original images stay in app-private storage until app data is cleared.

**Important phase boundary:** this collector currently executes the PaddleOCR baseline only. It does not yet execute Meiki MNN. The next implementation step is the separate Meiki adapter, with pinned MNN runtime/model versions, before this UI can produce a true A/B comparison. The production OCR path is not changed.


## Recorded pilot result

The first user-provided Vivo V2436 / Android 16 pilot (three FGO screenshots) is recorded at [paddleocr-vivo-v2436-2026-12-20.md](../../benchmark-data/fgo-v1/runs/paddleocr-vivo-v2436-2026-12-20.md). The reported mean is about 702 ms, but no reference transcription was entered, so CER and exact-line accuracy are unavailable. The report's `SKIP` marker is not defined by the current evaluator and remains unresolved.

## Meiki MNN asset discovery

A community conversion of the Meiki detector and horizontal reader to MNN 3.6.2 has been found. Pinned hashes, tensor shapes, precision requirements, license notes, and the remaining vertical-reader/runtime work are documented in [MEIKI_MNN_INTEGRATION_PLAN.md](MEIKI_MNN_INTEGRATION_PLAN.md). This discovery does not mean the MNN runtime or adapter has been integrated yet.
