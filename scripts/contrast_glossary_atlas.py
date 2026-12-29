#!/usr/bin/env python3
"""Contrast the curated Spanish glossary against the Atlas Academy index.

The repo keeps three name sources:

  - ``glossary/modules/fgo_atlas_academy.json``: the English/Japanese Atlas index
    (8.7k names; the ground truth for how an entity is spelled in the game).
  - ``glossary/modules/fgo_atlas_locale_es.json``: the es-419 locale policy built
    from the index (``preserve`` = keep the official English form, ``translate``
    = render the established Spanish form).
  - ``glossary/fate.json`` + ``glossary/modules/*.json``: the curated glossary the
    app consumes, including the community Spanish convention
    (``glossary/modules/fgo_community_es.json``).

This tool re-reads them and reports, as an ongoing check, what is inconsistent:

  1. Locale policy integrity: every ``preserve`` entry must keep the Atlas name;
     every ``translate`` entry must actually differ from its source.
  2. Curated drift: a curated term that says "preserve this exact English form"
     (``preserve``/``fixed``) but whose ``target`` diverges from the Atlas name
     for the same alias. These are translation bugs unless the term is a
     documented community exception.
  3. Community exceptions: curated translations of Atlas proper nouns / in-game
     labels. Each one must be backed by the community layer; an undocumented one
     is flagged for review.
  4. Coverage: how many Atlas names fall into each policy bucket, per type.

Usage:
    python3 scripts/contrast_glossary_atlas.py [--repo REPO_ROOT] [--json] [--strict]

Exit code is 0 when there are no hard inconsistencies. ``--strict`` also fails
on warnings. ``--json`` prints the report as machine-readable JSON.
"""

from __future__ import annotations

import argparse
import json
import pathlib
import sys
import unicodedata
from typing import Any

PRESERVE_TYPES = {
    "servant", "ce", "command_code", "mystic_code", "item", "event",
    "skill", "noble_phantasm",
}
TRANSLATE_TYPES = {"chapter", "arc"}
ATLAS_MODULE = pathlib.Path("glossary/modules/fgo_atlas_academy.json")
LOCALE_MODULE = pathlib.Path("glossary/modules/fgo_atlas_locale_es.json")
COMMUNITY_MODULE = pathlib.Path("glossary/modules/fgo_community_es.json")
CURATED = pathlib.Path("glossary/fate.json")


def normalize(value: Any) -> str:
    text = unicodedata.normalize("NFKC", str(value or "")).strip()
    return " ".join(text.split()).casefold()


def load_json(path: pathlib.Path) -> Any:
    return json.loads(path.read_text(encoding="utf-8"))


def atlas_alias_map(atlas: dict) -> dict[str, dict]:
    """Map every Atlas alias (normalized) to its entity (official English name + type)."""
    alias_to_entry: dict[str, dict] = {}
    for entry in atlas.get("entries", []):
        display = (entry.get("en") or entry.get("ja") or "").strip()
        record = {"en": display, "type": entry.get("type")}
        names = [entry.get("en"), entry.get("ja"), *(entry.get("alt") or [])]
        for name in names:
            key = normalize(name)
            if key and key not in alias_to_entry:
                alias_to_entry[key] = record
    return alias_to_entry


def community_documented_ids(fate: dict, community: dict) -> set[str]:
    """Term ids backed by the community layer (module membership or note marker)."""
    ids = {term.get("id") for term in community.get("terms", [])}
    for term in fate.get("terms", []):
        if "comunidad" in (term.get("notes") or "").lower():
            ids.add(term.get("id"))
    return {i for i in ids if i}


def check_locale(locale: dict, errors: list[str]) -> None:
    for entry in locale.get("entries", []):
        mode = entry.get("mode")
        target = (entry.get("target") or "").strip()
        sources = [s for s in (entry.get("source") or []) if isinstance(s, str) and s.strip()]
        source = sources[0] if sources else ""
        if not target:
            errors.append(f"locale {entry.get('id')}: target vacío.")
            continue
        if mode == "preserve" and normalize(target) != normalize(source):
            errors.append(
                f"locale {entry.get('id')}: modo preserve pero target='{target}' "
                f"≠ nombre Atlas '{source}'."
            )
        if mode == "translate" and normalize(target) == normalize(source):
            errors.append(
                f"locale {entry.get('id')}: modo translate pero target no traduce '{source}'."
            )


def check_curated(
    fate: dict, alias_to_entry: dict[str, dict], documented: set[str],
    errors: list[str], warnings: list[str], exceptions: list[str],
) -> None:
    for term in fate.get("terms", []):
        term_id = term.get("id")
        mode = term.get("mode")
        target = (term.get("target") or "").strip()
        sources = [s for s in (term.get("source") or []) if isinstance(s, str) and s.strip()]
        # Atlas entities whose English/Japanese name matches one of this term's sources.
        matched = [alias_to_entry[normalize(s)] for s in sources if normalize(s) in alias_to_entry]
        # Chapter/arc labels are legitimately localized, so only proper-noun / in-game
        # labels (PRESERVE_TYPES) are relevant to a "should stay English" review.
        matched = [m for m in matched if m["type"] in PRESERVE_TYPES]
        if not matched:
            continue
        atlas_en = matched[0]["en"]
        same = normalize(target) == normalize(atlas_en)

        if mode in {"preserve", "fixed"}:
            if not same and term_id not in documented:
                errors.append(
                    f"drift {term_id}: modo {mode} debería conservar '{atlas_en}' "
                    f"pero su target es '{target}'."
                )
        elif mode == "contextual" and not same:
            if term_id in documented:
                exceptions.append(f"{term_id}: '{atlas_en}' → '{target}' (comunidad)")
            else:
                warnings.append(
                    f"revisión {term_id}: efecto/rótulo '{atlas_en}' traducido a "
                    f"'{target}' sin nota de comunidad documentada."
                )


def check_community(community: dict, errors: list[str]) -> None:
    seen: dict[str, str] = {}
    for term in community.get("terms", []):
        for src in term.get("source") or []:
            key = normalize(src)
            prev = seen.get(key)
            if prev and prev != term.get("id"):
                errors.append(
                    f"community: alias duplicado '{src}' en {prev} y {term.get('id')}."
                )
            seen[key] = term.get("id")


def build_report(repo: pathlib.Path) -> dict:
    fate = load_json(repo / CURATED)
    atlas = load_json(repo / ATLAS_MODULE)
    locale = load_json(repo / LOCALE_MODULE)
    community = load_json(repo / COMMUNITY_MODULE)

    errors: list[str] = []
    warnings: list[str] = []
    exceptions: list[str] = []

    check_locale(locale, errors)
    alias_to_entry = atlas_alias_map(atlas)
    documented = community_documented_ids(fate, community)
    check_curated(fate, alias_to_entry, documented, errors, warnings, exceptions)
    check_community(community, errors)

    entries = locale.get("entries", [])
    type_totals: dict[str, dict[str, int]] = {}
    for entry in entries:
        bucket = type_totals.setdefault(entry.get("type"), {"preserve": 0, "translate": 0})
        bucket[entry.get("mode", "preserve")] += 1

    return {
        "atlas_entries": len(atlas.get("entries", [])),
        "locale_entries": len(entries),
        "curated_terms": len(fate.get("terms", [])),
        "community_terms": len(community.get("terms", [])),
        "coverage_by_type": {k: type_totals[k] for k in sorted(type_totals)},
        "errors": errors,
        "warnings": warnings,
        "exceptions": exceptions,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", default=None, help="repository root")
    parser.add_argument("--json", action="store_true", help="salida JSON")
    parser.add_argument("--strict", action="store_true", help="fallar también con advertencias")
    args = parser.parse_args()

    repo = pathlib.Path(args.repo) if args.repo else pathlib.Path(__file__).resolve().parent.parent
    report = build_report(repo)

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print("CONTRASTE GLOSARIO ↔ ATLAS ACADEMY")
        print(f"- Entradas Atlas: {report['atlas_entries']}")
        print(f"- Entradas de política es-419: {report['locale_entries']}")
        print(f"- Términos curados: {report['curated_terms']} | comunidad: {report['community_terms']}")
        print("- Cobertura por tipo (preserve/translate):")
        for kind, bucket in report["coverage_by_type"].items():
            print(f"    {kind:<15} preserve={bucket['preserve']:<5} translate={bucket['translate']}")
        print(f"- Excepciones de comunidad documentadas: {len(report['exceptions'])}")
        for line in report["exceptions"]:
            print(f"    · {line}")
        if report["warnings"]:
            print(f"- Advertencias ({len(report['warnings'])}):")
            for line in report["warnings"]:
                print(f"    ! {line}")
        if report["errors"]:
            print(f"- INCONSISTENCIAS ({len(report['errors'])}):")
            for line in report["errors"]:
                print(f"    ✗ {line}")

    if report["errors"]:
        return 1
    if args.strict and report["warnings"]:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
