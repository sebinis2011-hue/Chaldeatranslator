import importlib.util
import json
import pathlib
import tempfile
import unittest

_SCRIPT = pathlib.Path(__file__).resolve().parent.parent / "scripts" / "build_atlas_glossary.py"
_spec = importlib.util.spec_from_file_location("build_atlas_glossary", _SCRIPT)
atlas = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(atlas)


class AtlasGlossaryScriptTest(unittest.TestCase):
    def test_usable_name_cleans_whitespace_and_drops_notices(self):
        self.assertEqual(atlas.usable_name("  Mash   Kyrielight "), "Mash Kyrielight")
        self.assertEqual(atlas.usable_name("イベント開催中！"), "")
        self.assertEqual(atlas.usable_name("x" * (atlas.MAX_NAME_LEN + 1)), "")

    def test_split_long_name_separates_title_and_subtitle(self):
        title, subtitle = atlas.split_long_name("1/Singularity F\nFlame Contaminated City: Fuyuki")
        self.assertEqual(title, "Singularity F")
        self.assertEqual(subtitle, "Flame Contaminated City: Fuyuki")

    def test_chapter_entry_carries_arc_part_and_aliases(self):
        entry = atlas.make_entry(
            "chapter", 100,
            {"name": "Singularity F"},
            {"name": "特異点F"},
            part="1.0",
            alt=["Flame Contaminated City: Fuyuki"],
        )
        self.assertEqual(entry["id"], "war-100")
        self.assertEqual(entry["part"], "1.0")
        self.assertEqual(entry["alt"], ["Flame Contaminated City: Fuyuki"])

    def test_generated_date_only_moves_when_entries_change(self):
        entries = [{"id": "svt-1", "type": "servant", "en": "Mash"}]
        with tempfile.TemporaryDirectory() as folder:
            path = pathlib.Path(folder) / "module.json"
            path.write_text(json.dumps({"module": {"generated": "2026-01-01"}, "entries": entries}))
            self.assertEqual(atlas.stable_generated_date(path, entries), "2026-01-01")
            changed = entries + [{"id": "svt-2", "type": "servant", "en": "Emiya"}]
            self.assertNotEqual(atlas.stable_generated_date(path, changed), "2026-01-01")


if __name__ == "__main__":
    unittest.main()
