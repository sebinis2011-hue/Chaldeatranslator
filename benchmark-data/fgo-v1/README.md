# FGO benchmark dataset (v1)

This directory starts as a template. No gameplay screenshots or reference transcriptions have been added yet.

Before adding captures:
1. Remove account identifiers, friend codes, notifications, and unrelated personal information.
2. Assign a stable sample ID and scene group.
3. Record the original image dimensions and SHA-256.
4. Manually transcribe the Japanese text and verify it against the image.
5. Assign the whole gameplay scene/session to exactly one split.
6. Keep the held-out test split unchanged after evaluation begins.

See [the benchmark protocol](../../../docs/benchmarks/MEIKIOCR_FGO_BENCHMARK.md) and [the manifest template](manifest.template.json).
