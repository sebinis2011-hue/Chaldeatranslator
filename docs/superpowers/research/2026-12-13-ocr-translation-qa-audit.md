# ChaldeaTranslator: research-backed QA audit (OCR + local translation)

Date: 2026-12-13
Branch: `test/maestro-ui-smoke`
Audited base: `feature/android-translation-assistant`

## Executive summary

The current code has several testable risks. The highest-confidence findings are not generic Android guesses: they are visible in the checked-in implementation.

1. **Overlay feedback into OCR is not prevented.** MediaProjection captures the display while the translated overlay is visible. The OCR path only excludes the control bubble's rectangle; it does not mask/hide the translation layer or reject frames captured before the overlay was drawn. The app can therefore OCR its own Spanish translations and feed them back into translation.
2. **Native generation can silently truncate.** `chaldea_llama.cpp` clamps the requested token count to the remaining context, then returns the partial output as an ordinary successful string when that limit is reached. The Kotlin pipeline cannot distinguish a complete translation from a token-cap/context-truncated one.
3. **Native inference is not cancellable.** `LlamaCppEngine.cancel()` is explicitly a no-op, and the JNI generation loop has no abort callback. Cancelling a coroutine or destroying the floating service does not stop an in-progress decode.
4. **OCR options are partly decorative.** `PaddleOcrEngine` rejects more than one language hint but does not use the accepted language hint, `writingDirection`, or `preferAccurateRecognition`. The engine sorts by top then left, so right-to-left column ordering is not implemented for vertical Japanese layouts.
5. **The UI translation pipeline's grouping/context deserves regression tests.** OCR regions are sent in batches with markers, but if marker parsing loses a segment it falls back to translating that segment separately. This protects against empty UI output but may lose sentence/character context and should be measured on representative FGO screenshots.

## Findings and severity

### P0/P1: Prevent OCR from reading its own overlay

Evidence in code:
- `FloatingTranslatorService.startProjection()` continuously acquires display frames.
- `extractScreenBlocks()` filters only the control bubble's rectangle.
- `showTranslatedBlock()` draws translated text on a system overlay.
- No capture gate, overlay-hide-before-capture, frame timestamp fence, or translated-layer exclusion is present in the audited path.

Why it matters:
- The screenshot stream can contain the app's own translated text. That can create repeated translation, duplicated text, changing fingerprints, or stale/stacking overlay behavior.

Test:
- Run on a deterministic Japanese screenshot; render an overlay; capture again.
- Assert OCR output does not include any overlay-only Spanish string.
- Assert the same unchanged game frame does not trigger a second translation cycle after the overlay is rendered.

Candidate fix:
- Prefer capture gating around overlay changes: hide or remove the translation layer, record a monotonic accept-after timestamp, drain/ignore frames older than the fence, capture a clean frame, then render translations again.
- If hiding overlays causes unacceptable flicker, use a rigorously tested exclusion mask/region strategy; simple alpha transparency is not sufficient evidence of safe OCR.
- Always acquire and close every ImageReader frame, including ignored frames.

### P1: Surface incomplete generation instead of returning it as success

Evidence in code:
- Native generation calculates `limit = min(requested_limit, context_remaining)`.
- The loop returns whatever text exists after reaching `limit`; no completion status is returned.
- `TranslationPipeline` treats every non-empty returned string as a complete translation.

Why it matters:
- Long Japanese dialogue or a large prompt can be cut mid-sentence, mid-word, or before all OCR segments are translated. The UI may cache and display the incomplete result as if successful.

Test:
- Fake-engine unit tests for complete / explicit truncated / empty outcomes.
- Native instrumentation tests with a tiny context and a prompt that intentionally reaches the generation cap.
- Assert truncation is reported as an error or incomplete result and is never cached as a completed translation.

Candidate fix:
- Return a structured native result containing text, finish reason (EOS, token limit, context limit, abort, decode error), and generated-token count.
- Do not silently retry with a bigger context on the Vivo; expose a clear user-facing status and retain the source text.

### P1: Add cooperative native cancellation

Evidence in code:
- `LlamaCppEngine.cancel()` returns without interrupting native work.
- The JNI function holds a mutex through prompt prefill and token generation; no abort flag/callback is checked inside the loop.

Why it matters:
- Closing the overlay or replacing a screen does not stop CPU work already executing. This can waste battery, delay the next screen, and make service teardown unpredictable.

Test:
- Start a deliberately long generation, cancel it, and assert native completion stops within a bounded time.
- Repeat cancel/unload/reload cycles and verify no stale model/context access.

Candidate fix:
- Add an atomic cancellation generation/flag checked between prefill chunks and every decode step; clear/reset it safely for the next request.
- Avoid freeing model/context until the active native request has exited.
- Propagate coroutine cancellation to JNI and preserve `CancellationException` rather than swallowing it in broad exception handlers.

### P1: Verify OCR's actual language/layout contract

Evidence in code:
- `OcrOptions` exposes language hints, preferred accuracy, and writing direction.
- `PaddleOcrEngine.recognize()` only checks that there is at most one language tag; it does not route options into the recognizer.
- `BoxSorter` sorts top-to-bottom and then left-to-right, with a fixed 10 px row tolerance.
- The current pinned PP-OCRv6 small recognizer is an appropriate candidate for Japanese: official PaddleOCR docs state PP-OCRv6 small/medium support Japanese among 50 languages. PP-OCRv6 tiny is the tier that excludes Japanese.

Tests:
- Horizontal Japanese FGO dialogue with multiple lines.
- Short UI labels and single-kanji/single-kana regions.
- Vertical Japanese text and mixed horizontal/vertical pages (record as unsupported until a direction-aware ordering path exists).
- Furigana/ruby next to kanji, dense text, anti-aliased small font, gradient/illustrated backgrounds, and overlapping UI.
- Compare OCR output by character error rate (CER), not only whether a non-empty string was returned.

Candidate fix:
- Keep PP-OCRv6 small for the Japanese path unless the benchmark corpus shows a better fit.
- Implement reading-order selection (horizontal: row grouping then left-to-right; vertical Japanese: columns right-to-left, then top-to-bottom) or explicitly reject/label unsupported direction until implemented.
- Wire options through or remove unsupported options from the public API.
- Preserve confidence and bounding boxes in diagnostics.

### P2: Benchmark detection scaling before tuning it

The current config uses `detLimitSideLen=64`, `detLimitType=min`, `detMaxSideLimit=4000`. This is **not automatically a 64 px downscale**: Paddle's `min` semantics ensure the shortest side is at least the configured value. For normal phone screenshots whose short side already exceeds 64 px, the image is not reduced by that setting. Do not change it based on the number alone. Benchmark actual input/output tensor dimensions and CER on screenshots first.

Official PaddleOCR documentation:
- The older inference parameter reference documents `det_limit_side_len=960` and `det_limit_type=max` as common defaults.
- Current PP-OCRv6 docs state the small/medium recognizers support Japanese; tiny excludes Japanese.

### P2: Add model download resilience and integrity tests

Evidence in code:
- OCR detector, recognizer, and dictionary are downloaded on first floating-translator start and verified by SHA-256.
- A failed download deletes the temporary file, so retry restarts from zero; no Range resume or progress state is exposed.
- Existing checksum verification is a good safety measure and must be preserved.

Tests:
- HTTP failure, timeout, short file, wrong digest, interrupted transfer, retry after partial transfer, and successful cached startup.
- Do not start capture until all three files validate and the ONNX sessions initialize.

Candidate fix:
- Add bounded retry with backoff, download progress/state, and optionally resumable `.part` transfers with final length + SHA-256 verification.
- Never load partially downloaded ONNX files.

### P2: Translation quality and context regression suite

The current floating service batches up to six OCR regions with `[[OCR_NNN]]` markers. The core prompt has sensible fidelity/voice/glossary constraints, but deterministic unit tests currently focus on glossary preservation and pipeline sequencing rather than Japanese source behavior.

Build a small, redistributable/local test corpus with:
- Short FGO dialogue, narration, thoughts, skill names, Noble Phantasm names, UI labels and system notices.
- Honorifics, pronouns omitted in Japanese, subject ambiguity, ellipsis, sarcasm, wordplay, sentence fragments across adjacent OCR boxes, and repeated names.
- Mixed kanji/kana/katakana/Latin, punctuation, ruby/furigana, and OCR confusions.
- Expected protected terms from the Fate glossary.
- Per-example source text, OCR boxes/order, expected translation or acceptable variants, and notes.

Measure:
- OCR character error rate and missed/extra regions.
- Translation adequacy/fidelity and glossary violations.
- Marker preservation, segment count/order, omitted or duplicated segments.
- Prompt token count, prefill time, generation time, tokens/sec, peak PSS, and thermal behavior on the actual Vivo.

Do not use emulator latency as a proxy for Vivo CPU/GPU performance.

## Maestro / GitHub Actions correction

The design draft initially assumed the arm64-only APK would require a separate x86_64 build. Recent reproducible community guidance reports that an API 35 Android Emulator `google_apis` x86_64 image can run arm64-v8a APKs through ARM native-code translation. This is not guaranteed for every native library/device image, so test the existing APK first. **Do not add x86_64 packaging unless the arm64 emulator smoke test proves it is required.** This avoids changing the phone build just to satisfy CI.

Proposed CI sequence:
1. Preserve the existing arm64 APK build and 16 KB alignment checks.
2. Start API 35 `google_apis` x86_64 emulator with KVM and ARM translation.
3. Install the existing arm64 debug APK; record ABI support and app launch result.
4. Run Maestro only after install/launch succeeds.
5. Upload APK, Maestro output, screenshots, logcat and emulator diagnostics with an always-run artifact step.
6. If ARM translation fails on the selected image, record the exact failure before considering a CI-only ABI variant.

## Evidence sources

- Google ML Kit Android text recognition: image resolution/focus, bundled vs unbundled recognizer models, Japanese recognizer dependency, and frame throttling guidance: https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- PaddleOCR detection resize semantics: https://www.paddleocr.ai/main/en/version2.x/ppocr/blog/inference_args.html
- PaddleOCR PP-OCRv6 language coverage: https://github.com/PaddlePaddle/PaddleOCR/blob/main/docs/version3.x/algorithm/PP-OCRv6/PP-OCRv6.en.md
- PaddleOCR language/version mapping: https://www.paddleocr.ai/main/en/version3.x/pipeline_usage/OCR.html
- Android MediaProjection and OCR implementation notes: https://qiita.com/liuqiaokun/items/3dfcdc03c966dfd88843
- Android llama.cpp JNI / UTF-8 buffering / context and thread tuning: https://hanyuliu.me/posts/running-llama-cpp-on-android
- Upstream llama.cpp Android sample: https://github.com/ggml-org/llama.cpp/tree/master/examples/llama.android
- Practical Japanese OCR + llama.cpp pipeline and page-level ordering/context: https://github.com/artsaraiva/yomu
- Android screen translation architecture and capture/overlay feedback risk: https://github.com/LinYiXin123/taotao-screen-translator--APP
- API 35 Google APIs x86_64 ARM translation test report (community reproducibility; verify in our own workflow): https://guides.yashura.io/tech/run-maestro-ui-tests-on-an-android-emulator-in-github-actions-with-an-arm-only
