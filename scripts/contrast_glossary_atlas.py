#!/usr/bin/env python3
"""Contrast the curated glossary and the es-419 locale against the Atlas index.

The Atlas Academy index (``glossary/modules/fgo_atlas_academy.json``) is the
source of truth for the 8.7k+ official names (Servants, Craft Essences,
Command/Mystic Codes, items, events, skills, Noble Phantasms, arcs, chapters).
Two derived artefacts must stay consistent with it:

  - ``glossary/fate.json``            — the curated glossary (canon).
  - ``glossary/modules/fgo_atlas_locale_es.json`` — the es-419 locale policy.

This is the "continuous contrast" check the project runs in CI: whenever Atlas
is refreshed (``build_atlas_glossary.py --refresh``) or the glossary is edited,
this script re-checks that the Spanish layer still matches the official names
and that nothing was translated by mistake. It never edits files.

Checks (errors fail the run; warnings are review prompts):

  E1 integrity        locale module points at the same Atlas version; the entry
                      set is a 1:1 cover of the Atlas index; every entry keeps
                      its type and a valid mode.
  E2 preserve         entries marked ``preserve`` keep the official English form
                      unchanged (community convention).
  E3 translate scope  only chapter/arc labels (and curated overrides) are
                      rendered in Spanish; nothing else is translated.
  E4 curated backing  every translated chapter/arc is backed by a curated
                      glossary term with the exact same target.
  W1 unlocalized      chapter/arc labels that are still Japanese-only (pending
                      an official/community Spanish form).
  W2 policy review    curated terms that translate a name which also exists as
                      an Atlas proper-noun entity (kept in English by the
                      community) and whose notes do not yet cite the community.

Usage:
    python3 scripts/contrast_glossary_atlas.py [--strict] [--json]

``--strict`` turns warnings into errors (exit 1). ``--json`` prints a report.
"""

from __future__ import annotations

import argparse
import json
import pathlib
import re
import sys
import unicodedata
from typing import Any

ROOT = pathlib.Path(__file__).resolve().parents[1]
ATLAS_MODULE = pathlib.Path("glossary/modules/fgo_atlas_academy.json")
CURATED = pathlib.Path("glossary/fate.json")
LOCALE_MODULE = pathlib.Path("glossary/modules/fgo_atlas_locale_es.json")

VALID_MODES = {"preserve", "translate"}
TRANSLATE_TYPES = {"chapter", "arc"}
# Proper nouns / in-game labels the community keeps in the official English form.
PRESERVE_TYPES = {
    "servant", "ce", "command_code", "mystic_code", "item", "event",
    "skill", "noble_phantasm",
}
COMMUNITY_MARK = "comunidad"
_CJK = re.compile(r"[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uff66-\uff9f]")


def normalize(value: Any) -> str:
    text = unicodedata.normalize("NFKC", str(value or "")).strip()
    return " ".join(text.split()).casefold()


def load_json(path: pathlib.Path) -> Any:
    return json.loads(path.read_text(encoding="utf-8"))


def has_cjk(text: str) -> bool:
    return bool(_CJK.search(text or ""))


def _atlas_lookup(entries: list[dict]) -> dict[str, list[dict]]:
    index: dict[str, list[dict]] = {}
    for entry in entries:
        keys = [entry.get("en"), entry.get("ja"), *(entry.get("alt") or [])]
        for key in keys:
            if isinstance(key, str) and key.strip():
                index.setdefault(normalize(key), []).append(entry)
    return index


def contrast(repo: pathlib.Path) -> dict:
    atlas = load_json(repo / ATLAS_MODULE)
    curated = load_json(repo / CURATED)
    locale = load_json(repo / LOCALE_MODULE)

    atlas_meta = atlas.get("module", {})
    locale_meta = locale.get("module", {})
    atlas_entries: list[dict] = atlas.get("entries", [])
    locale_entries: list[dict] = locale.get("entries", [])

    atlas_by_id = {e.get("id"): e for e in atlas_entries}
    atlas_index = _atlas_lookup(atlas_entries)
    curated_terms = curated.get("terms", [])

    errors: list[str] = []
    warnings: list[str] = []

    # E1 — integrity / 1:1 coverage -----------------------------------------
    if locale_meta.get("source_module") != atlas_meta.get("id"):
        errors.append(
            f"E1 locale.source_module='{locale_meta.get('source_module')}' "
            f"no coincide con Atlas id='{atlas_meta.get('id')}'."
        )
    if locale_meta.get("source_version") != atlas_meta.get("version"):
        errors.append(
            f"E1 locale.source_version='{locale_meta.get('source_version')}' "
            f"no coincide con Atlas version='{atlas_meta.get('version')}'."
        )
    counts = locale_meta.get("counts", {})
    if counts.get("total") != len(locale_entries):
        errors.append(
            f"E1 counts.total={counts.get('total')} != entradas={len(locale_entries)}."
        )
    locale_ids = [e.get("id") for e in locale_entries]
    if len(set(locale_ids)) != len(locale_ids):
        errors.append("E1 hay ids duplicados en la capa de localización.")
    missing = sorted(set(atlas_by_id) - set(locale_ids))
    extra = sorted(set(locale_ids) - set(atlas_by_id))
    if missing:
        errors.append(f"E1 entradas de Atlas sin localizar ({len(missing)}): {missing[:8]}…")
    if extra:
        errors.append(f"E1 entradas de localización ausentes en Atlas ({len(extra)}): {extra[:8]}…")

    curated_aliases = {
        normalize(src): term
        for term in curated_terms
        for src in term.get("source", [])
        if normalize(src)
    }

    translated = 0
    preserved = 0
    unlocalized: list[str] = []
    for entry in locale_entries:
        entry_id = entry.get("id")
        label = f"E? {entry_id}"
        atlas_entry = atlas_by_id.get(entry_id)
        if not atlas_entry:
            continue
        mode = entry.get("mode")
        source = entry.get("source") or []
        target = (entry.get("target") or "").strip()
        if not isinstance(source, list) or not source:
            errors.append(f"{label}: 'source' vacío.")
        if not target:
            errors.append(f"{label}: 'target' vacío.")
        if mode not in VALID_MODES:
            errors.append(f"{label}: modo no admitido '{mode}'.")
            continue
        if entry.get("type") != atlas_entry.get("type"):
            errors.append(
                f"{label}: type='{entry.get('type')}' != Atlas "
                f"type='{atlas_entry.get('type')}'."
            )

        official_en = (atlas_entry.get("en") or "").strip()
        official_ja = (atlas_entry.get("ja") or "").strip()
        official = official_en or official_ja

        if mode == "preserve":
            preserved += 1
            # E2 — preserved entries keep the official form verbatim.
            if target != official:
                errors.append(
                    f"E2 {entry_id}: preserve debe conservar el nombre oficial "
                    f"'{official}' pero tiene '{target}'."
                )
            continue

        # mode == "translate"
        translated += 1
        # E3 — only chapter/arc labels may be translated.
        if entry.get("type") not in TRANSLATE_TYPES:
            errors.append(
                f"E3 {entry_id}: type='{entry.get('type')}' no puede traducirse "
                "(solo chapter/arc)."
            )
        # E4 — every translation must be backed by a curated term.
        backing = None
        for candidate in (official_en, official_ja, *(atlas_entry.get("alt") or []),
                          *(s for s in source if isinstance(s, str))):
            term = curated_aliases.get(normalize(candidate))
            if term and (term.get("target") or "").strip() == target:
                backing = term
                break
        if not backing:
            errors.append(
                f"E4 {entry_id}: la traducción '{target}' no está respaldada por "
                "un término curado con el mismo target."
            )
        # W1 — a translated label should not still be Japanese-only.
        if has_cjk(target):
            unlocalized.append(entry_id)

    # W1 (cont.) — chapter/arc preserved but still Japanese-only.
    for entry in locale_entries:
        entry_id = entry.get("id")
        if entry.get("type") in TRANSLATE_TYPES and entry.get("mode") == "preserve":
            target = (entry.get("target") or "").strip()
            if target and has_cjk(target):
                unlocalized.append(entry_id)
    if unlocalized:
        warnings.append(
            f"W1 {len(unlocalized)} rótulo(s) de capítulo/arco siguen sin "
            f"forma española (pendiente): {sorted(set(unlocalized))}."
        )

    # W2 — policy review: curated terms translating a proper-noun entity ------
    conflict: list[str] = []
    for term in curated_terms:
        term_id = term.get("id")
        mode = term.get("mode")
        if mode not in {"contextual", "fixed"}:
            continue
        target = (term.get("target") or "").strip()
        sources = [normalize(s) for s in term.get("source", []) if normalize(s)]
        if not target or normalize(target) in sources:
            continue
        types: set[str] = set()
        for src in sources:
            for matched in atlas_index.get(src, []):
                types.add(matched.get("type"))
        if not (types & PRESERVE_TYPES):
            continue
        if COMMUNITY_MARK in (term.get("notes") or "").lower():
            continue
        conflict.append(term_id)
    if conflict:
        warnings.append(
            f"W2 {len(conflict)} término(s) traducen un nombre propio de Atlas "
            "sin nota de comunidad; revisar si deben conservarse en inglés: "
            f"{sorted(conflict)}."
        )

    return {
        "atlas_version": atlas_meta.get("version"),
        "locale_version": locale_meta.get("version"),
        "entries": len(locale_entries),
        "preserved": preserved,
        "translated": translated,
        "errors": errors,
        "warnings": warnings,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--strict", action="store_true",
                        help="trata los avisos como errores (falla si hay avisos)")
    parser.add_argument("--json", action="store_true",
                        help="imprime el informe en JSON")
    parser.add_argument("--repo", default=None, help="raíz del repositorio")
    args = parser.parse_args()

    repo = pathlib.Path(args.repo) if args.repo else ROOT
    report = contrast(repo)

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print(
            f"Atlas v{report['atlas_version']} ↔ locale v{report['locale_version']}: "
            f"{report['entries']} entradas "
            f"({report['preserved']} preservadas, {report['translated']} traducidas)."
        )
        for message in report["errors"]:
            print(f"  ERROR {message}")
        for message in report["warnings"]:
            print(f"  AVISO {message}")
        if not report["errors"]:
            print("Contraste sin discrepancias funcionales."
                  if not report["warnings"] else "Contraste válido (avisos de revisión).")

    if report["errors"] or (args.strict and report["warnings"]):
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
