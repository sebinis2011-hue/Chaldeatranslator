"""Integridad del glosario canon y de los módulos (incluye Atlas Academy).

Comprueba que fate.json y cada módulo de glossary/modules sean JSON válidos
con el esquema que consumen la API y la app Android, y que la fusión que hace
api.main.load_fate_glossary no duplique ids ni fuentes.
"""

import json
import unittest
from pathlib import Path

from api.main import load_fate_glossary

PROJECT_ROOT = Path(__file__).resolve().parent.parent
GLOSSARY_DIR = PROJECT_ROOT / "glossary"
MODULES_DIR = GLOSSARY_DIR / "modules"

VALID_MODES = {"fixed", "preserve", "contextual"}


class TestGlossaryIntegrity(unittest.TestCase):

    def load(self, path: Path) -> dict:
        return json.loads(path.read_text(encoding="utf-8"))

    def test_canonical_glossary_is_valid(self):
        document = self.load(GLOSSARY_DIR / "fate.json")
        self.assertIn("terms", document)
        self.assertTrue(len(document["terms"]) >= 100)
        for term in document["terms"]:
            self.assertTrue(term.get("id"), "cada término necesita id")
            self.assertTrue(term.get("source"), "cada término necesita fuente")
            self.assertTrue(term.get("target"), "cada término necesita destino")
            self.assertIn(term.get("mode"), VALID_MODES)

    def test_atlas_modules_exist_and_are_valid(self):
        servant = MODULES_DIR / "atlas_servant.json"
        equip = MODULES_DIR / "atlas_equip.json"
        self.assertTrue(servant.is_file(), "falta atlas_servant.json")
        self.check_module(servant, minimum=200)
        # atlas_equip.json lo genera scripts/generate_atlas_glossary.py (y el
        # workflow de CI). Si todavía no se ha generado, no es un fallo.
        if equip.is_file():
            self.check_module(equip, minimum=1000)

    def check_module(self, module_path: Path, minimum: int) -> None:
        module = self.load(module_path)
        terms = module.get("terms", [])
        self.assertTrue(
            len(terms) >= minimum,
            f"{module_path.name} debería aportar al menos {minimum} términos",
        )
        for term in terms:
            self.assertTrue(term.get("id"))
            self.assertTrue(term.get("source"))
            self.assertTrue(term.get("target"))
            self.assertEqual(term.get("mode"), "fixed")
            # El lado japonés debe contener kana/kanji; los destinos siguen
            # la convención es-419 (canon inglés) y no pueden vaciarse.
            source = term["source"][0]
            self.assertTrue(
                any("\u3040" <= ch <= "\u30ff" or "\u3400" <= ch <= "\u9fff" for ch in source),
                f"fuente sin japonés: {source!r}",
            )
            self.assertNotEqual(source, term["target"])

    def test_module_ids_and_sources_are_unique(self):
        for module_path in MODULES_DIR.glob("atlas_*.json"):
            module = self.load(module_path)
            ids = [term["id"] for term in module["terms"]]
            sources = [term["source"][0] for term in module["terms"]]
            self.assertEqual(len(ids), len(set(ids)), f"ids duplicados en {module_path.name}")
            self.assertEqual(
                len(sources), len(set(sources)), f"fuentes duplicadas en {module_path.name}"
            )

    def test_merged_glossary_keeps_canonical_priority(self):
        merged = load_fate_glossary()
        canonical = self.load(GLOSSARY_DIR / "fate.json")
        self.assertGreater(
            len(merged["terms"]), len(canonical["terms"]),
            "la fusión debe añadir los términos de Atlas Academy",
        )
        canonical_ids = {term["id"] for term in canonical["terms"]}
        canonical_sources = {
            source.strip().lower()
            for term in canonical["terms"]
            for source in term["source"]
        }
        new_terms = [term for term in merged["terms"] if term["id"] not in canonical_ids]
        for term in new_terms:
            self.assertFalse(
                any(source.strip().lower() in canonical_sources for source in term["source"]),
                f"término duplicado contra el canon: {term['id']}",
            )
        # Sin duplicados de id en el resultado fusionado.
        merged_ids = [term["id"] for term in merged["terms"]]
        self.assertEqual(len(merged_ids), len(set(merged_ids)))


if __name__ == "__main__":
    unittest.main()
