# MeikiOCR MNN integration plan

## Verified upstream facts

The official `rtr46/meikiocr` implementation is Python + ONNX Runtime. A separate Hugging Face repository, `JEMUAI/meikiocr-mnn`, publishes converted MNN 3.6.2 weights for the detector and horizontal reader.

This is a community conversion, not an official MNN release from the MeikiOCR author. Keep attribution and model licensing visible in the app's notices.

### Pinned candidate assets

Source: https://huggingface.co/JEMUAI/meikiocr-mnn

| Asset | Size | SHA-256 |
|---|---:|---|
| `detector.fp16.mnn` | 7,554,848 bytes | `bbb8356a971d18289bbb4232e7dd682c5a746efd3165468e08b084eaac630a73` |
| `reader.fp16.mnn` | 9,637,484 bytes | `47a949588f3b1284679f0a3fa474f8913351994dba30a1995dc87b3880e98a16` |

The converted models originate from these upstream ONNX revisions:
- Detector: `rtr46/meiki.text.detect.v0` commit `a9cffa4f60cbf72ddb87edf19c6f98a01cd042e6`, source ONNX SHA-256 `40b6a016667745cae7d3055929ae3b8b1e7716aac795f5904cd3c2c7c3b8404b`.
- Horizontal reader: `rtr46/meiki.txt.recognition.v0` commit `a28cf5874dc2438ebb1c86336be26bcec51e3375`, source ONNX SHA-256 `3e96bc772fbee9717e536a6353032bb944c3382dd2f6960ef4890decda43b000`.

**Important gap:** this MNN conversion repository does not include the vertical reader. The first Android adapter therefore cannot claim full Meiki parity or reliable vertical-text support. Add the vertical reader only after converting the pinned upstream ONNX model with the same toolchain and validating output parity.

## Tensor contract

The converted repository documents these inputs and outputs:

- Detector input `images`: float32 `[1, 3, 544, 960]`, BGR, values divided by 255, aspect-preserving resize, zero padding at bottom/right.
- Detector input `orig_target_sizes`: int32, shape `[1, 2]`, values `[960 / scale, 544 / scale]`.
- Detector outputs: `labels`, `boxes`, `scores`. Boxes are mapped to original image coordinates.
- Horizontal reader input `images`: float32 `[N, 3, 32, 960]`, each detected line resized to 32 px high and padded to 960 px.
- Reader input `orig_target_sizes`: int32 `[1, 2]`, values `[960, 32]`.
- Reader outputs: `char_codes`, `boxes`, `scores`.

Pre/post-processing must be ported from the upstream `meikiocr/ocr.py`, preserving detector sorting, character confidence filtering, overlap suppression, and character ordering.

The converted weights are stored as FP16, but the model card explicitly warns against FP16 arithmetic for recognition: run MNN with FP32/High precision. Feed one line at a time initially to limit peak memory.

## Android runtime decision

Do not use the old `com.alibaba.android:mnn:0.0.8` artifact as a shortcut: it is a 2021-era AAR and is not established as compatible with models converted by MNN 3.6.2.

The experimental branch now pins the exact MNN 3.6.2 release commit `7e3c6fb5225d3ccf22807ee641332669df34650d` in the app CMake build, compiles a CPU-only static runtime for the app's existing `arm64-v8a` target, and adds a narrow JNI model-inspection function. The first-stage UI downloads the two community-converted models, verifies their SHA-256 digests, opens each model with `Precision_High`, creates a CPU session, and reports input/output tensor names and shapes. This is a model/runtime smoke test only: it does not yet preprocess screenshots, execute OCR inference, or decode recognition outputs. The existing ONNX Runtime dependency remains untouched for the PaddleOCR baseline.

## Implementation sequence

1. Add a reproducible model-fetch/verification step. Download the two pinned MNN files to app-private storage and verify SHA-256 before loading.
2. Pin and package MNN 3.6.2 ARM64 runtime; expose a narrow JNI API for model load, input tensor fill, inference, output extraction, and release.
3. Implement detector preprocessing/postprocessing and horizontal reader preprocessing/postprocessing from upstream.
4. Add a distinct `MeikiMnnOcrEngine` implementing the existing OCR engine contract. Do not replace or mutate PaddleOCR.
5. Add an explicit limitation state for vertical text until the vertical model is converted and tested.
6. Extend the local benchmark UI to run PaddleOCR and Meiki MNN against the same local image, alternate order, and export per-engine timings and outputs.
7. Add unit tests for tensor shapes, coordinate mapping, sorting, and confidence/NMS behavior; then run Android CI.
8. Validate the APK on the vivo V2436 before considering any production switch.

## License and attribution

The model card marks the converted model files and original weights as LGPL-3.0. Preserve the LGPL notices and source/conversion references if redistributing the model files. The MeikiOCR code repository identifies its code as Apache-2.0. Treat code and model licenses separately.

## Current status

- [x] Confirmed that a community MNN conversion exists for detector + horizontal reader.
- [x] Recorded model hashes, tensor contract, precision warning, and licensing.
- [x] MNN 3.6.2 ARM64 CPU runtime pinned and wired into the app CMake build (CI/device build still pending).
- [x] JNI model/session inspection smoke-test bridge added (CI/device execution still pending).
- [ ] Meiki detector/reader image-inference adapter implemented.
- [ ] Vertical reader converted and validated.
- [ ] A/B execution wired into the benchmark screen.

No Meiki MNN inference is claimed until the unchecked implementation items above are complete.


## First runtime smoke-test implementation

Files added on the experimental branch:
- `app/src/main/cpp/meiki_mnn_bridge.cpp`: opens one MNN model, creates a CPU session at high precision, and returns tensor names/shapes as JSON.
- `app/src/main/java/com/sebinis2011/chaldeatranslator/MeikiMnnRuntime.kt`: downloads the detector and horizontal reader into app-private storage, verifies their pinned SHA-256 values, then invokes the JNI inspection.
- `LocalOcrBenchmarkActivity.kt`: adds a separate **Comprobar runtime y modelos Meiki MNN** action. PaddleOCR remains a separate baseline action.

The CMake build compiles MNN CPU-only for the current ARM64 ABI. GPU acceleration is intentionally deferred until correctness is established. A green Android CI build is required before treating the native bridge as build-validated, and a Vivo device run is required before treating model loading as device-validated.
