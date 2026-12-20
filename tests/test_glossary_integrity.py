import json
import unittest
from pathlib import Path


PROJECT_ROOT = Path(__file__).resolve().parent.parent
GLOSSARY_PATH = PROJECT_ROOT / "glossary" / "fate.json"


class TestGlossaryIntegrity(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        with GLOSSARY_PATH.open(encoding="utf-8") as file:
            cls.glossary = json.load(file)

    def test_declared_term_count_matches_entries(self):
        self.assertEqual(
            self.glossary["metadata"]["total_terms"],
            len(self.glossary["terms"]),
        )

    def test_term_ids_are_unique(self):
        ids = [term["id"] for term in self.glossary["terms"]]
        self.assertEqual(len(ids), len(set(ids)))

    def test_each_term_has_valid_required_fields(self):
        allowed_modes = {"fixed", "preserve", "contextual"}
        for term in self.glossary["terms"]:
            with self.subTest(term=term.get("id")):
                self.assertIsInstance(term.get("id"), str)
                self.assertTrue(term["id"])
                self.assertIsInstance(term.get("category"), str)
                self.assertIn(term["category"], self.glossary["categories"])
                source = term.get("source")
                self.assertIsInstance(source, list)
                self.assertTrue(source)
                self.assertTrue(all(isinstance(item, str) and item.strip() for item in source))
                self.assertIsInstance(term.get("target"), str)
                self.assertTrue(term["target"].strip())
                self.assertIn(term.get("mode"), allowed_modes)
                self.assertIn(term.get("confidence"), {"high", "medium", "low"})

    def test_source_aliases_do_not_have_duplicate_owners(self):
        owners = {}
        for term in self.glossary["terms"]:
            for alias in term["source"]:
                owners.setdefault(alias, []).append(term["id"])
        collisions = {
            alias: ids for alias, ids in owners.items() if len(ids) > 1
        }
        self.assertEqual(collisions, {})

    def test_fate_cosmology_module_is_present_and_counted(self):
        terms = self.glossary["terms"]
        cosmology = [term for term in terms if term.get("category") == "fate_cosmology"]
        self.assertEqual(len(cosmology), 18)
        self.assertEqual(self.glossary["metadata"]["version"], "1.3.0")
        self.assertEqual(self.glossary["metadata"]["total_terms"], 120)

    def test_required_cosmology_concepts_are_not_lost(self):
        ids = {term["id"] for term in self.glossary["terms"]}
        expected = {
            "counter_force", "alaya", "gaia", "texture",
            "reverse_side_of_the_world", "age_of_gods", "age_of_man",
            "mystery", "divine_spirit", "phantasmal_species",
            "elemental", "fairy", "counter_guardian", "parallel_world",
            "quantum_time_lock", "pruning_theoretical_phenomenon",
            "imaginary_number_space", "divine_authority",
        }
        self.assertTrue(expected.issubset(ids), sorted(expected - ids))


if __name__ == "__main__":
    unittest.main(verbosity=2)
