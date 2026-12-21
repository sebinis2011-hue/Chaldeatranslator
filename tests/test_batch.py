import unittest

from core.batch import (
    BatchFormatError,
    format_batch_source,
    parse_batch_translations,
)
from core.prompts import build_batch_translation_prompt


def _marked(pairs):
    """Build a model-style output from [(index, text), ...]."""
    return "\n\n".join(
        f"[[OCR_{index:03d}]] {text}" for index, text in pairs
    )


class TestFormatBatchSource(unittest.TestCase):

    def test_formats_consecutive_blocks(self):
        source = format_batch_source(
            [(1, "こんにちは"), (2, "マスター"), (3, "令呪")]
        )
        self.assertEqual(
            source,
            "[[OCR_001]]\nこんにちは\n\n[[OCR_002]]\nマスター\n\n[[OCR_003]]\n令呪",
        )

    def test_rejects_empty_block_list(self):
        with self.assertRaises(BatchFormatError):
            format_batch_source([])

    def test_rejects_non_consecutive_indices(self):
        with self.assertRaises(BatchFormatError):
            format_batch_source([(1, "a"), (3, "b")])

    def test_rejects_empty_block_text(self):
        with self.assertRaises(BatchFormatError):
            format_batch_source([(1, "a"), (2, "  ")])


class TestParseBatchTranslations(unittest.TestCase):

    def test_parses_complete_output(self):
        output = _marked([(1, "Hola"), (2, "Maestro"), (3, "Command Spell")])
        result = parse_batch_translations(output, 3)
        self.assertTrue(result["complete"])
        self.assertEqual(result["issues"], [])
        self.assertEqual(
            result["translations"],
            {1: "Hola", 2: "Maestro", 3: "Command Spell"},
        )

    def test_strips_separators_after_marker(self):
        output = "[[OCR_001]]: Hola\n[[OCR_002]] - Maestro\n[[OCR_003]]* Chao"
        result = parse_batch_translations(output, 3)
        self.assertTrue(result["complete"])
        self.assertEqual(
            result["translations"],
            {1: "Hola", 2: "Maestro", 3: "Chao"},
        )

    def test_reports_missing_marker_without_fabricating(self):
        output = _marked([(1, "Hola"), (3, "Chao")])
        result = parse_batch_translations(output, 3)
        self.assertFalse(result["complete"])
        self.assertEqual(result["translations"], {1: "Hola", 3: "Chao"})
        self.assertTrue(
            any("Falta el bloque [[OCR_002]]" in issue for issue in result["issues"])
        )

    def test_reports_duplicated_marker_keeping_first(self):
        output = (
            "[[OCR_001]] Primera\n[[OCR_002]] Buena\n"
            "[[OCR_001]] Duplicada\n[[OCR_003]] Final"
        )
        result = parse_batch_translations(output, 3)
        self.assertFalse(result["complete"])
        self.assertEqual(result["translations"][1], "Primera")
        self.assertTrue(
            any("duplicado" in issue for issue in result["issues"])
        )

    def test_reports_empty_block(self):
        output = "[[OCR_001]] Hola\n[[OCR_002]]\n\n[[OCR_003]] Chao"
        result = parse_batch_translations(output, 3)
        self.assertFalse(result["complete"])
        self.assertNotIn(2, result["translations"])
        self.assertTrue(
            any("vacío" in issue for issue in result["issues"])
        )

    def test_handles_degraded_single_bracket_markers(self):
        output = "[OCR_001] Hola\n[OCR_002] Maestro\n[OCR_003] Chao"
        result = parse_batch_translations(output, 3)
        self.assertTrue(result["complete"])
        self.assertEqual(result["translations"][2], "Maestro")
        self.assertTrue(result["issues"])

    def test_ignores_out_of_range_marker(self):
        output = "[[OCR_001]] Hola\n[[OCR_002]] Maestro\n[[OCR_009]] Extra"
        result = parse_batch_translations(output, 2)
        self.assertTrue(result["complete"])
        self.assertNotIn(3, result["translations"])
        self.assertTrue(
            any("fuera de rango" in issue for issue in result["issues"])
        )

    def test_empty_output_is_incomplete(self):
        result = parse_batch_translations("", 2)
        self.assertFalse(result["complete"])
        self.assertEqual(result["translations"], {})
        self.assertTrue(result["issues"])

    def test_output_without_markers_is_incomplete(self):
        result = parse_batch_translations("Solo una traduccion suelta", 2)
        self.assertFalse(result["complete"])
        self.assertEqual(result["translations"], {})

    def test_truncated_output_is_incomplete(self):
        output = _marked([(1, "Hola"), (2, "Maestro")])[:20]
        result = parse_batch_translations(output, 2)
        self.assertFalse(result["complete"])

    def test_rejects_non_positive_block_count(self):
        with self.assertRaises(BatchFormatError):
            parse_batch_translations("x", 0)


class TestBatchPrompt(unittest.TestCase):

    GLOSSARY = {
        "metadata": {"name": "test"},
        "rules": {},
        "terms": [
            {
                "id": "command_spell",
                "mode": "fixed",
                "source": ["Command Spell", "令呪"],
                "target": "Command Spell",
            }
        ],
    }

    def test_prompt_contains_all_markers_in_order(self):
        prompt, _ = build_batch_translation_prompt(
            [(1, "Hello"), (2, "令呪を使ってください。")],
        )
        self.assertIn("[[OCR_001]]\nHello", prompt)
        self.assertIn("[[OCR_002]]\n令呪を使ってください。", prompt)
        self.assertIn("[Constraints]", prompt)
        self.assertIn("[Hard Constraint]", prompt)

    def test_prompt_includes_block_integrity_constraint(self):
        prompt, _ = build_batch_translation_prompt([(1, "Hello")])
        self.assertIn("never merge, split, reorder, or omit blocks", prompt)

    def test_glossary_covers_union_of_blocks(self):
        prompt, _ = build_batch_translation_prompt(
            [(1, "Hello"), (2, "Use your Command Spell.")],
            glossary=self.GLOSSARY,
        )
        self.assertIn("Command Spell -> Command Spell", prompt)
        self.assertIn("令呪 -> Command Spell", prompt)

    def test_glossary_ignores_terms_absent_from_every_block(self):
        glossary = {
            "metadata": {"name": "test"},
            "rules": {},
            "terms": [
                {
                    "id": "noble_phantasm",
                    "mode": "fixed",
                    "source": ["Noble Phantasm"],
                    "target": "Noble Phantasm",
                }
            ],
        }
        prompt, _ = build_batch_translation_prompt(
            [(1, "Hello"), (2, "Goodbye")],
            glossary=glossary,
        )
        self.assertNotIn("Noble Phantasm", prompt)

    def test_single_block_prompt_is_valid(self):
        prompt, _ = build_batch_translation_prompt([(1, "Wait!")])
        self.assertIn("[[OCR_001]]", prompt)


if __name__ == "__main__":
    unittest.main(verbosity=2)
