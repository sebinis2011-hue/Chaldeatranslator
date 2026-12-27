#!/usr/bin/env python3
"""Build the Atlas Academy FGO terminology module for ChaldeaTranslator.

Downloads public game-data exports from the Atlas Academy API
(https://api.atlasacademy.io, the community API for Fate/Grand Order) and
generates a compact, spoiler-free proper-noun database:

  - glossary/modules/fgo_atlas_academy.json       (repo module, source of truth)
  - app/src/main/assets/glossary/atlas_names.json (runtime copy, kept in sync)

Spoiler policy (issue: "toda la terminologia, sin spoilers"):
  - NAMES ONLY. Only `name`/`longName` fields are ever read.
  - No profiles, no `detail` fields, no story text, no dialogue, no lore.
  - Only public game metadata: the playable servant roster, the craft essence
    list, command codes, mystic codes, items, event titles and the main-story
    chapter list (the same names shown on banners and the chapter screen).
  - Enemy-only stat entries (`enemyCollectionDetail`) are excluded because
    their names can be story reveals.
  - Main-story chapters carry a `part` tag: "1.0" (Observer on Timeless
    Temple), "1.5" (Epic of Remnant), "2.0" (Cosmos in the Lostbelt) and
    "oc" (Ordeal Call, the post-2.0 arc).

Usage:
    python3 scripts/build_atlas_glossary.py [--refresh] [--out-dir REPO_ROOT]

Requires Python 3.8+ (standard library only). Downloads are cached under
ATLAS_CACHE_DIR (default: system temp dir /chaldea-atlas) so reruns are cheap.
"""

from __future__ import annotations

import argparse
import datetime as _dt
import json
import os
import pathlib
import re
import sys
import tempfile
import time
import urllib.request

API = "https://api.atlasacademy.io"
REGIONS = ("NA", "JP")

# Lightweight name exports first, full exports only where no basic variant
# exists.
EXPORTS = {
    "basic_servant": "/export/{r}/basic_servant.json",
    "basic_equip": "/export/{r}/basic_equip.json",
    "basic_command_code": "/export/{r}/basic_command_code.json",
    "basic_mystic_code": "/export/{r}/basic_mystic_code.json",
    "item": "/export/{r}/nice_item.json",
    "event": "/export/{r}/nice_event.json",
    "war": "/export/{r}/nice_war.json",
    # Full-coverage exports (v3). Skills and noble phantasms only exist nested
    # inside the servant/CE exports; these are large, so they are optional
    # (a failed download skips them instead of aborting the whole build).
    "nice_servant": "/export/{r}/nice_servant.json",
    "nice_equip": "/export/{r}/nice_equip.json",
}
OPTIONAL_EXPORTS = {"nice_servant", "nice_equip"}

SERVANT_TYPES = {"normal", "heroine"}
EXCLUDED_ITEM_TYPES = {"svtCoin", "itemSelect", "anonymous"}
EVENT_TYPES = {"eventQuest"}
ENEMY_TYPES = {"enemy", "enemyCollection", "enemyCollectionDetail"}

# Main-story chapters are discovered from the war flags instead of fixed id
# ranges, so new chapters (Ordeal Call shortcuts such as 40401/40501, the JP-only
# 406/407 with 40601/40701, Aftertime 500/501) are picked up automatically.
#
# * `mainScenario` marks the chapter war itself (ids 100..., 201..., 300...).
# * `areaBoardShortcut` marks the shortcut wars of a chapter; the chapter number
#   is `id // 100` (40401 -> 404).
# * `noticeBoard` wars and entries whose name is "-" are placeholders: ignored.
# Chapter numbers map to the arc by hundreds: 1xx -> 1.0, 2xx -> 1.5, 3xx -> 2.0;
# 4xx (Ordeal Call) and 5xx (Aftertime epilogues) are grouped under "oc".
CHAPTER_PART_BY_HUNDREDS = {1: "1.0", 2: "1.5", 3: "2.0", 4: "oc", 5: "oc"}
ARC_CONTAINERS = {11000: "1.0", 12000: "1.5", 13000: "2.0"}

TYPE_ORDER = {
    "arc": 0,
    "chapter": 1,
    "servant": 2,
    "ce": 3,
    "command_code": 4,
    "mystic_code": 5,
    "item": 6,
    "event": 7,
    "skill": 8,
    "noble_phantasm": 9,
    "enemy": 12,
    "spot": 13,
    "quest": 14,
}
ENTRY_PREFIX = {
    "arc": "war",
    "chapter": "war",
    "servant": "svt",
    "ce": "ce",
    "command_code": "cc",
    "mystic_code": "mc",
    "item": "item",
    "event": "event",
    "skill": "skill",
    "noble_phantasm": "np",
    "enemy": "enemy",
    "spot": "spot",
    "quest": "quest",
}
MODULE_VERSION = "3.0.0"

# Leading arc markers in war long names: "1/", "1.5/", "２/" (full width).
_ARC_MARKER = re.compile("^[0-9０-９.．]{1,4}[/／]")


def cache_dir() -> pathlib.Path:
    root = os.environ.get("ATLAS_CACHE_DIR")
    base = pathlib.Path(root) if root else pathlib.Path(
        tempfile.gettempdir()) / "chaldea-atlas"
    base.mkdir(parents=True, exist_ok=True)
    return base


# The bulk-export endpoints are meant for exactly this kind of batch fetch,
# but we still pace the downloads at ~1 request/second to stay polite with
# the community API.
REQUEST_DELAY_S = 1.0
_last_request = 0.0


def download(region: str, key: str, refresh: bool) -> list:
    global _last_request
    path = cache_dir() / f"{region}_{key}.json"
    if refresh or not path.exists():
        waited = time.monotonic() - _last_request
        if _last_request and waited < REQUEST_DELAY_S:
            time.sleep(REQUEST_DELAY_S - waited)
        url = API + EXPORTS[key].format(r=region)
        with urllib.request.urlopen(url, timeout=300) as resp:
            data = resp.read()
        _last_request = time.monotonic()
        path.write_bytes(data)
    with path.open(encoding="utf-8") as fh:
        return json.load(fh)


def war_chapter_part(war: dict) -> str | None:
    """Arc tag ("1.0", "1.5", "2.0", "oc") for a main-story war, else None."""
    flags = set(war.get("flags") or [])
    if "noticeBoard" in flags:
        return None
    if clean(war.get("name")) == "" and clean(war.get("longName")) == "":
        return None
    war_id = war.get("id")
    if not isinstance(war_id, int):
        return None
    if "areaBoardShortcut" in flags:
        chapter = war_id // 100
    elif "mainScenario" in flags:
        chapter = war_id
    else:
        return None
    return CHAPTER_PART_BY_HUNDREDS.get(chapter // 100)


def clean(value) -> str:
    text = (value or "").strip()
    return "" if text in {"-", "None"} else text


def split_long_name(long_name) -> tuple[str, str]:
    """'Singularity F' / 'Flame Contaminated City: Fuyuki' -> title, subtitle."""
    parts = [clean(p) for p in (long_name or "").splitlines() if clean(p)]
    if not parts:
        return "", ""
    title = _ARC_MARKER.sub("", parts[0]).rstrip(":：").strip()
    subtitle = parts[1].rstrip(":：").strip() if len(parts) > 1 else ""
    return title, subtitle


def pair_by_id(na_list: list, jp_list: list) -> dict:
    """Join NA and JP records by numeric id -> {id: (na_or_None, jp_or_None)}."""
    merged: dict = {}
    for item in na_list:
        merged[item["id"]] = (item, None)
    for item in jp_list:
        if item["id"] in merged:
            merged[item["id"]] = (merged[item["id"]][0], item)
        else:
            merged[item["id"]] = (None, item)
    return merged


MAX_NAME_LEN = 60  # real FGO titles are short; system notices disguise
# themselves as long event "names" and get dropped as noise.
# Sentence markers only appear in notice text, never in real titles.
NOTICE_MARKERS = (
    "している", "タップ", "されます", "します", "ました",
    "のお知らせ", "実施中", "開催中", "配信中",
)


def usable_name(value) -> str:
    # Equivalent to re.sub(r-whitespace-plus, single space) but written with
    # str.split/join so the file carries no backslashes at all: text
    # transports that rewrite escapes cannot corrupt the logic.
    text = " ".join(clean(value).split())
    if not 1 <= len(text) <= MAX_NAME_LEN:
        return ""
    if any(marker in text for marker in NOTICE_MARKERS):
        return ""
    return text


def make_entry(kind: str, numeric_id, na_obj, jp_obj, part=None, alt=()) -> dict | None:
    en = usable_name(na_obj.get("name")) if na_obj else ""
    ja = usable_name(jp_obj.get("name")) if jp_obj else ""
    if not en and not ja:
        return None
    entry = {"id": f"{ENTRY_PREFIX[kind]}-{numeric_id}", "type": kind}
    if en:
        entry["en"] = en
    if ja:
        entry["ja"] = ja
    if part:
        entry["part"] = part
    extra = [usable_name(a) for a in alt if usable_name(a)]
    if extra:
        entry["alt"] = extra
    return entry


def build_entries(refresh: bool) -> list:
    data = {}
    for key in EXPORTS:
        try:
            data[key] = {r: download(r, key, refresh) for r in REGIONS}
        except Exception as error:  # noqa: BLE001 - optional exports may be absent
            if key not in OPTIONAL_EXPORTS:
                raise
            print(f"WARNING: optional export {key} skipped: {error}", file=sys.stderr)
            data[key] = {r: [] for r in REGIONS}
    entries: list[dict] = []

    # --- Wars: arc container titles + main-story chapters ------------------
    wars_na = {w["id"]: w for w in data["war"]["NA"]}
    wars_jp = {w["id"]: w for w in data["war"]["JP"]}
    all_wars = {**wars_jp, **wars_na}
    main_ids = sorted(
        war_id for war_id, war in all_wars.items()
        if war_id in ARC_CONTAINERS or war_chapter_part(war) is not None
    )
    for war_id in main_ids:
        na, jp = wars_na.get(war_id), wars_jp.get(war_id)
        part = ARC_CONTAINERS.get(war_id) or war_chapter_part(all_wars[war_id])
        if part is None:
            continue
        kind = "arc" if war_id in ARC_CONTAINERS else "chapter"
        title_na, sub_na = split_long_name(na.get("longName") if na else "")
        title_jp, sub_jp = split_long_name(jp.get("longName") if jp else "")
        alt = [v for v in (sub_na, sub_jp) if v]
        made = make_entry(
            kind, war_id,
            {"name": title_na} if title_na else None,
            {"name": title_jp} if title_jp else None,
            part=part, alt=alt)
        if made:
            entries.append(made)

    # --- Named entities (servants, CEs, command codes, mystic codes) -------
    for kind, key in (("servant", "basic_servant"), ("ce", "basic_equip"),
                      ("command_code", "basic_command_code"),
                      ("mystic_code", "basic_mystic_code")):
        na_list, jp_list = data[key]["NA"], data[key]["JP"]
        if kind == "servant":
            na_list = [s for s in na_list if s.get("type") in SERVANT_TYPES]
            jp_list = [s for s in jp_list if s.get("type") in SERVANT_TYPES]
        merged = pair_by_id(na_list, jp_list)
        for numeric_id in sorted(merged):
            na, jp = merged[numeric_id]
            made = make_entry(kind, numeric_id, na, jp)
            if made:
                entries.append(made)

    # --- Items (materials, shop currency, event items) ---------------------
    na_items = [i for i in data["item"]["NA"] if i.get("type") not in EXCLUDED_ITEM_TYPES]
    jp_items = [i for i in data["item"]["JP"] if i.get("type") not in EXCLUDED_ITEM_TYPES]
    for numeric_id, (na, jp) in sorted(pair_by_id(na_items, jp_items).items()):
        made = make_entry("item", numeric_id, na, jp)
        if made:
            entries.append(made)

    # --- Events (story/lottery/challenge events only, titles only) ---------
    # Event ids are NOT stable between NA and JP for the same event, so each
    # region gets its own entry instead of a risky NA<->JP join: NA text
    # matches English titles, JP text matches Japanese titles.
    for region, tag in (("NA", "na"), ("JP", "jp")):
        events = [e for e in data["event"][region] if e.get("type") in EVENT_TYPES]
        for event in sorted(events, key=lambda e: e["id"]):
            made = make_entry("event", f"{tag}-{event['id']}", event, None)
            if made:
                entries.append(made)

    entries.extend(build_extended_entries(data))

    entries.sort(key=lambda e: (TYPE_ORDER[e["type"]], e["id"]))
    return entries


def _dedup_add(out: list, seen: set, entry: dict | None) -> None:
    """Many skills/quests share one name (e.g. "Charisma A"): keep it once."""
    if not entry:
        return
    key = (entry["type"], entry.get("en"), entry.get("ja"))
    if key in seen:
        return
    seen.add(key)
    out.append(entry)


def build_extended_entries(data: dict) -> list:
    """Skills, noble phantasms, enemies, spots and quests.

    Names only (never `detail`/`profile` text), de-duplicated by (en, ja).
    """
    out: list[dict] = []
    seen: set = set()

    def nested(records: list, field: str) -> list:
        items: dict = {}
        for record in records:
            for item in record.get(field) or []:
                if isinstance(item, dict) and "id" in item:
                    items.setdefault(item["id"], item)
        return list(items.values())

    for kind, sources in (
        ("skill", (("nice_servant", "skills"), ("nice_equip", "skills"))),
        ("noble_phantasm", (("nice_servant", "noblePhantasms"),)),
    ):
        na_all, jp_all = [], []
        for key, field in sources:
            na_all += nested(data[key]["NA"], field)
            jp_all += nested(data[key]["JP"], field)
        merged = pair_by_id(na_all, jp_all)
        for numeric_id in sorted(merged):
            na, jp = merged[numeric_id]
            _dedup_add(out, seen, make_entry(kind, numeric_id, na, jp))

    # Enemies: the non-playable rows of basic_servant.
    na_enemies = [s for s in data["basic_servant"]["NA"] if s.get("type") in ENEMY_TYPES]
    jp_enemies = [s for s in data["basic_servant"]["JP"] if s.get("type") in ENEMY_TYPES]
    for numeric_id, (na, jp) in sorted(pair_by_id(na_enemies, jp_enemies).items()):
        _dedup_add(out, seen, make_entry("enemy", numeric_id, na, jp))

    # Spots and quests inside every war.
    wars_na = {w["id"]: w for w in data["war"]["NA"]}
    wars_jp = {w["id"]: w for w in data["war"]["JP"]}
    for war_id in sorted(set(wars_na) | set(wars_jp)):
        spots_na = {sp["id"]: sp for sp in (wars_na.get(war_id) or {}).get("spots", [])}
        spots_jp = {sp["id"]: sp for sp in (wars_jp.get(war_id) or {}).get("spots", [])}
        for spot_id in sorted(set(spots_na) | set(spots_jp)):
            sn, sj = spots_na.get(spot_id), spots_jp.get(spot_id)
            _dedup_add(out, seen, make_entry("spot", spot_id, sn, sj))
            qn = {q["id"]: q for q in (sn or {}).get("quests", [])}
            qj = {q["id"]: q for q in (sj or {}).get("quests", [])}
            for quest_id in sorted(set(qn) | set(qj)):
                _dedup_add(out, seen, make_entry("quest", quest_id, qn.get(quest_id), qj.get(quest_id)))
    return out


def counts(entries: list) -> dict:
    result: dict = {}
    for entry in entries:
        result[entry["type"]] = result.get(entry["type"], 0) + 1
    result["total"] = len(entries)
    return result


def sync_fate_asset(repo: pathlib.Path) -> None:
    """Keep app/src/main/assets/glossary/fate.json identical to glossary/fate.json.

    The curated aggregate is edited by hand in glossary/; its packaged copy
    must always stay in sync (see glossary/README.md).
    """
    aggregate = repo / "glossary" / "fate.json"
    asset = repo / "app" / "src" / "main" / "assets" / "glossary" / "fate.json"
    if not aggregate.exists():
        return
    payload = aggregate.read_text(encoding="utf-8")
    if not asset.exists() or asset.read_text(encoding="utf-8") != payload:
        asset.parent.mkdir(parents=True, exist_ok=True)
        asset.write_text(payload, encoding="utf-8")
        print(f"synced {asset}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--refresh", action="store_true",
                        help="re-download exports even if cached")
    parser.add_argument("--out-dir", default=None,
                        help="repository root (default: parent of this script)")
    args = parser.parse_args()

    repo = pathlib.Path(args.out_dir) if args.out_dir else pathlib.Path(
        __file__).resolve().parent.parent
    module_path = repo / "glossary" / "modules" / "fgo_atlas_academy.json"
    asset_path = repo / "app" / "src" / "main" / "assets" / "glossary" / "atlas_names.json"

    entries = build_entries(args.refresh)
    if not entries:
        print("ERROR: no entries extracted", file=sys.stderr)
        return 1

    module = {
        "module": {
            "id": "fgo_atlas_academy",
            "name": "Nombres y terminología de Fate/Grand Order (Atlas Academy)",
            "canon_status": "official_confirmed",
            "spoiler_level": "full",
            "version": MODULE_VERSION,
            "format": "atlas-bulk-v1",
            "generator": "scripts/build_atlas_glossary.py",
            "sources": [
                "https://api.atlasacademy.io/",
                "https://api.atlasacademy.io/docs",
            ],
            "policy": {
                "names_only": True,
                "no_profiles": True,
                "no_story_text": True,
                "contains_spoilers": True,
                "excluded": [
                    "svtCoin/itemSelect (nombres derivados o transitorios)",
                    "perfiles, detalles y textos de historia",
                ],
                "parts": {
                    "1.0": "Observer on Timeless Temple",
                    "1.5": "Epic of Remnant",
                    "2.0": "Cosmos in the Lostbelt",
                    "oc": "Ordeal Call",
                },
            },
            "generated": _dt.date.today().isoformat(),
            "counts": counts(entries),
        },
        "entries": entries,
    }

    payload = json.dumps(module, ensure_ascii=False, separators=(",", ":")) + chr(10)
    for path in (module_path, asset_path):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(payload, encoding="utf-8")
        print(f"wrote {path} ({path.stat().st_size} bytes)")
    sync_fate_asset(repo)

    print("counts:", json.dumps(counts(entries), ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
