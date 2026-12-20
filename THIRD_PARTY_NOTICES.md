# Third-party notices

## PaddleOCR PP-OCRv6 Android implementation

The files under `app/src/main/java/com/paddle/ocr/` are vendored from the PaddleOCR Android PP-OCRv6 implementation, originally adapted into Chaldea-OCR. The source snapshot is pinned to Chaldea-OCR commit:

`6a9b5e6abbe6a98f89953c1a7f959fbd84cdead6`

Upstream project: https://github.com/PaddlePaddle/PaddleOCR

The upstream implementation is distributed under Apache License 2.0. A copy is included at `app/src/main/assets/licenses/PaddleOCR-APACHE-2.0.txt`.

The Chaldea OCR API and adapter files under `app/src/main/java/dev/chaldea/ocr/` are from the same Chaldea-OCR snapshot. Changes in this vendored copy should be reconciled with the upstream Chaldea-OCR project when updating the pinned revision.


## Chaldea-OCR API and FGO OCR integration code

The following files are adapted from the Chaldea-OCR project:

- `app/src/main/java/dev/chaldea/ocr/**`
- `app/src/main/java/com/sebinis2011/chaldeatranslator/ocr/**`
- `app/src/main/java/com/sebinis2011/chaldeatranslator/capture/FrameChangeGate.kt`

Source project: https://github.com/sebinis2011-hue/Chaldea-OCR  
Source snapshot for the newly adapted grouping/capture helpers: `b3ccca527bb7e6117a24be78f359a567ddf41526`  
The Chaldea-OCR repository is distributed under GNU GPL version 3. The applicable license text is included at `app/src/main/assets/licenses/GPL-3.0.txt`.

**Distribution note:** this APK contains GPL-3.0-derived Chaldea-OCR code. A distribution of the combined application must comply with GPL-3.0 source and licensing obligations. This repository currently has no root-level `LICENSE` file; no root-level license has been added or changed in this PR. Before a public/stable release, the project owner must decide whether to license the combined application under GPL-3.0 (or arrange a compatible dual license for code they own) or replace the derived components with independently implemented alternatives.
