# FGO OCR benchmark dataset v1

This is the first manually transcribed benchmark set for ChaldeaTranslator, based on three real FGO screenshots supplied for the December 20, 2026 benchmark. It is a small regression/smoke set, not a statistically representative accuracy claim.

## Reference policy

- Ground truth is transcribed from the visible FGO dialogue screenshots.
- Include the speaker nameplate and dialogue text, in reading order.
- Exclude ruby/furigana annotations, SKIP/AUTO controls, status/UI labels, decorative marks and unrelated scene text.
- Preserve Japanese punctuation and visible line boundaries.
- Evaluate raw OCR before glossary correction or translation.
- Report text-region extraction separately from character recognition. UI detections must not silently disappear from raw output.
- References are provisional manual transcriptions and should be reviewed before release-grade use.

## Input images

The source screenshots are user-provided benchmark inputs and are not redistributed in this repository. Import the exact files locally and verify their SHA-256 values before comparing engines.

| ID | Original input filename | Size | SHA-256 | Speaker |
|---|---|---:|---|---|
| FGO-JP-001 | `773552.jpg` | 640x359 | `60dc446cd7762ac608df33fce33a231f5b166c2142ae06e9ab7bdeabb99d47ee` | マーリン |
| FGO-JP-002 | `story_02.jpg` | 690x388 | `aa9361189d037e793d83c20e7612f665d541c24e4d773b2cb438b92befdf3dd3` | アルテラ |
| FGO-JP-003 | `772277.jpg` | 640x359 | `eb18014806cbd6c25daf7d34efb53c12c27b820155b7dbb1a9a6ba1edad3a558` | オルガマリー |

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

1. Import the three original files into the local benchmark activity.
2. Verify dimensions and SHA-256 against the table above.
3. Run each OCR engine on the same images and record raw outputs and boxes.
4. Compare normalized dialogue-only output against the references.
5. Report CER, exact-line rate, missed lines, extra detections, detector/reader/total latency, engine/runtime/model versions, device and backend settings.

Do not compare latency from different runs as if they were one controlled experiment. This v1 set has no Meiki inference results yet; the existing Meiki report confirms model loading/tensor inspection only.
