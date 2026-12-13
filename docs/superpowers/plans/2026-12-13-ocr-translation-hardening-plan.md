# Implementation plan: OCR and local translation hardening

Date: 2026-12-13
Branch: `test/maestro-ui-smoke`
Base: `feature/android-translation-assistant`

## Guardrails

- Keep all work on this branch. Do not modify `main`, PR #11, PR #12, or the separate Termux project.
- Preserve the ARM64-only APK and the existing 16 KB ELF/APK alignment checks.
- Do not replace PP-OCRv6 Small or the current GGUF model without comparative device measurements.
- Keep the app fully local. No paid inference APIs, remote OCR, or user-screen uploads.
- Every behavior change must have a regression test or an explicit manual-device validation case.
- Do not claim a fix is complete until the relevant GitHub Actions run and, where necessary, physical-device test pass.

## Tooling and evidence

- GitHub connector: inspect the exact branch, edit files, review diffs, inspect Actions jobs/logs/artifacts.
- Exa: locate primary technical documentation and upstream implementation details.
- Search Profundo: independently search for issue reports, Android OEM edge cases, and reproducible examples.
- TinyFish: use the already-running deep research report; do not start a duplicate run.
- Web search: verify time-sensitive platform/API behavior against official Android, llama.cpp, and PaddleOCR documentation.
- Android CI: Gradle unit tests, ARM64 APK build, native 16 KB checks, then Maestro smoke tests on API 35 Google APIs x86_64 with ARM translation if the runner supports it.
- Physical validation: Vivo V2436 / Android 16 is the final performance and overlay-capture target. Emulator success is not a substitute for this.

## Confirmed code-level findings

1. `FloatingTranslatorService` excludes the control bubble from OCR, but not the translated text layer. Captured overlay text can feed back into OCR.
2. Its stable-frame fingerprint contains text only. If the same text moves, the fingerprint does not change and translated views may remain at stale coordinates.
3. Capture is skipped while translation is busy. This creates backpressure but can leave the visible translation stale while the game screen changes.
4. `LlamaCppEngine.cancel()` is currently a no-op while native inference is executing.
5. JNI returns plain text only. Reaching the context-limited token cap is indistinguishable from a normal EOS completion.
6. `PaddleOcrEngine` accepts language/direction/accuracy options but does not currently use all of them; the fixed sorter is horizontal top-to-bottom/left-to-right.
7. The existing Android workflow builds/tests ARM64 and checks 16 KB alignment. It has `workflow_dispatch`, but the push branch allowlist does not yet include this working branch.

## Important design decision: do not use FLAG_SECURE as the overlay-feedback fix

Android documents that `FLAG_SECURE` excludes a window from screenshots/non-secure displays. However, platform behavior can replace secure pixels with black in MediaProjection output, leaving a black rectangle that still hides the game text beneath it. That would stop feedback at the cost of making the OCR source unreadable. Therefore, do not apply `FLAG_SECURE` as the default fix. First implement a capture/overlay coordination strategy and test the actual Vivo Android 16 compositor behavior.

## Work sequence

### Phase 0: Baseline and test inventory

- Read the complete source and test tree on this branch.
- Record current workflow run IDs and baseline failure modes.
- Add a small reproducible test corpus specification: Japanese dialogue, choice labels, names, mixed Latin/kana/kanji, punctuation, vertical text, ruby/furigana, and background text.
- Keep model-dependent quality tests separate from deterministic unit tests.

Acceptance:
- Baseline branch and files are verified.
- Existing CI behavior and current test coverage are documented.
- No app behavior changes yet.

### Phase 1: Deterministic overlay/OCR correctness

- Extract screen-block fingerprinting and reading-order decisions into pure, testable Kotlin utilities.
- Include normalized bounds in the visual fingerprint so identical text at a new position triggers a layout update.
- Add tests for identical text at different positions, reordered blocks, duplicate text at distinct coordinates, and stable identical frames.
- Design overlay self-feedback prevention without FLAG_SECURE black rectangles. Candidate strategy: maintain overlay geometry and exclude OCR detections that intersect translated views; coordinate overlay clearing/re-capture when a new scene is detected. Validate whether a one-frame hide/capture/restore handshake is viable without visible flicker before adopting it.
- Ensure every acquired Image is closed even on OCR failure, cancellation, or service teardown.
- Add MediaProjection stop/resize lifecycle tests or a focused manual checklist. Keep one projection token/one virtual display per session on Android 14+.

Acceptance:
- A translated line is not retranslated from its own overlay.
- New dialogue at the same coordinates is eventually recognized.
- Moving an unchanged text block repositions its translation.
- No capture Image or projection surface leaks during stop/restart.

### Phase 2: JNI generation result and truncation reporting

- Replace the opaque native String return with a structured result containing text, finish reason, generated-token count, and requested/effective limits.
- Distinguish at least: EOS, requested token limit, context limit, cancellation, and decode failure.
- Treat a token/context-limited result as incomplete, not as a successful complete translation.
- Add native boundary tests for prompts near context capacity and output budgets.
- Preserve the current exception behavior for genuine tokenization/prefill/decode failures.

Acceptance:
- UI/pipeline can tell complete output from truncated output.
- Context exhaustion cannot silently appear as a valid complete translation.
- Prompt-too-large and generation-too-long paths have deterministic tests.

### Phase 3: Cooperative native cancellation and safe lifetime

- Use llama.cpp's abort callback only after verifying the exact vendored llama.cpp API/version in this branch.
- Use an atomic cancellation state checked by the native abort callback; reset it for each new request.
- Ensure cancel, translate, and unload are serialized so native model/context memory cannot be freed while inference is running.
- Define cancellation semantics at the Kotlin interface: a cancelled request must not be cached or rendered as a complete translation.
- Test cancel-before-start, cancel-during-prefill, cancel-during-generation, cancel-after-completion, and unload-after-cancel.

Acceptance:
- Cancellation stops the active native request within a bounded decode interval.
- No use-after-free, deadlock, or accidental cancellation of the next request.
- A subsequent translation succeeds after a cancelled request.

### Phase 4: Japanese OCR and translation quality

- Wire supported `OcrOptions` into the engine, or narrow the public options contract so callers cannot request behavior that is ignored.
- Add deterministic reading-order utilities for horizontal Japanese and vertical Japanese; keep FGO dialogue's dominant layout as the primary path.
- Test ruby/furigana, line breaks, dialogue boxes, mixed Japanese/Latin text, punctuation, names, honorifics, and OCR-confusable glyphs.
- Test marker preservation and missing/duplicated marker fallback in batched translation.
- Test glossary preservation and incomplete output behavior.
- Measure CER/WER on a fixed screenshot corpus. Do not infer model quality from documentation benchmarks alone.

Acceptance:
- Reading order is deterministic for supported layouts.
- OCR and translation regressions are measurable.
- Glossary terms and marker IDs survive batch translation.

### Phase 5: CI and Maestro

- Add `test/maestro-ui-smoke` to the Android workflow push branch allowlist, or use the PR trigger for this branch.
- Add Maestro smoke flows only after the actual UI labels, permissions, and navigation are inspected.
- First try the existing ARM64 APK on API 35 Google APIs x86_64 with ARM translation. Do not add x86_64 APK output pre-emptively.
- Capture screenshots, logcat, test results, APK, and Maestro artifacts even when a test fails.
- Keep the existing ARM64 build and 16 KB verification as required gates.

Acceptance:
- CI compiles, unit tests pass, and 16 KB checks remain green.
- Maestro reaches the expected screen and exercises the safe UI path.
- Failure artifacts are available for diagnosis.
- If ARM translation is unavailable on the runner, report that limitation and use the physical ARM64 device rather than changing app ABI without evidence.

## Priority order

P0: prevent OCR feedback and stale overlay positions.
P1: expose truncation and fix cancellation safely.
P2: Japanese reading order/options and corpus quality tests.
P3: Maestro automation and physical-device performance tuning.

## Risks and non-goals

- Native cancellation is high risk because the llama context is shared and protected by a mutex. Never free or mutate the context concurrently with decode.
- Hiding overlays during capture can cause flicker or race the display compositor. Prototype and measure before shipping.
- OCR benchmark numbers from vendor documentation are not FGO screenshot results.
- API 35 emulator success does not validate Android 16 Vivo OEM overlay/capture behavior.
- No model replacement, Vulkan acceleration change, GGUF download change, or broad UI redesign is included in this plan.
