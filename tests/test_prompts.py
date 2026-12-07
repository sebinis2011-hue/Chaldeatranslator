import json
import unittest
from pathlib import Path

from core.prompts import (
    build_glossary_rules,
    build_translation_prompt,
    select_relevant_terms,
)


PROJECT_ROOT = Path(__file__).resolve().parent.parent

with (PROJECT_ROOT / "glossary" / "fate.json").open(encoding="utf-8") as file:
    GLOSSARY = json.load(file)


class TestPromptGlossarySelection(unittest.TestCase):

    def test_selects_only_terms_present_in_english_text(self):
        selected = select_relevant_terms(
            GLOSSARY,
            "Master, use your Command Spell."
        )
        self.assertEqual(
            {term["id"] for term in selected},
            {"master", "command_spell"}
        )

    def test_selects_japanese_terms(self):
        selected = select_relevant_terms(
            GLOSSARY,
            "令呪を使ってください。"
        )
        self.assertEqual(
            {term["id"] for term in selected},
            {"command_spell"}
        )

    def test_excludes_irrelevant_terms(self):
        selected = select_relevant_terms(
            GLOSSARY,
            "Master, use your Command Spell."
        )
        selected_ids = {term["id"] for term in selected}

        self.assertNotIn("noble_phantasm", selected_ids)
        self.assertNotIn("saint_graph", selected_ids)
        self.assertNotIn("magecraft", selected_ids)

    def test_returns_empty_when_no_terms_match(self):
        selected = select_relevant_terms(
            GLOSSARY,
            "The weather is beautiful today."
        )
        self.assertEqual(selected, [])

    def test_omitting_source_text_preserves_legacy_behavior(self):
        selected = select_relevant_terms(GLOSSARY)
        self.assertEqual(len(selected), len(GLOSSARY["terms"]))

    def test_glossary_rules_use_only_relevant_terms(self):
        rules = build_glossary_rules(
            GLOSSARY,
            "Master, use your Command Spell."
        )
        combined = "\n".join(rules)

        self.assertIn("Master -> Master", combined)
        self.assertIn("Command Spell -> Command Spell", combined)
        self.assertNotIn("Noble Phantasm", combined)
        self.assertNotIn("Saint Graph", combined)
        self.assertNotIn("Magecraft", combined)

    def test_prompt_uses_official_insttrans_constraint_sections(self):
        prompt = build_translation_prompt(
            "Master, use your Command Spell.",
            glossary=GLOSSARY,
        )

        self.assertIn("[Source]\nMaster, use your Command Spell.", prompt)
        self.assertIn("[Constraints]", prompt)
        self.assertIn("[Hard Constraint]", prompt)
        self.assertIn("[Note]", prompt)
        self.assertTrue(
            prompt.endswith("Output only the translation without any explanation.")
        )

    def test_fixed_glossary_terms_are_hard_constraints(self):
        prompt = build_translation_prompt(
            "Master, use your Command Spell.",
            glossary=GLOSSARY,
        )

        self.assertIn(
            "[Hard Constraint] Terminology mapping: Master -> Master.",
            prompt,
        )
        self.assertIn(
            "Terminology mapping: Command Spell -> Command Spell.",
            prompt,
        )
        self.assertIn(
            "Terminology mapping: 令呪 -> Command Spell.",
            prompt,
        )
        self.assertNotIn("Noble Phantasm", prompt)

    def test_contextual_terms_are_soft_notes(self):
        prompt = build_translation_prompt(
            "The Magecraft is different from True Magic.",
            glossary=GLOSSARY,
        )

        self.assertIn("[Note] Context-sensitive term", prompt)
        self.assertIn("Magecraft", prompt)
        self.assertNotIn(
            "[Hard Constraint] Terminology mapping: 魔術, Magecraft",
            prompt,
        )

    def test_character_and_context_are_soft_notes(self):
        prompt = build_translation_prompt(
            "I knew you would return.",
            context="The speaker met the Master during the previous chapter.",
            character="Mash",
        )

        self.assertIn("[Note] Main speaker/character: Mash.", prompt)
        self.assertIn("Narrative reference context", prompt)
        self.assertIn("previous chapter", prompt)

    def test_profile_changes_with_content_type(self):
        dialogue = build_translation_prompt("Wait!", content_type="dialogue")
        narration = build_translation_prompt("The sky darkened.", content_type="narration")
        ability = build_translation_prompt("Deals damage.", content_type="ability")

        self.assertIn("video-game dialogue", dialogue)
        self.assertIn("literary video-game narration", narration)
        self.assertIn("fantasy-game ability description", ability)

    def test_rejects_empty_text_and_unknown_profile(self):
        with self.assertRaises(ValueError):
            build_translation_prompt("  ")
        with self.assertRaises(ValueError):
            build_translation_prompt("Hello", content_type="poem")


if __name__ == "__main__":
    unittest.main(verbosity=2)
