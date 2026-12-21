# FGO OCR benchmark dataset v1

This is the first manually transcribed, image-backed benchmark set for ChaldeaTranslator. It is deliberately small (3 screenshots) and is a smoke/iteration set, not a statistically representative accuracy claim.

## Reference policy

- Ground truth is transcribed from the visible FGO dialogue screenshots.
- Include the speaker nameplate and dialogue text, in reading order.
- Exclude ruby/furigana annotations, SKIP/AUTO controls, status/UI labels, decorative marks and unrelated scene text.
- Preserve Japanese punctuation and visible line boundaries.
- Evaluate raw OCR before glossary correction or translation.
- Report text-region extraction separately from character recognition. UI detections must not silently disappear from raw output.
- These references are manually transcribed and should be reviewed before being treated as a release-grade gold set.

## Cases

| ID | Image | Size | Speaker |
|---|---|---:|---|
| FGO-JP-001 | `images/fgo-jp-001-merlin.jpg` | 640x359 | マーリン |
| FGO-JP-002 | `images/fgo-jp-002-altera.jpg` | 690x388 | アルテラ |
| FGO-JP-003 | `images/fgo-jp-003-olga-marie.jpg` | 640x359 | オルガマリー |

## Reference text

### FGO-JP-001
```text
マーリン
そう、私はグランドキャスター・マーリンお兄さん。
魔術師の中の魔術師だ！
```

### FGO-JP-002
```text
アルテラ
あれだけ多くの仲間たちを率いておきながら、
誰一人として、私の記憶にはない、なんて。
```

### FGO-JP-003
```text
オルガマリー
今から12年前の過去の日本に転移し、
未来消失の原因を究明、これを破壊する。
```

## Initial PaddleOCR observations

These are the previously recorded outputs, preserved as observations rather than treated as ground truth:

- FGO-JP-001: `マーリン / 指 / そう、私はグランドキャスター・マーリンお兄さん。 / 魔術師の中の魔術師だ！`
- FGO-JP-002: `アルテラ / 华 / あれだけ多くの仲間たちを率いておきながら、 / 誰一人として、私の記憶にはない、なんて。 / 日`
- FGO-JP-003: `オルガマリー / 今から12年前の過去の日本に転移し、 / D / 未来消失の原因を究明、これを破壊する。 / AUTO / 日`

The extra detections above are candidates for false-positive/UI-region analysis. In particular, `AUTO` is a visible interface control and should be categorized as UI text, not automatically called a recognition error without a region policy.

## Reproduction

Run the same three image files through each OCR engine with identical preprocessing conditions where possible. Save:
- raw recognized strings and boxes;
- normalized dialogue-only strings;
- CER and exact-line rate against the references;
- missed reference lines and extra detections;
- detector/reader/total latency;
- engine/runtime/model versions and device/backend settings.

Do not compare latency from different runs as if they were one controlled experiment. This v1 set has no Meiki inference results yet.
