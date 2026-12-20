# FGO OCR pilot run: vivo V2436

- Date reported by device: 2026-12-20 17:15:58
- Device: V2436 / Android 16
- Baseline label in report: PaddleOCR PP-OCRv6-small
- Candidate: Meiki MNN not integrated at time of capture
- Image files remain local; only OCR text and metadata are recorded here.
- Ground-truth references: not entered for all three samples.
- CER / exact-line accuracy: not computable from this run.

| Sample | Image dimensions | Reported latency |
|---|---:|---:|
| 1 | 640×359 | 777 ms |
| 2 | 690×388 | 676 ms |
| 3 | 640×359 | 652 ms |
| **Mean** | | **701.7 ms** |

## OCR output

### Sample 1
- SHA-256: `3af73d14bb6d7e67f3451edf9651ccaaad276e0655d27604228dd05a4dae341e`
- Reference: not entered
- Reported output:

```text
マーリン
指
そう、私はグランドキャスター・マーリンお兄さん。
魔術師の中の魔術師だ！
```

### Sample 2
- SHA-256: `dda1b5e2d714d71a54f2d8f4d1a71ba1d989e5a2380862ef5990782c86007bfa`
- Reference: not entered
- Reported output:

```text
アルテラ
华
あれだけ多くの仲間たちを率いておきながら、
誰一人として、私の記憶にはない、なんて。
日
```

### Sample 3
- SHA-256: `74c4ea911060ea3b7969361f563f4ebc06d07ace6cbcc2c3cb16759ebd7883f3`
- Reference: not entered
- Reported output:

```text
オルガマリー
今から12年前の過去の日本に転移し、
D
未来消失の原因を究明、これを破壊する。
AUTO
日
```

## Interpretation and caveats

- Mean reported latency is approximately 702 ms across only three captures. This is a pilot observation, not a stable performance estimate.
- Names and dialogue are visibly present in the OCR output, but stray glyphs and UI text also appear. Without manually transcribed references, recognition accuracy cannot be scored.
- The source report prefixes each output with `SKIP` / `SKIPH` in its PaddleOCR field. That marker's meaning is not defined by the current benchmark evaluator. Preserve it as an unresolved report-format/status marker; do not interpret it as proof that OCR was skipped or successful.
- The benchmark app's current report generator writes `(not run)` when OCR has not run and does not itself define a `SKIP` status. Confirm the exact exporter/build that produced this report before comparing it with future runs.
- OCR-only latency must remain separate from translation and overlay latency.
