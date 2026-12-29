#!/usr/bin/env python3
"""Banco de pruebas OCR para ChaldeaTranslator (stand-in de escritorio).

Mide, sobre el corpus real de banners/titulos de Fate/Grand Order en
ocr-tests/, cuanto tarda el OCR en reconocer el texto de cada imagen:

  * tiempo de reconocimiento por imagen y por caracter (japones / ingles);
  * recall/precision a nivel de caracter frente al titulo conocido del
    manifest (catalogos de capitulo y evento);
  * tiempo de la capa de traduccion local determinista (resolucion de
    glosario + construccion de prompt).

El motor OCR real de la app (MeikiOCR/PaddleOCR/ML Kit) es ONNX y solo se
ejecuta en el dispositivo; aqui se usa Tesseract JP/EN como stand-in de
escritorio para fijar linea base de tiempos y detectar errores de corpus.

Uso:
  python scripts/ocr_benchmark.py                     # todo el corpus
  python scripts/ocr_benchmark.py --limit 20          # muestra rapida
  python scripts/ocr_benchmark.py --json-out r.json   # informe JSON
"""

import argparse
import json
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

from PIL import Image

REPO_ROOT = Path(__file__).resolve().parent.parent
OCR_TESTS = REPO_ROOT / "ocr-tests"
GLOSSARY = REPO_ROOT / "glossary" / "fate.json"

JP_CORPORA = ("fgo_chapters", "fgo_events", "fgo_jp")
EN_CORPORA = ("fgo_en", "fgo_story")
DEFAULT_LANGS = ("jpn", "eng")
IMAGE_SUFFIXES = (".png", ".jpg", ".jpeg")


# --------------------------------------------------------------------------
# Preparacion de imagen y conteo de caracteres
# --------------------------------------------------------------------------

def count_glyphs(text):
    """Cuenta caracteres con contenido (sin espacios ni control)."""
    return sum(1 for char in text if not char.isspace() and char.isprintable())


def prepare_image(path, upscale):
    """Aplana el alfa sobre blanco y reescala; devuelve una ruta temporal."""
    image = Image.open(path)
    if image.mode in ("RGBA", "LA", "P"):
        image = image.convert("RGBA")
        background = Image.new("RGBA", image.size, (255, 255, 255, 255))
        image = Image.alpha_composite(background, image).convert("RGB")
    else:
        image = image.convert("RGB")

    if upscale and upscale != 1:
        image = image.resize(
            (image.width * upscale, image.height * upscale),
            Image.LANCZOS,
        )

    handle = tempfile.NamedTemporaryFile(suffix=".png", delete=False)
    handle.close()
    image.save(handle.name)
    return handle.name


# --------------------------------------------------------------------------
# Motor OCR (Tesseract ejecutado como subproceso para medir su tiempo)
# --------------------------------------------------------------------------

def run_tesseract(image_path, lang, psm):
    """Ejecuta tesseract y devuelve (texto, milisegundos)."""
    command = [
        "tesseract", image_path, "stdout",
        "-l", lang, "--psm", str(psm),
    ]
    start = time.perf_counter()
    result = subprocess.run(
        command, capture_output=True, text=True,
    )
    elapsed_ms = (time.perf_counter() - start) * 1000.0
    if result.returncode != 0:
        return "", elapsed_ms
    return result.stdout.strip(), elapsed_ms


# --------------------------------------------------------------------------
# Comparacion con el titulo conocido (recall/precision por caracter)
# --------------------------------------------------------------------------

_NON_WORD = re.compile(r"[\s\W_]+", re.UNICODE)


def normalize(text):
    return _NON_WORD.sub("", text or "").casefold()


def char_scores(found, expected):
    """Recall y precision a nivel de caracter (multiset)."""
    found_norm = normalize(found)
    expected_norm = normalize(expected)
    if not expected_norm:
        return None
    found_hist = {}
    for char in found_norm:
        found_hist[char] = found_hist.get(char, 0) + 1
    hits = 0
    for char in expected_norm:
        if found_hist.get(char, 0) > 0:
            found_hist[char] -= 1
            hits += 1
    recall = hits / len(expected_norm)
    precision = hits / len(found_norm) if found_norm else 0.0
    return {"recall": recall, "precision": precision}


# --------------------------------------------------------------------------
# Capa de traduccion local determinista
# --------------------------------------------------------------------------

def load_translation_layer():
    sys.path.insert(0, str(REPO_ROOT))
    from core import prompts  # noqa: WPS433 (import local)

    glossary = json.loads(GLOSSARY.read_text(encoding="utf-8"))
    return prompts, glossary


def translate_fast(prompts, glossary, text):
    """Tiempo de resolucion de glosario + prompt (ms) sin inferencia LLM."""
    start = time.perf_counter()
    terms = prompts.select_relevant_terms(glossary, source_text=text)
    prompts.build_translation_prompt(text, glossary=glossary, content_type="narration")
    elapsed_ms = (time.perf_counter() - start) * 1000.0
    return elapsed_ms, len(terms)


# --------------------------------------------------------------------------
# Recoleccion del corpus
# --------------------------------------------------------------------------

def load_manifest(directory):
    manifest = directory / "manifest.json"
    if not manifest.is_file():
        return {}
    entries = json.loads(manifest.read_text(encoding="utf-8"))
    return {entry["file"]: entry for entry in entries}


def collect_corpus(limit=None):
    items = []
    for group in JP_CORPORA + EN_CORPORA:
        directory = OCR_TESTS / group
        if not directory.is_dir():
            continue
        manifest = load_manifest(directory)
        files = sorted(
            path for path in directory.iterdir()
            if path.suffix.lower() in IMAGE_SUFFIXES
        )
        for path in files:
            entry = manifest.get(path.name, {})
            items.append({
                "corpus": group,
                "lang": "jpn" if group in JP_CORPORA else "eng",
                "path": path,
                "name": entry.get("name", ""),
            })
    if limit:
        items = items[:limit]
    return items


# --------------------------------------------------------------------------
# Ejecucion
# --------------------------------------------------------------------------

def benchmark(items, langs, psm, upscale, translate):
    prompts = glossary = None
    if translate:
        try:
            prompts, glossary = load_translation_layer()
        except (ImportError, OSError, json.JSONDecodeError) as exc:
            print(f"Aviso: capa de traduccion no disponible: {exc}", file=sys.stderr)

    results = []
    for index, item in enumerate(items, start=1):
        prepared = prepare_image(item["path"], upscale)
        try:
            per_image = {}
            for lang in langs:
                text, elapsed_ms = run_tesseract(prepared, lang, psm)
                glyphs = count_glyphs(text)
                per_image[lang] = {
                    "ocr_ms": elapsed_ms,
                    "glyphs": glyphs,
                    "ms_per_glyph": (elapsed_ms / glyphs) if glyphs else None,
                    "text": text,
                }
        finally:
            Path(prepared).unlink(missing_ok=True)

        record = {
            "corpus": item["corpus"],
            "expected_lang": item["lang"],
            "file": item["path"].name,
            "name": item["name"],
            "engines": per_image,
        }

        primary = per_image.get(item["lang"])
        if primary and item["name"]:
            record["scores"] = char_scores(primary["text"], item["name"])

        if translate and prompts and glossary:
            text = (primary or {}).get("text", "")
            if text:
                elapsed_ms, n_terms = translate_fast(prompts, glossary, text)
                record["translate_ms"] = elapsed_ms
                record["translate_terms"] = n_terms

        results.append(record)
        print(f"  [{index}/{len(items)}] {item['corpus']}/{item['path'].name}")

    return results


def _engine_stats(records, lang, with_recall=False):
    ocr_times, per_glyph, glyphs_total = [], [], 0
    empty = 0
    for record in records:
        data = record["engines"].get(lang)
        if not data:
            continue
        ocr_times.append(data["ocr_ms"])
        glyphs_total += data["glyphs"]
        if data["glyphs"] == 0:
            empty += 1
        if data["ms_per_glyph"] is not None:
            per_glyph.append(data["ms_per_glyph"])

    entry = {
        "images": len(ocr_times),
        "empty_images": empty,
        "detection_rate": ((len(ocr_times) - empty) / len(ocr_times)) if ocr_times else None,
        "ocr_ms_mean": _mean(ocr_times),
        "ocr_ms_median": _median(ocr_times),
        "glyphs_total": glyphs_total,
        "ms_per_glyph_mean": _mean(per_glyph),
        "ms_per_glyph_median": _median(per_glyph),
        "ms_per_glyph_p90": _percentile(per_glyph, 90),
    }
    if with_recall:
        recalls = [r["scores"]["recall"] for r in records if r.get("scores")]
        if recalls:
            entry["recall_mean"] = _mean(recalls)
            entry["recall_median"] = _median(recalls)
    return entry


def summarize(results, langs):
    summary = {"images": len(results), "per_engine": {}}

    for lang in langs:
        summary["per_engine"][lang] = _engine_stats(results, lang)

    recalls = [
        record["scores"]["recall"]
        for record in results
        if record.get("scores")
    ]
    if recalls:
        summary["recall_mean"] = _mean(recalls)
        summary["recall_median"] = _median(recalls)

    translate_times = [
        record["translate_ms"]
        for record in results
        if "translate_ms" in record
    ]
    if translate_times:
        summary["translate_ms_mean"] = _mean(translate_times)
        summary["translate_ms_median"] = _median(translate_times)

    corpora = sorted({record["corpus"] for record in results})
    summary["per_corpus"] = {}
    for corpus in corpora:
        subset = [record for record in results if record["corpus"] == corpus]
        summary["per_corpus"][corpus] = {
            lang: _engine_stats(subset, lang, with_recall=True)
            for lang in langs
        }

    return summary


def _mean(values):
    return sum(values) / len(values) if values else None


def _median(values):
    if not values:
        return None
    ordered = sorted(values)
    middle = len(ordered) // 2
    if len(ordered) % 2:
        return ordered[middle]
    return (ordered[middle - 1] + ordered[middle]) / 2


def _percentile(values, percentile):
    if not values:
        return None
    ordered = sorted(values)
    rank = (percentile / 100.0) * (len(ordered) - 1)
    lower = int(rank)
    upper = min(lower + 1, len(ordered) - 1)
    fraction = rank - lower
    return ordered[lower] + (ordered[upper] - ordered[lower]) * fraction


def print_summary(summary, langs):
    print("\n== Resumen ==")
    print(f"Imagenes analizadas: {summary['images']}")
    for lang, entry in summary["per_engine"].items():
        print(f"\nMotor [{lang}]  ({entry['images']} imagenes, {entry['glyphs_total']} caracteres)")
        print(f"  tiempo OCR medio  : {_fmt(entry['ocr_ms_mean'])} ms/imagen")
        print(f"  tiempo OCR mediana: {_fmt(entry['ocr_ms_median'])} ms/imagen")
        print(f"  ms por caracter   : media {_fmt(entry['ms_per_glyph_mean'])} | "
              f"mediana {_fmt(entry['ms_per_glyph_median'])} | "
              f"p90 {_fmt(entry['ms_per_glyph_p90'])}")
        print(f"  deteccion de texto: {entry['detection_rate']:.0%} "
              f"({entry['empty_images']} imagenes sin texto)")
    if "recall_mean" in summary:
        print(f"\nRecall de titulos (por caracter): media {summary['recall_mean']:.3f} "
              f"| mediana {summary['recall_median']:.3f}")
    if "translate_ms_mean" in summary:
        print(f"Traduccion local (glosario+prompt): media {_fmt(summary['translate_ms_mean'])} ms "
              f"| mediana {_fmt(summary['translate_ms_median'])} ms")

    for corpus, engines in summary.get("per_corpus", {}).items():
        print(f"\n-- {corpus} --")
        for lang, entry in engines.items():
            extra = ""
            if "recall_mean" in entry:
                extra = f" | recall {entry['recall_mean']:.3f}"
            print(f"   [{lang}] {entry['images']} img | "
                  f"det {entry['detection_rate']:.0%} | "
                  f"{_fmt(entry['ocr_ms_median'])} ms/img | "
                  f"{_fmt(entry['ms_per_glyph_median'])} ms/car{extra}")


def _fmt(value):
    return "n/d" if value is None else f"{value:.1f}"


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--limit", type=int, help="limitar numero de imagenes")
    parser.add_argument("--langs", default=",".join(DEFAULT_LANGS),
                        help="idiomas OCR separados por coma")
    parser.add_argument("--psm", type=int, default=3, help="modo de segmentacion de pagina")
    parser.add_argument("--upscale", type=int, default=2, help="factor de reescalado")
    parser.add_argument("--no-translate", action="store_true",
                        help="omitir la medicion de la capa de traduccion")
    parser.add_argument("--json-out", help="ruta del informe JSON")
    parser.add_argument("--include-text", action="store_true",
                        help="incluir el texto OCR en el informe (puede contener trama)")
    args = parser.parse_args(argv)

    langs = tuple(lang.strip() for lang in args.langs.split(",") if lang.strip())
    if shutil.which("tesseract") is None:
        print("Tesseract no esta instalado (prueba: apt-get install "
              "tesseract-ocr tesseract-ocr-jpn).", file=sys.stderr)
        return 1
    items = collect_corpus(args.limit)
    if not items:
        print("No hay imagenes en ocr-tests/. Ejecuta fetch_ocr_corpus.py primero.",
              file=sys.stderr)
        return 1

    print(f"Corpus: {len(items)} imagenes | motores: {', '.join(langs)} | psm={args.psm}")
    results = benchmark(
        items, langs, args.psm, args.upscale, not args.no_translate,
    )
    summary = summarize(results, langs)
    print_summary(summary, langs)

    if args.json_out:
        if not args.include_text:
            for record in results:
                for data in record["engines"].values():
                    data.pop("text", None)
        report = {"summary": summary, "results": results}
        Path(args.json_out).write_text(
            json.dumps(report, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )
        print(f"\nInforme JSON: {args.json_out}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
