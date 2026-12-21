# FGO OCR evaluation

- Samples: 3
- Raw CER: 7.0866% (9/127 edits/reference characters)
- Exact-line recall: 100.00% (9/9)
- Exact-line precision: 60.00% (9/15)
- Exact-line F1: 75.00%
- Extra/unmatched detections: 6
- Missed reference lines: 0
- Latency mean: 751.3 ms
- Latency median: 744.0 ms
- Latency p95: 786.3 ms

## Per sample

### FGO-JP-001
- CER: 2.56%
- Latency: 744 ms
- Extra/unmatched: 指
- Missed: none

### FGO-JP-002
- CER: 4.44%
- Latency: 791 ms
- Extra/unmatched: 华, 日
- Missed: none

### FGO-JP-003
- CER: 13.95%
- Latency: 719 ms
- Extra/unmatched: D, AUTO, 日
- Missed: none

Method: raw OCR output was compared with the provisional reference manifest. CER removes line separators but performs no character normalization. Exact-line matching preserves order. AUTO is a known UI control; other unmatched strings remain unclassified until their bounding boxes are reviewed. SKIP/SKIPH are not part of the OCR hypothesis.
