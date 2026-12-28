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


class AtlasLocalizedEventTest(unittest.TestCase):
    def test_japanese_and_english_event_names_keep_their_language_fields(self):
        entry = atlas.make_localized_entry(
            "event",
            "jp-80000",
            {"id": 80000, "name": "Nero Fest", "originalName": "ネロ祭"},
        )
        self.assertEqual("Nero Fest", entry["en"])
        self.assertEqual("ネロ祭", entry["ja"])

    def test_unlocalized_jp_event_fallback_never_fills_the_english_field(self):
        entry = atlas.make_localized_entry(
            "event", "jp-80001", None, fallback_ja="月の女神はお団子の夢を見るか？"
        )
        self.assertNotIn("en", entry)
        self.assertEqual("月の女神はお団子の夢を見るか？", entry["ja"])

    def test_notice_like_jp_event_strings_are_filtered(self):
        self.assertEqual("", atlas.usable_name("期間限定で攻撃威力アップ！"))
        self.assertEqual(
            "",
            atlas.usable_name("期間限定でフレンドポイント召喚の「無料10回召喚」の回数を3回に増加！"),
        )


class AtlasAbilityNameTest(unittest.TestCase):
    def test_extracts_only_skill_and_noble_phantasm_display_names(self):
        servants = [
            {
                "id": 800100,
                "type": "heroine",
                "skills": [{
                    "id": 10,
                    "name": "Faithful Promise",
                    "originalName": "忠誠の誓い",
                    "detail": "DO NOT COPY THIS DESCRIPTION",
                    "functions": [{"buffs": [{"name": "DO NOT COPY BUFF"}]}],
                }],
                "classPassive": [{
                    "id": 11,
                    "name": "Magic Resistance",
                    "originalName": "対魔力",
                }],
                "extraPassive": [{
                    "id": 12,
                    "name": "Bond Bonus",
                    "originalName": "絆ボーナス",
                }],
                "appendPassive": [{
                    "skill": {
                        "id": 13,
                        "name": "Append Skill",
                        "originalName": "追加スキル",
                        "detail": "DO NOT COPY",
                    }
                }],
                "noblePhantasms": [{
                    "id": 20,
                    "name": "Lord Chaldeas",
                    "originalName": "いまは遙か理想の城",
                    "detail": "DO NOT COPY NP DESCRIPTION",
                    "functions": [],
                }],
                "profile": {"comments": [{"comment": "DO NOT COPY STORY"}]},
            },
            {
                "id": 999,
                "type": "enemy",
                "skills": [{"id": 99, "name": "Enemy Skill", "originalName": "敵スキル"}],
                "noblePhantasms": [{"id": 98, "name": "Enemy NP", "originalName": "敵宝具"}],
            },
        ]

        entries = atlas.collect_ability_entries(servants)
        by_id = {entry["id"]: entry for entry in entries}

        self.assertEqual(4, sum(entry["type"] == "skill" for entry in entries))
        self.assertEqual(1, sum(entry["type"] == "noble_phantasm" for entry in entries))
        self.assertEqual("Faithful Promise", by_id["skill-10"]["en"])
        self.assertEqual("忠誠の誓い", by_id["skill-10"]["ja"])
        self.assertEqual("Lord Chaldeas", by_id["np-20"]["en"])
        self.assertNotIn("skill-99", by_id)
        self.assertNotIn("np-98", by_id)

        for entry in entries:
            self.assertLessEqual(set(entry), {"id", "type", "en", "ja"})
            self.assertNotIn("detail", entry)
            self.assertNotIn("functions", entry)
            self.assertNotIn("profile", entry)

    def test_deduplicates_reused_skill_ids_across_servant_variants(self):
        servants = [
            {
                "type": "normal",
                "skills": [{"id": 300, "name": "Shared Skill", "originalName": "共有スキル"}],
            },
            {
                "type": "normal",
                "skills": [{"id": 300, "name": "Shared Skill", "originalName": "共有スキル"}],
            },
        ]

        entries = atlas.collect_ability_entries(servants)
        self.assertEqual(1, len(entries))
        self.assertEqual("skill-300", entries[0]["id"])


if __name__ == "__main__":
    unittest.main()
