import json
import unittest
from pathlib import Path

from api.main import load_fate_glossary


PROJECT_ROOT = Path(__file__).resolve().parent.parent


class TestGlossaryIntegrity(unittest.TestCase):
    def test_canonical_glossary_has_unique_ids_and_sources(self):
        document = json.loads(
            (PROJECT_ROOT / "glossary" / "fate.json").read_text(encoding="utf-8")
        )
        ids = [term["id"] for term in document["terms"]]
        self.assertEqual(len(ids), len(set(ids)))
        sources = [
            source.strip().casefold()
            for term in document["terms"]
            for source in term["source"]
        ]
        self.assertEqual(len(sources), len(set(sources)))

    def test_bundled_asset_matches_canonical_glossary(self):
        canonical = json.loads(
            (PROJECT_ROOT / "glossary" / "fate.json").read_text(encoding="utf-8")
        )
        bundled = json.loads(
            (PROJECT_ROOT / "app" / "src" / "main" / "assets" / "glossary" / "fate.json")
            .read_text(encoding="utf-8")
        )
        self.assertEqual(canonical, bundled)

    def test_atlas_module_is_merged_without_duplicating_canon(self):
        merged = load_fate_glossary()
        canonical = json.loads(
            (PROJECT_ROOT / "glossary" / "fate.json").read_text(encoding="utf-8")
        )
        self.assertGreater(len(merged["terms"]), len(canonical["terms"]))
        ids = [term["id"] for term in merged["terms"]]
        self.assertEqual(len(ids), len(set(ids)))
        sources = [
            source.strip().casefold()
            for term in merged["terms"]
            for source in term["source"]
        ]
        self.assertEqual(len(sources), len(set(sources)))

    def test_atlas_module_contains_japanese_and_english_names(self):
        import gzip

        module = json.loads(
            gzip.decompress(
                (PROJECT_ROOT / "app" / "src" / "main" / "assets" / "glossary"
                 / "modules" / "atlas_names.json.gz").read_bytes()
            ).decode("utf-8")
        )
        self.assertGreater(len(module["terms"]), 1000)
        altria = next(
            term for term in module["terms"] if term["target"] == "Altria Pendragon"
        )
        self.assertIn("アルトリア・ペンドラゴン", altria["source"])
        self.assertIn("Altria Pendragon", altria["source"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
