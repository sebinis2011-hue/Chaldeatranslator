# ChaldeaTranslator diagnostics

The diagnostics screen is available under **Ajustes → Diagnóstico**.

## Normal diagnostics

Normal mode does not require Shizuku. It records a rolling journal of up to 250 events covering:

- screen-capture frame delivery and frame-processing failures;
- OCR invocation, recognized region/block counts, Japanese kana/kanji and Latin character counts, and elapsed time;
- OCR filtering/stability decisions;
- GGUF/model initialization;
- local translation start, empty output, errors and elapsed time to overlay rendering;
- manual translation successes and failures.

Events are rate-limited for repetitive capture/OCR states. Errors are not throttled.

The journal intentionally excludes screenshots, recognized text, translation output, prompts and glossary contents. It is stored in app-private preferences and can be exported as a plain-text report. The user can clear it from the same screen.

## Advanced diagnostics with Shizuku

Shizuku is optional. Normal capture, OCR and translation do not depend on it.

1. Install and start Shizuku or a compatible Sui environment.
2. Open ChaldeaTranslator → Ajustes → Diagnóstico.
3. Tap **Conectar / autorizar Shizuku** and grant the permission.
4. Tap **Recoger logs avanzados**.
5. Export the report if you want to share it for debugging.

The Shizuku UserService runs with the authorized shell/root identity and reads at most 300 recent logcat lines, scoped to the ChaldeaTranslator app PID. It returns only the app's `ChaldeaDiag` and `AndroidRuntime` error entries. The service does not read other applications' private data or change device settings.

On non-rooted devices, Shizuku itself must be started by its supported wireless-debugging/ADB flow. Shizuku permission does not automatically grant root: ADB and root backends have different capabilities.

## Reading the stages

| Event | Meaning |
| --- | --- |
| `CAPTURE` | Android is delivering screen frames to the capture service. |
| `FRAME_GATE` | A frame arrived but was skipped because its sampled pixels did not change enough. |
| `CLEAN_CAPTURE` | The overlay requested a clean frame to avoid OCR reading its own translation. |
| `OCR_START` | PaddleOCR was invoked with Japanese (`ja`) as the requested language. |
| `OCR_RESULT` | Region/block counts and script-character counts show what OCR returned. |
| `OCR_STABILITY` | Text was detected but has not yet passed the stable-frame gate. |
| `OCR_ACCEPTED` | Stable blocks were accepted for translation. |
| `TRANSLATION_START` | The GGUF translation pipeline began processing. |
| `TRANSLATION_EMPTY` | A translation call returned an empty string. |
| `TRANSLATION_DONE` | The model finished; output count, character count and elapsed time are recorded. |
| `OVERLAY_RENDER` | The pipeline finished and reports how many translated blocks were rendered. |
| `*_ERROR` | A specific capture, OCR, model or translation stage threw an exception. |

A non-zero OCR region count with zero usable blocks points to text filtering/layout classification. Zero regions points earlier, to capture/ROI/OCR detection. OCR blocks with no translation-start event point to stability/queue handling. Translation errors point to the GGUF runtime/pipeline. A successful translation with zero rendered blocks points to patch/overlay rendering.

## Validation limits

CI can compile the app and run unit tests, but cannot grant Shizuku permission or validate MediaProjection and FGO on a physical Vivo device. The Shizuku path and the full live FGO flow still require on-device verification.
