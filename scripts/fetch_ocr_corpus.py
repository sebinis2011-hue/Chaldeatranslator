#!/usr/bin/env python3
"""Descarga el corpus de imagenes OCR de Fate/Grand Order desde Atlas Academy.

Baja unicamente imagenes publicas de banner y cabecera (los titulos de
capitulo y de evento). No descarga guiones, dialogos ni texto de trama, de
modo que el corpus no filtra spoilers narrativos: solo nombres y arte
promocional ya publicados.

Fuentes:
  https://api.atlasacademy.io/export/JP/nice_war.json   (indice de wars)
  https://static.atlasacademy.io/JP/Banner/<archivo>.png

Uso:
  python scripts/fetch_ocr_corpus.py                 # capitulos + eventos
  python scripts/fetch_ocr_corpus.py --chapters      # solo historia principal
  python scripts/fetch_ocr_corpus.py --events        # solo eventos
  python scripts/fetch_ocr_corpus.py --force         # re-descargar todo
  python scripts/fetch_ocr_corpus.py --war-json RUTA # reusar un indice local
"""

import argparse
import hashlib
import json
import sys
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

REPO_ROOT = Path(__file__).resolve().parent.parent
OCR_TESTS = REPO_ROOT / "ocr-tests"
CHAPTERS_DIR = OCR_TESTS / "fgo_chapters"
EVENTS_DIR = OCR_TESTS / "fgo_events"
CACHE_DIR = OCR_TESTS / ".cache"

API_WAR = "https://api.atlasacademy.io/export/JP/nice_war.json"
USER_AGENT = "ChaldeaTranslator-ocr-corpus/1.0"

# Wars de la historia principal: Parte 1.0, Epic of Remnant (1.5), Parte 2.0
# (Lostbelt, incluido el prologo 300), Ordeal Call + Capitulo Final y la
# etapa After Time / Past Chaldea.
CHAPTER_WAR_IDS = tuple(
    list(range(100, 109))
    + list(range(201, 205))
    + list(range(300, 312))
    + list(range(400, 408))
    + [500, 501]
)


def http_get(url, timeout=60):
    """GET con User-Agent y soporte de proxy por entorno (urllib)."""
    request = Request(url, headers={"User-Agent": USER_AGENT}, method="GET")
    with urlopen(request, timeout=timeout) as response:
        status = getattr(response, "status", 200)
        data = response.read()
    return status, data


def http_get_retry(url, attempts=3, timeout=60):
    """Reintenta solo ante fallos de red transitorios; un 404 es definitivo."""
    last_error = None
    for attempt in range(attempts):
        try:
            return http_get(url, timeout=timeout)
        except HTTPError:
            raise
        except (URLError, TimeoutError, OSError) as exc:
            last_error = exc
            if attempt < attempts - 1:
                time.sleep(1.0 * (attempt + 1))
    raise last_error


def load_wars(war_json, force):
    """Devuelve la lista de wars del indice Atlas (con cache local)."""
    if war_json:
        return json.loads(Path(war_json).read_text(encoding="utf-8"))

    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    cache = CACHE_DIR / "nice_war.json"
    if cache.is_file() and not force:
        return json.loads(cache.read_text(encoding="utf-8"))

    status, data = http_get_retry(API_WAR, timeout=120)
    if status != 200:
        raise RuntimeError(f"El indice de wars devolvio HTTP {status}")
    cache.write_bytes(data)
    return json.loads(data)


def download(url, dest, force):
    """Descarga ``url`` en ``dest`` y devuelve metadatos del archivo."""
    if dest.is_file() and not force:
        payload = dest.read_bytes()
        return {
            "file": dest.name,
            "url": url,
            "http": "cached",
            "bytes": len(payload),
            "sha256": hashlib.sha256(payload).hexdigest(),
        }

    try:
        status, data = http_get_retry(url, timeout=60)
    except (HTTPError, URLError, TimeoutError, OSError) as exc:
        return {"file": dest.name, "url": url, "http": "error", "error": str(exc)}

    if status != 200:
        return {"file": dest.name, "url": url, "http": str(status)}

    dest.write_bytes(data)
    return {
        "file": dest.name,
        "url": url,
        "http": str(status),
        "bytes": len(data),
        "sha256": hashlib.sha256(data).hexdigest(),
    }


def _war_index(wars):
    return {war.get("id"): war for war in wars if isinstance(war, dict)}


def chapter_records(wars):
    """Registros (banner + cabecera) de la historia principal."""
    by_id = _war_index(wars)
    records = []
    for war_id in CHAPTER_WAR_IDS:
        war = by_id.get(war_id)
        if not war:
            continue
        name = war.get("longName") or war.get("name") or ""
        banner = war.get("banner")
        if banner:
            records.append({
                "warId": war_id,
                "name": name.replace("\n", " "),
                "kind": "banner",
                "url": banner,
                "file": f"war{war_id}_banner.png",
            })
        header = war.get("headerImage")
        if header:
            records.append({
                "warId": war_id,
                "name": name.replace("\n", " "),
                "kind": "header",
                "url": header,
                "file": f"war{war_id}_header.png",
            })
    return records


def event_records(wars):
    """Registros de banner de todos los eventos de historia (event_war_*)."""
    seen = set()
    records = []
    for war in wars:
        if not isinstance(war, dict):
            continue
        banner = war.get("banner") or ""
        if "/Banner/event_war_" not in banner:
            continue
        if banner in seen:
            continue
        seen.add(banner)
        war_id = war.get("id")
        records.append({
            "warId": war_id,
            "eventId": war.get("eventId") or 0,
            "name": (war.get("longName") or war.get("name") or "").replace("\n", " "),
            "kind": "banner",
            "url": banner,
            "file": f"evt{war_id}_banner.png",
        })
    return records


def fetch_group(records, directory, force):
    directory.mkdir(parents=True, exist_ok=True)
    manifest = []
    for record in records:
        url = record["url"]
        dest = directory / record["file"]
        meta = download(url, dest, force)
        entry = dict(record)
        entry.update(meta)
        manifest.append(entry)
        state = meta.get("http")
        print(f"  [{state}] {record['file']}  {record.get('name','')[:40]}")
    manifest.sort(key=lambda item: (item.get("warId") or 0, item.get("kind") or ""))
    (directory / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    ok = sum(1 for item in manifest if item.get("http") in ("200", "cached"))
    print(f"  -> {ok}/{len(manifest)} archivos en {directory.name}/")
    return manifest


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--chapters", action="store_true", help="solo historia principal")
    parser.add_argument("--events", action="store_true", help="solo eventos")
    parser.add_argument("--force", action="store_true", help="re-descargar")
    parser.add_argument("--war-json", help="indice nice_war.json local")
    args = parser.parse_args(argv)

    do_chapters = args.chapters or not args.events
    do_events = args.events or not args.chapters

    try:
        wars = load_wars(args.war_json, args.force)
    except (HTTPError, URLError, OSError, RuntimeError) as exc:
        print(f"No se pudo obtener el indice de wars: {exc}", file=sys.stderr)
        return 1

    print(f"Indice Atlas: {len(wars)} wars")

    if do_chapters:
        print("Historia principal (banners y cabeceras):")
        fetch_group(chapter_records(wars), CHAPTERS_DIR, args.force)

    if do_events:
        print("Eventos (banners):")
        fetch_group(event_records(wars), EVENTS_DIR, args.force)

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
