#!/usr/bin/env python3
"""Simulador del ciclo del traductor flotante de ChaldeaTranslator.

Reproduce, en Python puro, la maquina de estados del servicio Android:

  captura -> puerta de cambio -> OCR -> ensamblado de bloques -> filtro de
  recorte (overlay propio) -> traduccion por lotes -> colocacion del parche
  -> retiro de vistas obsoletas.

Se usa para simular los fallos reportados (no aparece la traduccion, no se
reemplaza el texto, el parche ocupa demasiado, faltan terminos Fate) y
verificar las correcciones sin un dispositivo. Sale con codigo 1 si algun
escenario falla.
"""
from __future__ import annotations

import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

MARKER = re.compile(r"^\s*\[\[OCR_(\d{1,4})]]\s*(.*)$")
CJK = range(0x3040, 0x30FF)


@dataclass
class Block:
    text: str
    left: int
    top: int
    right: int
    bottom: int

    @property
    def width(self) -> int:
        return max(1, self.right - self.left)

    @property
    def height(self) -> int:
        return max(1, self.bottom - self.top)


@dataclass
class Overlay:
    view_id: str
    left: int
    top: int
    width: int
    height: int
    text: str


def parse_marked(output: str) -> dict[int, str]:
    """Espejo de MarkedBatchParser (Kotlin)."""
    parsed: dict[int, str] = {}
    current: int | None = None
    buffer: list[str] = []

    def flush() -> None:
        nonlocal current, buffer
        if current is not None:
            value = " ".join(buffer).strip()
            if value and current not in parsed:
                parsed[current] = value
        current = None
        buffer = []

    for raw in output.splitlines():
        line = raw.strip().removeprefix("```").removesuffix("```").strip()
        match = MARKER.match(line)
        if match:
            flush()
            current = int(match.group(1))
            buffer = [match.group(2)]
        elif current is not None and line:
            buffer.append(line)
    flush()
    return parsed


def blend_cjk(text: str) -> bool:
    return any(ord(ch) in CJK for ch in text)


@dataclass
class SimulatedService:
    """Estado minimo del servicio; los tiempos se controlan con `tick`."""

    screen_width: int = 1080
    screen_height: int = 2400
    stable_frames: int = 2
    clean_settle_ticks: int = 1
    overlays: dict[str, Overlay] = field(default_factory=dict)
    views: dict[str, str] = field(default_factory=dict)
    layer_hidden: bool = False
    needs_clean_capture: bool = False
    clean_capture_remaining: int = 0
    clean_capture_frames: int = 2
    clean_frames: int = 0
    last_clean_capture_tick: int = -999
    clean_capture_min_interval_ticks: int = 3
    candidate_fingerprint: str = ""
    candidate_count: int = 0
    last_translated_fingerprint: str = ""
    pending: list[Block] | None = None
    translated_cache: dict[str, str] = field(default_factory=dict)
    diagnostics: list[str] = field(default_factory=list)
    ticks: int = 0

    # --- utilidades -----------------------------------------------------
    def fingerprint(self, blocks: list[Block]) -> str:
        return "\n".join(f"{b.text}|{b.left},{b.top},{b.right},{b.bottom}" for b in blocks)

    def covered(self, block: Block) -> bool:
        if self.clean_capture_remaining > 0 or getattr(self, "reading_clean", False):
            # Con la capa oculta su geometria tampoco descarta bloques nuevos.
            return False
        area = block.width * block.height
        for overlay in self.overlays.values():
            left = max(block.left, overlay.left)
            top = max(block.top, overlay.top)
            right = min(block.right, overlay.left + overlay.width)
            bottom = min(block.bottom, overlay.top + overlay.height)
            if right > left and bottom > top:
                if (right - left) * (bottom - top) * 10 >= area * 7:
                    return True
        return False

    def place(self, block: Block, text: str) -> tuple[int, int, int, int]:
        """Espejo de OverlaySizing.place."""
        target_width = min(
            max(block.width, int(self.screen_width * 0.78)),
            max(1, self.screen_width - 16),
        )
        left = min(max(8, block.left), max(8, self.screen_width - target_width - 8))
        chars_per_line = max(8, target_width // 14)
        lines = min(5, max(1, (len(text) + chars_per_line - 1) // chars_per_line))
        line_height = max(18, block.height // 2)
        needed = lines * line_height + 8
        max_height = max(block.height, int(block.height * 2.4))
        height = min(max(block.height, min(needed, max_height)), max(1, self.screen_height - block.top - 8))
        return left, block.top, target_width, height

    # --- OCR simulado ---------------------------------------------------
    def ocr(self, frame_text: str) -> list[Block]:
        """Un bloque de dialogo por linea no vacia, en la zona baja."""
        blocks: list[Block] = []
        y = 1500
        for index, line in enumerate(frame_text.splitlines()):
            if not line.strip():
                continue
            blocks.append(Block(line.strip(), 120, y + index * 90, 900, y + index * 90 + 70))
        return blocks

    def game_text(self, dialogue: str, translated: str | None) -> str:
        """Lo que ve la camara: si el parche esta visible, tapa el original."""
        if translated and not self.layer_hidden:
            return translated
        return dialogue

    # --- bucle ----------------------------------------------------------
    def tick(self, dialogue: str, translate_fn) -> None:
        self.ticks += 1
        self.reading_clean = False
        # Una captura limpia: la capa se oculta, se toma el fotograma y se
        # restaura. Si la peticion ya llego, este tick es ese fotograma.
        clean_this_tick = self.clean_capture_remaining > 0
        if self.needs_clean_capture and self.clean_capture_remaining == 0:
            self.needs_clean_capture = False
            self.clean_capture_remaining = self.clean_capture_frames
            self.last_clean_capture_tick = self.ticks
            self.layer_hidden = True
            # La lectura tapada no cuenta: el lote limpio empieza de cero.
            self.candidate_fingerprint = ""
            self.candidate_count = 0
            self.diagnostics.append(f"t{self.ticks}: capa oculta para captura limpia")
            return

        # En Kotlin la capa se restaura en el mismo instante en que se copia el
        # ultimo fotograma (consumeLatestFrame), no cuando llega su OCR. Por eso
        # el tick del ultimo fotograma limpio ya ve la capa visible, mientras la
        # lectura sigue siendo la del fotograma limpio ya copiado.
        reading_clean = clean_this_tick
        if clean_this_tick:
            self.clean_capture_remaining -= 1
            self.clean_frames += 1
            if self.clean_capture_remaining == 0:
                self.layer_hidden = False

        # El texto lo determina el estado de la capa EN EL MOMENTO DE COPIAR
        # (antes de restaurar). Un fotograma limpio lee el dialogo del juego.
        translated_here = None if reading_clean else next(iter(self.views.values()), None)
        blocks = self.ocr(self.game_text(dialogue, translated_here))
        self.reading_clean = reading_clean
        visible = [b for b in blocks if not self.covered(b)]

        if not visible and blocks and not reading_clean:
            # Todo lo detectado esta bajo nuestro propio parche.
            if self.views:
                self.candidate_fingerprint = ""
                self.candidate_count = 0
                if self.ticks - self.last_clean_capture_tick >= self.clean_capture_min_interval_ticks:
                    self.needs_clean_capture = True
                    self.diagnostics.append(f"t{self.ticks}: todo cubierto, pedir captura limpia")
            return

        fp = self.fingerprint(visible)
        if fp == self.candidate_fingerprint:
            self.candidate_count += 1
        else:
            self.candidate_fingerprint = fp
            self.candidate_count = 1

        if self.candidate_count >= self.stable_frames and fp != self.last_translated_fingerprint:
            for block in visible:
                key = block.text
                translated = self.translated_cache.get(key)
                if translated is None:
                    translated = translate_fn(key)
                    self.translated_cache[key] = translated
                left, top, width, height = self.place(block, translated)
                assert left >= 0 and left + width <= self.screen_width, "parche fuera de pantalla"
                assert top >= 0 and top + height <= self.screen_height, "parche fuera de pantalla"
                self.overlays[key] = Overlay(key, left, top, width, height, translated)
                self.views[key] = translated
            valid = {b.text for b in visible}
            for key in list(self.views):
                if key not in valid:
                    self.views.pop(key, None)
                    self.overlays.pop(key, None)
            self.last_translated_fingerprint = fp
            self.diagnostics.append(f"t{self.ticks}: traducidos {len(visible)} bloques")


def run_scenario(name: str, dialogue: str, translate_fn, ticks: int = 8) -> SimulatedService:
    service = SimulatedService()
    for _ in range(ticks):
        service.tick(dialogue, translate_fn)
    print(f"[{name}] vistas={list(service.views.values())} parches={len(service.overlays)}")
    for line in service.diagnostics[-4:]:
        print("   ", line)
    return service


def main() -> int:
    failures: list[str] = []
    fake = lambda text: "ES:" + text

    # 1. La traduccion aparece en un dialogo estatico.
    service = run_scenario("aparece", "こんにちは、マスター。", fake)
    if not service.views:
        failures.append("no aparece la traduccion en pantalla estatica")

    # 2. El dialogo cambia y la traduccion se reemplaza (captura limpia).
    service = SimulatedService()
    service.tick("こんにちは、マスター。", fake)
    service.tick("こんにちは、マスター。", fake)
    first = list(service.views.values())
    for _ in range(4):
        service.tick("行くぞ、マスター。", fake)
    second = list(service.views.values())
    if not first or not second or first == second:
        failures.append("no se reemplaza el texto cuando cambia el dialogo")

    # 3. El parche de espanol no se sale de la pantalla y se limita a 2.4x.
    for block in (Block("x", 10, 2300, 400, 2360), Block("y", 950, 1500, 1080, 1600)):
        left, top, width, height = SimulatedService().place(block, "Una traduccion bastante larga " * 8)
        if left < 0 or top < 0 or left + width > 1080 or top + height > 2400:
            failures.append(f"parche fuera de pantalla para {block}")
        if height > int(block.height * 2.4):
            failures.append("el parche crece mas de 2.4x la caja OCR")

    # 4. Lote marcado: acepta marcadores sin relleno, un duplicado no pisa.
    parsed = parse_marked("[[OCR_0]] Hola\n[[OCR_000]] Pisado\n[[OCR_1]] Adios")
    if parsed.get(0) != "Hola" or parsed.get(1) != "Adios":
        failures.append(f"parser de lotes incorrecto: {parsed}")
    if parse_marked("```\n[[OCR_000]] Uno\n```").get(0) != "Uno":
        failures.append("el parser no limpia las vallas Markdown")

    # 5. Terminologia Fate forzada por el perfil de historia.
    glossary = load_glossary()
    prompt = build_prompt("令呪を使う。", glossary)
    if "Command Spell" not in prompt:
        failures.append("el prompt no incluye el termino forzado Command Spell")
    if "Guerra del Santo Grial" not in build_prompt("聖杯戦争が始まる。", glossary):
        failures.append("falta la traduccion canon de 聖杯戦争")
    atlas = load_atlas()
    merged = merge_terms(glossary["terms"], atlas["terms"])
    atlas_prompt = build_prompt("アルトリア・ペンドラゴンが来た。", {"terms": merged})
    if "Altria Pendragon" not in atlas_prompt:
        failures.append("el glosario Atlas no aporta el nombre de Servant al prompt")

    print()
    if failures:
        print("FALLOS:")
        for item in failures:
            print(" -", item)
        return 1
    print("Simulacion OK: 0 fallos")
    return 0


def load_glossary() -> dict:
    import json
    from pathlib import Path

    root = Path(__file__).resolve().parent.parent
    return json.loads((root / "glossary" / "fate.json").read_text(encoding="utf-8"))


def load_atlas() -> dict:
    import json
    from pathlib import Path

    root = Path(__file__).resolve().parent.parent
    import gzip

    return json.loads(
        gzip.decompress(
            (root / "app" / "src" / "main" / "assets" / "glossary" / "modules"
             / "atlas_names.json.gz").read_bytes()
        ).decode("utf-8")
    )


def merge_terms(base: list[dict], module: list[dict]) -> list[dict]:
    seen_ids = {term["id"] for term in base}
    seen_sources = {source.strip().casefold() for term in base for source in term["source"]}
    merged = list(base)
    for term in module:
        if any(source.strip().casefold() in seen_sources for source in term["source"]):
            continue
        if term["id"] in seen_ids:
            continue
        seen_ids.add(term["id"])
        merged.append(term)
    return merged


def build_prompt(text: str, glossary: dict) -> str:
    from core.prompts import build_translation_prompt

    return build_translation_prompt(text, glossary=glossary)


if __name__ == "__main__":
    raise SystemExit(main())
