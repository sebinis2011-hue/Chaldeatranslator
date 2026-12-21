#!/usr/bin/env python3
"""Evaluate raw OCR line output against the FGO v1 reference manifest."""
from __future__ import annotations
import argparse, json, math, statistics, sys
from pathlib import Path
from typing import Any

def levenshtein(a: str, b: str) -> int:
    if len(a) < len(b): a, b = b, a
    previous = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        current = [i]
        for j, cb in enumerate(b, 1):
            current.append(min(current[-1] + 1, previous[j] + 1, previous[j - 1] + (ca != cb)))
        previous = current
    return previous[-1]

def lcs_pairs(ref: list[str], hyp: list[str]) -> list[tuple[int, int]]:
    dp = [[0] * (len(hyp) + 1) for _ in range(len(ref) + 1)]
    for i in range(len(ref) - 1, -1, -1):
        for j in range(len(hyp) - 1, -1, -1):
            dp[i][j] = 1 + dp[i+1][j+1] if ref[i] == hyp[j] else max(dp[i+1][j], dp[i][j+1])
    pairs, i, j = [], 0, 0
    while i < len(ref) and j < len(hyp):
        if ref[i] == hyp[j]: pairs.append((i,j)); i += 1; j += 1
        elif dp[i+1][j] >= dp[i][j+1]: i += 1
        else: j += 1
    return pairs

def read_jsonl(path: Path) -> list[dict[str, Any]]:
    rows = []
    for n, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip(): continue
        try: item = json.loads(line)
        except json.JSONDecodeError as exc: raise ValueError(f"Invalid JSON line {n}: {exc}") from exc
        if not isinstance(item, dict): raise ValueError(f"Line {n} is not an object")
        rows.append(item)
    return rows

def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("results", type=Path)
    ap.add_argument("--references", type=Path, required=True)
    ap.add_argument("--output", type=Path)
    args = ap.parse_args()
    try:
        refs = {r["id"]: r for r in read_jsonl(args.references)}
        results = read_jsonl(args.results)
        if not refs or not results: raise ValueError("Reference and result JSONL must not be empty")
        seen, rows = set(), []
        for result in results:
            sid = result.get("sample_id")
            if sid not in refs: raise ValueError(f"Unknown sample_id: {sid!r}")
            if sid in seen: raise ValueError(f"Duplicate sample_id: {sid}")
            seen.add(sid)
            raw = result.get("raw_lines")
            if not isinstance(raw, list): raise ValueError(f"{sid}: raw_lines must be an array")
            hyp = [x if isinstance(x, str) else x.get("text") for x in raw]
            if not all(isinstance(x, str) for x in hyp): raise ValueError(f"{sid}: invalid raw_lines entry")
            ref = refs[sid].get("reference")
            if not isinstance(ref, list) or not all(isinstance(x, str) for x in ref):
                raise ValueError(f"{sid}: reference must be an array of strings")
            pairs = lcs_pairs(ref, hyp)
            ri, hi = {i for i,_ in pairs}, {j for _,j in pairs}
            rt, ht = "".join(ref), "".join(hyp)
            dist = levenshtein(rt, ht)
            rows.append({
                "sample_id": sid, "reference": ref, "raw_lines": hyp,
                "edit_distance": dist, "reference_characters": len(rt),
                "cer": dist / len(rt) if rt else 0,
                "matched_lines": len(pairs), "reference_line_count": len(ref),
                "detected_line_count": len(hyp),
                "extra_detections": [hyp[j] for j in range(len(hyp)) if j not in hi],
                "missed_lines": [ref[i] for i in range(len(ref)) if i not in ri],
                "latency_ms": result.get("latency_ms"),
                "image_sha256": result.get("image_sha256"),
                "source_image_sha256": result.get("source_image_sha256"),
            })
    except (OSError, ValueError, KeyError) as exc:
        print(f"error: {exc}", file=sys.stderr); return 2
    edits = sum(r["edit_distance"] for r in rows)
    chars = sum(r["reference_characters"] for r in rows)
    matched = sum(r["matched_lines"] for r in rows)
    ref_count = sum(r["reference_line_count"] for r in rows)
    detected = sum(r["detected_line_count"] for r in rows)
    precision = matched / detected if detected else 0
    recall = matched / ref_count if ref_count else 0
    f1 = 2*precision*recall/(precision+recall) if precision+recall else 0
    lat = [float(r["latency_ms"]) for r in rows if isinstance(r["latency_ms"], (int,float))]
    lines = [
        "# FGO OCR evaluation", "", f"- Samples: {len(rows)}",
        f"- Raw CER: {edits/chars:.4%} ({edits}/{chars} edits/reference characters)",
        f"- Exact-line recall: {recall:.2%} ({matched}/{ref_count})",
        f"- Exact-line precision: {precision:.2%} ({matched}/{detected})",
        f"- Exact-line F1: {f1:.2%}",
        f"- Extra/unmatched detections: {sum(len(r['extra_detections']) for r in rows)}",
        f"- Missed reference lines: {sum(len(r['missed_lines']) for r in rows)}",
    ]
    if lat:
        ordered = sorted(lat); p95pos = (len(ordered)-1)*.95
        lo, hi = math.floor(p95pos), math.ceil(p95pos)
        p95 = ordered[lo] if lo == hi else ordered[lo]*(hi-p95pos)+ordered[hi]*(p95pos-lo)
        lines += [f"- Latency mean: {statistics.mean(lat):.1f} ms", f"- Latency median: {statistics.median(lat):.1f} ms", f"- Latency p95: {p95:.1f} ms"]
    lines += ["", "## Per sample", ""]
    for r in rows:
        lines += [f"### {r['sample_id']}", f"- CER: {r['cer']:.2%}", f"- Latency: {r['latency_ms']} ms", f"- Extra/unmatched: {', '.join(r['extra_detections']) or 'none'}", f"- Missed: {', '.join(r['missed_lines']) or 'none'}", ""]
    report = "\n".join(lines).rstrip()+"\n"
    print(report, end="")
    if args.output: args.output.write_text(report, encoding="utf-8")
    return 0

if __name__ == "__main__": raise SystemExit(main())
