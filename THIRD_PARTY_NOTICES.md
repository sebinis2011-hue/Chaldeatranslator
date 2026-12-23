# Third-party notices

## PaddleOCR PP-OCRv6 Android implementation

The files under `app/src/main/java/com/paddle/ocr/` are vendored from the PaddleOCR Android PP-OCRv6 implementation, originally adapted into Chaldea-OCR. The source snapshot is pinned to Chaldea-OCR commit:

`6a9b5e6abbe6a98f89953c1a7f959fbd84cdead6`

Upstream project: https://github.com/PaddlePaddle/PaddleOCR

The upstream implementation is distributed under Apache License 2.0. A copy is included at `app/src/main/assets/licenses/PaddleOCR-APACHE-2.0.txt`.

The Chaldea OCR API and adapter files under `app/src/main/java/dev/chaldea/ocr/` are from the same Chaldea-OCR snapshot. Changes in this vendored copy should be reconciled with the upstream Chaldea-OCR project when updating the pinned revision.


## MeikiOCR Japanese OCR pipeline

The files under `app/src/main/java/dev/chaldea/ocr/meiki/` are an independent Android/ONNX Runtime re-implementation of the MeikiOCR pipeline algorithm (horizontal and vertical Japanese text detection plus recognition). Reference project:

- Source project: https://github.com/rtr46/meikiocr
- Reference code license: Apache License 2.0
- Detection model: https://huggingface.co/rtr46/meiki.text.detect.v0
- Recognition models: https://huggingface.co/rtr46/meiki.txt.recognition.v0

Unlike the vendored PaddleOCR code, no MeikiOCR source files are copied into this repository; only the published ONNX model weights are used. Those weights are licensed under GNU **LGPL** version 3 (not Apache-2.0) by their author, and they are **not** bundled in the APK. Instead they are downloaded on demand at first run to app-private storage by `MeikiOcrModelManager` after SHA-256 verification. Distributors who pre-bundle the weights into a build must comply with the LGPL-3.0 terms for the model files.

The fusion engine under `app/src/main/java/dev/chaldea/ocr/fusion/` and the wiring in `MeikiOcrModelManager.kt` are original to this project.

## Chaldea-OCR API and FGO OCR integration code

The following files are adapted from the Chaldea-OCR project:

- `app/src/main/java/dev/chaldea/ocr/**`
- `app/src/main/java/com/sebinis2011/chaldeatranslator/ocr/**`
- `app/src/main/java/com/sebinis2011/chaldeatranslator/capture/FrameChangeGate.kt`

Source project: https://github.com/sebinis2011-hue/Chaldea-OCR  
Source snapshot for the newly adapted grouping/capture helpers: `b3ccca527bb7e6117a24be78f359a567ddf41526`  
The Chaldea-OCR repository is distributed under GNU GPL version 3. The applicable license text is included at `app/src/main/assets/licenses/GPL-3.0.txt`.

**Distribution note:** this APK contains GPL-3.0-derived Chaldea-OCR code. A distribution of the combined application must comply with GPL-3.0 source and licensing obligations. This repository currently has no root-level `LICENSE` file; no root-level license has been added or changed in this PR. Before a public/stable release, the project owner must decide whether to license the combined application under GPL-3.0 (or arrange a compatible dual license for code they own) or replace the derived components with independently implemented alternatives.
