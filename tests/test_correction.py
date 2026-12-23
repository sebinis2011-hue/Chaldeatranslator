import json
import unittest
from pathlib import Path

from core.prompts import build_ocr_correction_prompt
from core.validator import sanitize_correction, validate_correction


PROJECT_ROOT = Path(__file__).resolve().parent.parent

with (PROJECT_ROOT / "glossary" / "fate.json").open(encoding="utf-8") as file:
    GLOSSARY = json.load(file)


class StubCorrector:
    """Corrector falso que imita la salida del LLM local.

    Sustituye al modelo real para probar el flujo OCR roto -> texto limpio
    sin depender de llama.cpp ni de pesos GGUF.
    """

    def __init__(self, fixes):
        self.fixes = fixes
        self.calls = []

    def correct(self, prompt):
        self.calls.append(prompt)
        for broken, fixed in self.fixes.items():
            if broken in prompt:
                return fixed
        return ""


def correct_text(text, corrector, glossary=None):
    """Pipeline minimo: prompt -> corrector -> barrera de seguridad."""
    prompt = build_ocr_correction_prompt(text, glossary=glossary)
    proposal = corrector.correct(prompt)
    return sanitize_correction(text, proposal)


class TestCorrectionPrompt(unittest.TestCase):

    def test_prompt_forbids_translation_and_invention(self):
        prompt = build_ocr_correction_prompt("Command Spel1 activated.")
        self.assertIn("No traduzcas", prompt)
        self.assertIn("No inventes", prompt)
        self.assertIn("TEXTO CORREGIDO", prompt)

    def test_prompt_includes_relevant_glossary_terms(self):
        prompt = build_ocr_correction_prompt(
            "Master, use your Command Spell.",
            glossary=GLOSSARY
        )
        self.assertIn("Master", prompt)
        self.assertIn("Command Spell", prompt)
        self.assertNotIn("Noble Phantasm", prompt)

    def test_prompt_rejects_empty_text(self):
        with self.assertRaises(ValueError):
            build_ocr_correction_prompt("   ")


class TestCorrectionFlow(unittest.TestCase):

    def test_ocr_broken_english_is_cleaned(self):
        corrector = StubCorrector({
            "Iaskyou!AreyoumyMaster?":
                "I ask you! Are you my Master?"
        })
        result = correct_text(
            "Iaskyou!AreyoumyMaster?",
            corrector
        )
        self.assertEqual(result, "I ask you! Are you my Master?")
        self.assertEqual(len(corrector.calls), 1)

    def test_already_correct_text_is_kept(self):
        corrector = StubCorrector({"令呪を使う": "令呪を使う"})
        result = correct_text("令呪を使う", corrector)
        self.assertEqual(result, "令呪を使う")


class TestCorrectionGuard(unittest.TestCase):

    def test_empty_correction_falls_back_to_original(self):
        result = correct_text(
            "Iaskyou!AreyoumyMaster?",
            StubCorrector({})
        )
        self.assertEqual(result, "Iaskyou!AreyoumyMaster?")

    def test_hallucination_dropping_cjk_is_rejected(self):
        # El corrector "traduce" en vez de corregir -> se descarta.
        original = "オルガマリー所長"
        corrected = "Olga Marie is the director"
        report = validate_correction(original, corrected)
        self.assertFalse(report["valid"])
        self.assertEqual(sanitize_correction(original, corrected), original)

    def test_length_blowup_is_rejected(self):
        original = "Iaskyou"
        corrected = "I ask you, do you truly wish to become my Master?"
        report = validate_correction(original, corrected)
        self.assertTrue(report["warnings"])
        self.assertEqual(sanitize_correction(original, corrected), original)

    def test_safe_correction_is_accepted(self):
        original = "Command Spel1"
        corrected = "Command Spell"
        report = validate_correction(original, corrected)
        self.assertTrue(report["valid"])
        self.assertEqual(report["warnings"], [])
        self.assertEqual(sanitize_correction(original, corrected), corrected)

    def test_line_loss_is_flagged(self):
        original = "Primera linea.\nSegunda linea."
        corrected = "Primera linea."
        report = validate_correction(original, corrected)
        self.assertTrue(report["warnings"])

    def test_empty_original_is_invalid(self):
        report = validate_correction("", "algo")
        self.assertFalse(report["valid"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
