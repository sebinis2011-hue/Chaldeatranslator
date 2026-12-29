#!/usr/bin/env python3
"""Build the Spanish locale policy for the whole Atlas Academy index.

The Atlas Academy index (``glossary/modules/fgo_atlas_academy.json``) holds
8.7k+ names (Servants, Craft Essences, Command/Mystic Codes, items, events,
skills, Noble Phantasms, arcs and chapters) with their English and Japanese
forms. It is names-only and does not say which entries are kept in English and
which are rendered in Spanish.

This generator adds that missing layer: it reads the Atlas index and the curated
``glossary/fate.json`` and produces ``glossary/modules/fgo_atlas_locale_es.json``,
a Spanish *locale policy* where every Atlas entry gets a ``target`` and a
``mode``:

  - ``preserve``: keep the official English form (community convention).
  - ``translate``: render the established Spanish form.

Policy (matches the Fate/Grand Order Wiki en español translation guide,
https://fategrandorder.fandom.com/es/wiki/Fate/Grand_Order_Wiki:Guía_de_traducción):

  - Proper nouns and in-game labels (Servants, Craft Essences, Command/Mystic
    Codes, items, materials, events, skills, Noble Phantasms, classes,
    quest/menu labels, traits, attributes, alignments, buff/debuff) are kept in
    English exactly as in the official (NA) client.
  - The curated ``fate.json`` always wins: any entry whose English or Japanese
    name matches a curated source alias inherits its ``target``/``mode``. This
    keeps chapters, named characters and fixed terms consistent with the rest
    of the glossary.
  - Main-story chapter and arc labels (Singularity, Pseudo-Singularity,
    Lostbelt, Ordeal Call) are rendered in Spanish with the same wording as the
    curated chapter terms.
  - Generic mechanics that the community does translate are left to the curated
    glossary (``glossary/modules/fgo_community_es.json``), not to this file.

Usage:
    python3 scripts/build_atlas_locale_es.py [--out-dir REPO_ROOT] [--check]

``--check`` re-generates in memory and fails if the on-disk module differs.
"""

from __future__ import annotations

import argparse
import datetime as _dt
import json
import pathlib
import re
import sys
import unicodedata
from typing import Any

MODULE_VERSION = "1.0.0"
ATLAS_MODULE = pathlib.Path("glossary/modules/fgo_atlas_academy.json")
CURATED = pathlib.Path("glossary/fate.json")
OUT_MODULE = pathlib.Path("glossary/modules/fgo_atlas_locale_es.json")

# Community convention: these Atlas types are proper nouns / in-game labels and
# stay in the official English form in the Spanish client.
PRESERVE_TYPES = {
    "servant", "ce", "command_code", "mystic_code", "item", "event",
    "skill", "noble_phantasm",
}

# Structural story labels that the community (and the curated glossary) render in
# Spanish. Applied to the primary English title of chapter/arc entries only.
_ORDINALS = {
    "First": "Primera", "Second": "Segunda", "Third": "Tercera",
    "Fourth": "Cuarta", "Fifth": "Quinta", "Sixth": "Sexta",
    "Seventh": "Séptima", "Final": "Final",
}
_STRUCTURAL_RULES = [
    (re.compile(r"^Pseudo-Parallel World$"), "Pseudo-Mundo Paralelo"),
    (re.compile(r"^Pseudo-Singularity "), "Pseudo-Singularidad "),
    (re.compile(r"^Singularity "), "Singularidad "),
    (re.compile(r"^Lostbelt No\.(\d+)"), r"Lostbelt N.º \1"),
]
_ORDINAL_SINGULARITY = re.compile(r"^(First|Second|Third|Fourth|Fifth|Sixth|Seventh|Final) Singularity$")


def normalize(value: Any) -> str:
    text = unicodedata.normalize("NFKC", str(value or "")).strip()
    return " ".join(text.split()).casefold()


def load_json(path: pathlib.Path) -> Any:
    return json.loads(path.read_text(encoding="utf-8"))


def curated_overrides(curated: dict) -> dict[str, dict]:
    """Map every curated source alias (normalized) to its term."""
    overrides: dict[str, dict] = {}
    for term in curated.get("terms", []):
        for source in term.get("source", []):
            key = normalize(source)
            if key:
                overrides.setdefault(key, term)
    return overrides


def translate_structural(title: str) -> str | None:
    """Best-effort Spanish form of a main-story chapter/arc English title."""
    clean = (title or "").strip()
    if not clean:
        return None
    ordinal = _ORDINAL_SINGULARITY.match(clean)
    if ordinal:
        return f"{_ORDINALS[ordinal.group(1)]} Singularidad"
    for pattern, replacement in _STRUCTURAL_RULES:
        if pattern.search(clean):
            return pattern.sub(replacement, clean)
    return None


def _sources(en: str, ja: str) -> list[str]:
    seen: list[str] = []
    for value in (en, ja):
        if value and value not in seen:
            seen.append(value)
    return seen


def localize_entry(entry: dict, overrides: dict[str, dict]) -> dict | None:
    entry_type = entry.get("type")
    en = (entry.get("en") or "").strip()
    ja = (entry.get("ja") or "").strip()
    alt = [a.strip() for a in (entry.get("alt") or []) if isinstance(a, str) and a.strip()]
    if not en and not ja and not alt:
        return None
    sources = _sources(en, ja)

    # Main-story chapters and arc containers: the curated glossary holds the
    # established Spanish titles, so match against every known alias (including
    # the subtitle aliases that disambiguate "Lostbelt No.5" Atlantis/Olympus).
    if entry_type in {"chapter", "arc"}:
        for candidate in (en, ja, *alt):
            term = overrides.get(normalize(candidate))
            if term and (term.get("target") or "").strip():
                mode = "preserve" if term.get("mode") == "preserve" else "translate"
                return {
                    "id": entry["id"], "type": entry_type,
                    "source": sources or [candidate],
                    "target": term["target"].strip(), "mode": mode,
                }
        if en:
            translated = translate_structural(en)
            if translated:
                return {
                    "id": entry["id"], "type": entry_type,
                    "source": sources, "target": translated, "mode": "translate",
                }

    # Community convention: every other Atlas type is a proper noun or an
    # in-game label and keeps the official English form. The curated generic
    # terms act on dialogue text, not on these entity names, so they are not
    # applied here (that would cross-contaminate a Servant named "Anastasia"
    # with the "Lostbelt No.1 Anastasia" chapter title).
    display = en or ja or alt[0]
    return {
        "id": entry["id"], "type": entry_type,
        "source": sources or [display], "target": display, "mode": "preserve",
    }


def build(repo: pathlib.Path) -> dict:
    atlas = load_json(repo / ATLAS_MODULE)
    curated = load_json(repo / CURATED)
    overrides = curated_overrides(curated)

    entries: list[dict] = []
    for raw in atlas.get("entries", []):
        made = localize_entry(raw, overrides)
        if made:
            entries.append(made)

    counts: dict[str, Any] = {"total": len(entries)}
    by_type: dict[str, dict[str, int]] = {}
    for item in entries:
        bucket = by_type.setdefault(item["type"], {"preserve": 0, "translate": 0})
        bucket[item["mode"]] += 1
    counts["preserve"] = sum(1 for e in entries if e["mode"] == "preserve")
    counts["translate"] = sum(1 for e in entries if e["mode"] == "translate")
    counts["by_type"] = {k: by_type[k] for k in sorted(by_type)}

    return {
        "module": {
            "id": "fgo_atlas_locale_es",
            "name": "Localización es-419 del catálogo de nombres de Fate/Grand Order (Atlas Academy)",
            "language": "es-419",
            "canon_status": "community_policy",
            "source_module": atlas.get("module", {}).get("id"),
            "source_version": atlas.get("module", {}).get("version"),
            "version": MODULE_VERSION,
            "generator": "scripts/build_atlas_locale_es.py",
            "policy": {
                "keep_english": sorted(PRESERVE_TYPES),
                "translate": ["chapter", "arc", "curated_glossary_overrides"],
                "reference": (
                    "Fate/Grand Order Wiki (es): Guía de traducción — "
                    "https://fategrandorder.fandom.com/es/wiki/Fate/Grand_Order_Wiki:Guía_de_traducción"
                ),
                "note": (
                    "Los nombres propios y rótulos del juego se conservan en inglés "
                    "tal como en el cliente oficial (NA). El glosario curado "
                    "(fate.json) tiene prioridad y aporta las traducciones "
                    "establecidas de capítulos y términos fijos."
                ),
            },
            "attribution": (
                "Contains data from Atlas Academy API (https://api.atlasacademy.io/), "
                "licensed under ODC-BY 1.0."
            ),
            "generated": _dt.datetime.now(_dt.timezone.utc).isoformat(),
            "counts": counts,
        },
        "entries": entries,
    }


def _strip_volatile(module: dict) -> dict:
    """Drop the generation timestamp so ``--check`` compares only real content."""
    copy = json.loads(json.dumps(module))
    copy.get("module", {}).pop("generated", None)
    return copy


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out-dir", default=None,
                        help="repository root (default: parent of this script)")
    parser.add_argument("--check", action="store_true",
                        help="fail if the on-disk module is out of date")
    args = parser.parse_args()

    repo = pathlib.Path(args.out_dir) if args.out_dir else pathlib.Path(
        __file__).resolve().parent.parent
    module = build(repo)
    payload = json.dumps(module, ensure_ascii=False, indent=1) + "\n"
    out_path = repo / OUT_MODULE

    if args.check:
        if not out_path.exists():
            print(f"ERROR: {out_path} no existe; ejecuta el generador.", file=sys.stderr)
            return 1
        current = json.loads(out_path.read_text(encoding="utf-8"))
        if _strip_volatile(current) != _strip_volatile(module):
            print(f"ERROR: {out_path} está desactualizado; ejecuta el generador.", file=sys.stderr)
            return 1
        print(f"OK: {out_path} está actualizado ({module['module']['counts']['total']} entradas).")
        return 0

    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(payload, encoding="utf-8")
    counts = module["module"]["counts"]
    print(f"wrote {out_path} ({out_path.stat().st_size} bytes)")
    print(f"total={counts['total']} preserve={counts['preserve']} translate={counts['translate']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
