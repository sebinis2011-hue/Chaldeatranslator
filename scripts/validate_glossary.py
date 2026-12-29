#!/usr/bin/env python3
"""Validate canonical Fate terms and the generated Atlas Academy runtime index.

This is a consistency check, not a lore generator. New canon terminology still
requires primary-source review and human approval.
"""
from __future__ import annotations

import json
import sys
from collections import Counter
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[1]
ATLAS_TYPES = {
    "arc", "chapter", "servant", "ce", "command_code", "mystic_code",
    "item", "event", "skill", "noble_phantasm",
}
ATLAS_FIELDS = {"id", "type", "en", "ja", "part", "alt"}
VALID_MODES = {"fixed", "preserve", "contextual"}


def fail(message: str, errors: list[str]) -> None:
    errors.append(message)


def read_json(path: Path, errors: list[str]) -> Any | None:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as exc:
        fail(f"{path.relative_to(ROOT)}: JSON no válido o no disponible: {exc}", errors)
        return None


def validate_terms(label: str, value: Any, errors: list[str]) -> dict[str, dict]:
    if not isinstance(value, list):
        fail(f"{label}: 'terms' debe ser una lista.", errors)
        return {}
    by_id: dict[str, dict] = {}
    aliases: dict[str, str] = {}
    for index, term in enumerate(value):
        item_label = f"{label}[{index}]"
        if not isinstance(term, dict):
            fail(f"{item_label}: el término debe ser un objeto.", errors)
            continue
        term_id = term.get("id")
        sources = term.get("source")
        target = term.get("target")
        mode = term.get("mode")
        if not isinstance(term_id, str) or not term_id.strip():
            fail(f"{item_label}: falta id.", errors)
            continue
        if term_id in by_id:
            fail(f"{label}: id duplicado '{term_id}'.", errors)
        by_id[term_id] = term
        if not isinstance(sources, list) or not sources or any(
            not isinstance(source, str) or not source.strip() for source in sources
        ):
            fail(f"{item_label}: 'source' debe contener cadenas no vacías.", errors)
        else:
            for source in sources:
                alias = source.strip().casefold()
                previous = aliases.get(alias)
                if previous and previous != term_id:
                    fail(f"{label}: alias duplicado '{source}' en {previous} y {term_id}.", errors)
                aliases[alias] = term_id
        if not isinstance(target, str) or not target.strip():
            fail(f"{item_label}: falta target.", errors)
        if mode not in VALID_MODES:
            fail(f"{item_label}: modo no admitido '{mode}'.", errors)
    return by_id


def validate_atlas(module: Any, asset: Any, errors: list[str]) -> None:
    if not isinstance(module, dict) or not isinstance(asset, dict):
        fail("Atlas Academy: módulo y asset deben ser objetos JSON.", errors)
        return
    if module != asset:
        fail("Atlas Academy: glossary/modules y app/src/main/assets no coinciden.", errors)

    metadata = module.get("module", {})
    entries = module.get("entries", [])
    if metadata.get("id") != "fgo_atlas_academy":
        fail("Atlas Academy: module.id incorrecto.", errors)
    if metadata.get("spoiler_level") not in {"none", "jp_metadata"}:
        fail(
            "Atlas Academy: el índice debe ser names-only y declarar spoiler_level=none o jp_metadata.",
            errors,
        )
    if not isinstance(entries, list):
        fail("Atlas Academy: entries debe ser una lista.", errors)
        return

    ids: set[str] = set()
    counts: Counter[str] = Counter()
    for index, entry in enumerate(entries):
        label = f"Atlas Academy entries[{index}]"
        if not isinstance(entry, dict):
            fail(f"{label}: entrada no es objeto.", errors)
            continue
        entry_id = entry.get("id")
        entry_type = entry.get("type")
        if not isinstance(entry_id, str) or not entry_id:
            fail(f"{label}: id ausente.", errors)
        elif entry_id in ids:
            fail(f"Atlas Academy: id duplicado '{entry_id}'.", errors)
        else:
            ids.add(entry_id)
        if entry_type not in ATLAS_TYPES:
            fail(f"{label}: tipo no permitido '{entry_type}'.", errors)
        else:
            counts[entry_type] += 1
        if set(entry) - ATLAS_FIELDS:
            fail(f"{label}: contiene campos ajenos al índice de nombres: {sorted(set(entry) - ATLAS_FIELDS)}.", errors)
        if not any(isinstance(entry.get(key), str) and entry[key].strip() for key in ("en", "ja")):
            fail(f"{label}: falta un nombre inglés o japonés.", errors)
        if "part" in entry and entry["part"] not in {"1.0", "1.5", "2.0", "oc"}:
            fail(f"{label}: etiqueta de arco no permitida.", errors)
        if "alt" in entry and (
            not isinstance(entry["alt"], list)
            or any(not isinstance(alias, str) or not alias.strip() for alias in entry["alt"])
        ):
            fail(f"{label}: alt debe ser una lista de nombres no vacíos.", errors)

    declared = metadata.get("counts", {})
    if declared.get("total") != len(entries):
        fail("Atlas Academy: counts.total no coincide con entries.", errors)
    for kind, count in counts.items():
        if declared.get(kind) != count:
            fail(f"Atlas Academy: count de {kind} no coincide.", errors)


def main() -> int:
    errors: list[str] = []
    glossary_path = ROOT / "glossary/fate.json"
    app_glossary_path = ROOT / "app/src/main/assets/glossary/fate.json"
    glossary = read_json(glossary_path, errors)
    app_glossary = read_json(app_glossary_path, errors)
    if glossary is not None and app_glossary is not None:
        if glossary != app_glossary:
            fail("El glosario canónico no coincide con el asset Android.", errors)
        if glossary_path.read_bytes() != app_glossary_path.read_bytes():
            fail("El asset Android debe ser una copia byte a byte de glossary/fate.json.", errors)
        metadata = glossary.get("metadata", {})
        terms = glossary.get("terms", [])
        canonical = validate_terms("glossary/fate.json", terms, errors)
        if metadata.get("total_terms") != len(terms):
            fail("metadata.total_terms no coincide con el número real de términos.", errors)
        if metadata.get("language") != "es-419":
            fail("El idioma del glosario canónico debe seguir siendo es-419.", errors)

        modules_dir = ROOT / "glossary/modules"
        for path in sorted(modules_dir.glob("*.json")):
            module = read_json(path, errors)
            if not isinstance(module, dict) or "terms" not in module:
                continue
            module_terms = validate_terms(path.relative_to(ROOT).as_posix(), module["terms"], errors)
            for term_id, term in module_terms.items():
                if term_id not in canonical:
                    fail(f"{path.name}: {term_id} no está en fate.json.", errors)
                elif term != canonical[term_id]:
                    fail(f"{path.name}: {term_id} diverge de fate.json.", errors)

    atlas_module_path = ROOT / "glossary/modules/fgo_atlas_academy.json"
    atlas_asset_path = ROOT / "app/src/main/assets/glossary/atlas_names.json"
    atlas_module = read_json(atlas_module_path, errors)
    atlas_asset = read_json(atlas_asset_path, errors)
    if atlas_module_path.exists() and atlas_asset_path.exists():
        if atlas_module_path.read_bytes() != atlas_asset_path.read_bytes():
            fail("El catálogo Atlas Academy Android debe coincidir byte a byte con el módulo fuente.", errors)
    validate_atlas(atlas_module, atlas_asset, errors)

    if errors:
        print("VALIDACIÓN FALLIDA:")
        for error in errors:
            print(f"- {error}")
        return 1
    print("VALIDACIÓN OK: glosario Fate sincronizado, módulos coherentes y catálogo Atlas Academy íntegro.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
