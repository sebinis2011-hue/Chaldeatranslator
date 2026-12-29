#!/usr/bin/env python3
"""Genera el modulo de nombres de Atlas Academy para el glosario de Chaldea.

Descarga los exports publicos de Atlas Academy (JP y NA) de Servants, Craft
Essences, Command Codes, Mystic Codes e Items, empareja por ``id`` y escribe
``app/src/main/assets/glossary/modules/atlas_names.json.gz`` con un termino por
nombre: fuente japonesa + inglesa, destino el nombre canonico en ingles.

Politica: solo nombres (``name``). No se incluyen descripciones, perfiles,
dialogos ni texto de historia, de modo que el modulo no aporta spoilers.
"""
from __future__ import annotations

import argparse
import gzip
import json
import urllib.request
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_OUTPUT = (
    PROJECT_ROOT / "app" / "src" / "main" / "assets" / "glossary" / "modules" / "atlas_names.json.gz"
)
BASE = "https://api.atlasacademy.io/export"

# (export, prefijo de id, categoria)
EXPORTS = [
    ("nice_servant", "servant", "servants"),
    ("nice_command_code", "command_code", "game_items"),
    ("nice_mystic_code", "mystic_code", "game_items"),
    ("nice_item", "item", "game_items"),
]


def fetch(url: str) -> list:
    request = urllib.request.Request(url, headers={"User-Agent": "ChaldeaTranslator-glossary/1.0"})
    with urllib.request.urlopen(request, timeout=120) as response:
        return json.loads(response.read().decode("utf-8"))


def build_terms(jp: list, na: list, prefix: str, category: str) -> list[dict]:
    na_by_id = {}
    for entry in na:
        if not isinstance(entry, dict):
            continue
        entry_id = entry.get("id")
        name = entry.get("name")
        if entry_id is None or not isinstance(name, str) or not name.strip():
            continue
        na_by_id[str(entry_id)] = name.strip()

    terms = []
    seen_sources = set()
    for entry in jp:
        if not isinstance(entry, dict):
            continue
        entry_id = entry.get("id")
        jp_name = entry.get("name")
        if entry_id is None or not isinstance(jp_name, str) or not jp_name.strip():
            continue
        target = na_by_id.get(str(entry_id))
        if not target:
            continue
        jp_name = jp_name.strip()
        if jp_name == target:
            continue
        sources = [jp_name]
        if target not in sources:
            sources.append(target)
        key = jp_name.casefold()
        if key in seen_sources:
            continue
        seen_sources.add(key)
        terms.append(
            {
                "id": f"atlas_{prefix}_{entry_id}",
                "source": sources,
                "target": target,
                "mode": "preserve",
                "category": category,
                "confidence": "atlas",
                "scope": "atlas",
            }
        )
    return terms


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args()

    terms: list[dict] = []
    for export, prefix, category in EXPORTS:
        jp = fetch(f"{BASE}/JP/{export}.json")
        na = fetch(f"{BASE}/NA/{export}.json")
        terms.extend(build_terms(jp, na, prefix, category))

    document = {
        "metadata": {
            "name": "Atlas Academy - nombres FGO",
            "version": "1.0.0",
            "language": "es-419",
            "description": (
                "Nombres de Servants, Craft Essences, Command Codes, Mystic Codes e "
                "Items de Fate/Grand Order emparejados JP/EN por id desde los exports "
                "publicos de Atlas Academy. Solo nombres; sin texto de historia."
            ),
            "total_terms": len(terms),
        },
        "rules": {
            "preserve_fixed_terms": True,
            "respect_context": True,
            "do_not_replace_with_synonyms": True,
        },
        "terms": terms,
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    payload = json.dumps(document, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    if args.output.suffix == ".gz":
        args.output.write_bytes(gzip.compress(payload, 9))
    else:
        args.output.write_bytes(payload)
    print(f"{len(terms)} terminos -> {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
