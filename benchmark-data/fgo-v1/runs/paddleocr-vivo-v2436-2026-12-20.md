# PaddleOCR baseline run: Vivo V2436

- Date: 2026-12-20 19:05 (local device report)
- Device: Vivo V2436 / Android 16
- Engine: PaddleOCR PP-OCRv6-small
- Candidate: Meiki MNN 3.6.2, model/session inspection only
- The report's imported PNG hashes differ from the original JPG hashes. The rows are associated by sample appearance and dimensions; byte identity is not claimed.
- SKIP and SKIPH are retained as opaque app status markers, not OCR text and not interpreted as success/failure.

## Measurements

| Sample | Latency | Extra/unmatched lines |
|---|---:|---|
| FGO-JP-001 Merlin | 744 ms | 指 |
| FGO-JP-002 Altera | 791 ms | 华, 日 |
| FGO-JP-003 Olga Marie | 719 ms | D, AUTO, 日 |

- Mean latency: **751.3 ms**
- Median latency: **744 ms**
- p95 latency (interpolated): **786.3 ms**
- Raw CER: **7.09%** (9 edits / 127 reference characters)
- Exact-line recall: **100%** (9 / 9)
- Exact-line precision: **60.00%** (9 / 15)
- Exact-line F1: **75.00%**
- Extra/unmatched detections: **6**
- Missed reference lines: **0**

CER is computed on concatenated Unicode code points, without line separators, glossary correction, punctuation normalization, or translation. Exact-line precision/recall use order-preserving exact-line alignment. These are pilot metrics from three samples, not a representative accuracy claim.

AUTO is a visible UI control and is an unmatched non-dialogue detection under the dialogue-only reference policy. The remaining unmatched strings are unclassified detections; their regions must be inspected before calling them model false positives. SKIP/SKIPH are status markers, not OCR text.

Meiki has no A/B result yet. The device report only confirms MNN model loading and tensor inspection.
