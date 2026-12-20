#!/usr/bin/env python3
"""Evaluate OCR JSONL output against manually verified Japanese references.

Input JSONL fields:
  sample_id (str), reference (str), hypothesis (str), latency_ms (number, optional)

No third-party packages are required. Text is compared as Unicode code points.
The script deliberately does not normalize Japanese punctuation or kana.
"""
from __future__ import annotations

import argparse
import json
import math
import statistics
import sys
from pathlib import Path
from typing import Any


def levenshtein(a: str, b: str) -> int:
    if len(a) < len(b):
        a, b = b, a
    previous = list(range(len(b) + 1))
    for i, ca in enumerate(a, start=1):
        current = [i]
        for j, cb in enumerate(b, start=1):
            current.append(min(
                current[-1] + 1,
                previous[j] + 1,
                previous[j - 1] + (ca != cb),
            ))
        previous = current
    return previous[-1]


def percentile(values: list[float], p: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    position = (len(ordered) - 1) * p
    lower = math.floor(position)
    upper = math.ceil(position)
    if lower == upper:
        return ordered[lower]
    fraction = position - lower
    return ordered[lower] * (1 - fraction) + ordered[upper] * fraction


def load_records(path: Path) -> list[dict[str, Any]]:
    records = []
    with path.open("r", encoding="utf-8") as handle:
        for line_number, line in enumerate(handle, start=1):
            if not line.strip():
                continue
            try:
                item = json.loads(line)
            except json.JSONDecodeError as exc:
                raise ValueError(f"Invalid JSON on line {line_number}: {exc}") from exc
            for key in ("sample_id", "reference", "hypothesis"):
                if key not in item or not isinstance(item[key], str):
                    raise ValueError(f"Line {line_number}: '{key}' must be a string")
            records.append(item)
    return records


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path, help="OCR result JSONL file")
    parser.add_argument("--output", type=Path, help="Optional Markdown report path")
    args = parser.parse_args()

    try:
        rows = load_records(args.input)
    except (OSError, ValueError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2

    if not rows:
        print("error: no OCR records found", file=sys.stderr)
        return 2

    total_distance = sum(levenshtein(row["reference"], row["hypothesis"]) for row in rows)
    total_reference_chars = sum(len(row["reference"]) for row in rows)
    cer = total_distance / total_reference_chars if total_reference_chars else 0.0
    exact = sum(row["reference"] == row["hypothesis"] for row in rows)
    empty = sum(not row["hypothesis"].strip() for row in rows)
    latencies = [
        float(row["latency_ms"])
        for row in rows
        if isinstance(row.get("latency_ms"), (int, float))
    ]

    lines = [
        "# OCR evaluation",
        "",
        f"- Samples: {len(rows)}",
        f"- CER: {cer:.4%}",
        f"- Exact-line accuracy: {exact / len(rows):.4%} ({exact}/{len(rows)})",
        f"- Empty hypotheses: {empty} ({empty / len(rows):.4%})",
        f"- Total edit distance: {total_distance}",
        f"- Reference characters: {total_reference_chars}",
    ]
    if latencies:
        lines.extend([
            f"- Latency samples: {len(latencies)}",
            f"- Latency median: {statistics.median(latencies):.1f} ms",
            f"- Latency p95: {percentile(latencies, 0.95):.1f} ms",
        ])
    else:
        lines.append("- Latency: not provided")

    report = "\n".join(lines) + "\n"
    print(report, end="")
    if args.output:
        args.output.write_text(report, encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
