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


class ExtendedEntriesTest(unittest.TestCase):
    def data(self):
        both = lambda na, jp: {"NA": na, "JP": jp}
        return {
            "skill": both([{"id": 1, "name": "Charisma A"}, {"id": 2, "name": "Charisma A"}],
                          [{"id": 1, "name": "カリスマ A"}, {"id": 2, "name": "カリスマ A"}]),
            "td": both([{"id": 5, "name": "Excalibur"}], [{"id": 5, "name": "約束された勝利の剣"}]),
            "buff": both([], []),
            "trait": both({"100": "Divine", "x": "ignored"}, {"100": "神性"}),
            "basic_servant": both(
                [{"id": 9, "type": "enemy", "name": "Shadow Servant"}, {"id": 1, "type": "normal", "name": "Saber"}],
                [{"id": 9, "type": "enemy", "name": "シャドウサーヴァント"}]),
            "war": both(
                [{"id": 100, "spots": [{"id": 7, "name": "Fuyuki", "quests": [{"id": 70, "name": "Fuyuki Hunt"}]}]}],
                [{"id": 100, "spots": [{"id": 7, "name": "冬木", "quests": [{"id": 70, "name": "冬木狩り"}]}]}]),
        }

    def test_extended_types_are_collected_and_deduplicated(self):
        out = atlas.build_extended_entries(self.data())
        by_type = {}
        for e in out:
            by_type.setdefault(e["type"], []).append(e)
        self.assertEqual(len(by_type["skill"]), 1)            # same name kept once
        self.assertEqual(by_type["noble_phantasm"][0]["ja"], "約束された勝利の剣")
        self.assertEqual(by_type["trait"][0]["id"], "trait-100")
        self.assertEqual(len(by_type["trait"]), 1)            # non-numeric key skipped
        self.assertEqual([e["en"] for e in by_type["enemy"]], ["Shadow Servant"])  # playable excluded
        self.assertEqual(by_type["spot"][0]["ja"], "冬木")
        self.assertEqual(by_type["quest"][0]["en"], "Fuyuki Hunt")
