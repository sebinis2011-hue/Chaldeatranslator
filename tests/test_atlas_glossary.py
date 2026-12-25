"""Offline tests for the war/chapter classification of scripts/build_atlas_glossary.py."""
import importlib.util
import pathlib
import unittest

_SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "scripts" / "build_atlas_glossary.py"
_spec = importlib.util.spec_from_file_location("build_atlas_glossary", _SCRIPT)
atlas = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(atlas)


def war(war_id, flags, name="Chapter"):
    return {"id": war_id, "flags": flags, "name": name, "longName": name}


class WarChapterPartTest(unittest.TestCase):
    def test_main_chapters_map_to_arcs_by_hundreds(self):
        self.assertEqual(atlas.war_chapter_part(war(100, ["mainScenario"])), "1.0")
        self.assertEqual(atlas.war_chapter_part(war(204, ["mainScenario"])), "1.5")
        self.assertEqual(atlas.war_chapter_part(war(311, ["mainScenario"])), "2.0")

    def test_area_board_shortcuts_use_id_divided_by_100(self):
        for war_id in (40201, 40301, 40401, 40501, 40601, 40701):
            self.assertEqual(
                atlas.war_chapter_part(war(war_id, ["areaBoardShortcut"])), "oc", war_id
            )

    def test_japan_only_and_aftertime_chapters_are_found(self):
        self.assertEqual(atlas.war_chapter_part(war(406, ["mainScenario"])), "oc")
        self.assertEqual(atlas.war_chapter_part(war(407, ["mainScenario"])), "oc")
        self.assertEqual(atlas.war_chapter_part(war(500, ["mainScenario"])), "oc")
        self.assertEqual(atlas.war_chapter_part(war(501, ["mainScenario"])), "oc")

    def test_notice_board_and_placeholder_names_are_ignored(self):
        self.assertIsNone(atlas.war_chapter_part(war(40401, ["areaBoardShortcut", "noticeBoard"])))
        self.assertIsNone(atlas.war_chapter_part(war(40401, ["areaBoardShortcut"], name="-")))

    def test_non_story_wars_are_ignored(self):
        self.assertIsNone(atlas.war_chapter_part(war(9001, ["mainScenario"])))
        self.assertIsNone(atlas.war_chapter_part(war(8000, [])))


if __name__ == "__main__":
    unittest.main()
