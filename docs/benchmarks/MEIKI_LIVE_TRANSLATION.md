# Meiki MNN live screen translation (experimental)

## Scope

This branch connects the pinned Meiki MNN 3.6.2 horizontal OCR candidate to the existing continuous Android screen-translation service. It is stacked on `experiment/meiki-mnn-benchmark`; it does not change production `main`, replace PaddleOCR, or modify PRs #19, #20, #21, or #24.

## Runtime flow

1. The dashboard persists the selected OCR engine (`paddle` or `meiki`) in app-private preferences.
2. The selected engine is passed to `FloatingTranslatorService` when MediaProjection starts.
3. For Meiki, the service downloads/verifies the pinned detector and horizontal reader once during startup. The model files are reused for subsequent frames.
4. Each captured dialogue ROI is sent to Meiki. Recognized text and detector bounding boxes are returned together.
5. ROI-relative boxes are mapped to screen coordinates, obvious UI labels are filtered, and the resulting blocks enter the same stable-frame gate, translation cache, GGUF `TranslationPipeline`, background restoration, and floating overlay used by PaddleOCR.
6. PaddleOCR remains selectable and is still the default.

## Known limitations

- The pinned package contains no vertical reader. Vertical detections are skipped and counted.
- Meiki uses CPU inference and currently creates a reader session for each detected line. Live latency may be high on mid-range phones.
- UI filtering is intentionally conservative and is not a complete FGO-specific semantic classifier.
- This wiring is not evidence of translation quality. Validate the real overlay on the Vivo V2436 with the same FGO scenes and inspect OCR output, translated text, latency, memory, and stale-overlay behavior.
- If model download, verification, or inference fails, the service reports the error in its diagnostic status. It does not silently claim that PaddleOCR ran.

## Device validation checklist

- [ ] Select **Meiki MNN · experimental** on the translation dashboard.
- [ ] Start the floating translator and grant screen-capture / overlay permissions.
- [ ] Confirm the bubble reports Meiki MNN and capture becomes active.
- [ ] Open FGO with horizontal dialogue and verify Spanish text appears over the original.
- [ ] Change dialogue twice and verify the overlay updates without retaining stale text.
- [ ] Pause/resume from the bubble and stop the service.
- [ ] Compare the same scene with PaddleOCR.
- [ ] Record Meiki OCR time, translation time, vertical-unsupported count, and any UI false positives.

