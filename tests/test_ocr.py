import contextlib
import io
import os
import shutil
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from core.ocr import (
    DEFAULT_DIALOGUE_REGION,
    OcrError,
    REGION_PRESETS,
    build_translation_prompt_from_image,
    clean_ocr_text,
    crop_image,
    extract_text,
    main,
    preprocess_image,
    read_text_from_image,
    resolve_region,
)


try:
    import PIL  # noqa: F401

    HAS_PIL = True
except ImportError:  # pragma: no cover - depende del entorno
    HAS_PIL = False

try:
    import pytesseract  # noqa: F401

    HAS_PYTESSERACT = True
except ImportError:  # pragma: no cover - depende del entorno
    HAS_PYTESSERACT = False


TESSERACT_BINARY = shutil.which("tesseract")

FONT_CANDIDATES = (
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
)

FONT_PATH = next(
    (path for path in FONT_CANDIDATES if Path(path).is_file()),
    None,
)


def _tesseract_has(language):
    if not (HAS_PYTESSERACT and TESSERACT_BINARY):
        return False

    try:
        return language in pytesseract.get_languages(config="")
    except Exception:  # pragma: no cover - depende del motor
        return False


HAS_ENG = _tesseract_has("eng")


def _render_text(text, width=420, height=120, font_size=48):
    from PIL import Image, ImageDraw, ImageFont

    image = Image.new("RGB", (width, height), "white")
    draw = ImageDraw.Draw(image)

    if FONT_PATH:
        font = ImageFont.truetype(FONT_PATH, font_size)
    else:  # pragma: no cover - reserva si no hay fuente TrueType
        font = ImageFont.load_default()

    draw.text((20, 30), text, fill="black", font=font)
    return image


class TestCleanOcrText(unittest.TestCase):

    def test_joins_wrapped_lines_and_collapses_spaces(self):
        raw = "Master, use\n\n  your   Command\r\nSpell."
        self.assertEqual(
            clean_ocr_text(raw),
            "Master, use your Command Spell."
        )

    def test_drops_noise_only_lines(self):
        self.assertEqual(clean_ocr_text("~~\nMaster\n||"), "Master")

    def test_removes_invisible_characters(self):
        self.assertEqual(
            clean_ocr_text("Ma\u200bst\u200ber"),
            "Master"
        )

    def test_join_lines_false_preserves_line_breaks(self):
        result = clean_ocr_text("Linea uno\nLinea dos", join_lines=False)
        self.assertEqual(result, "Linea uno\nLinea dos")

    def test_empty_input(self):
        self.assertEqual(clean_ocr_text(""), "")
        self.assertEqual(clean_ocr_text(None), "")

    def test_japanese_lines_join_without_spaces(self):
        result = clean_ocr_text("令呪を\n使ってください。")
        self.assertEqual(result, "令呪を使ってください。")

    def test_removes_space_before_punctuation(self):
        self.assertEqual(clean_ocr_text("マスター ?"), "マスター?")
        self.assertEqual(clean_ocr_text("Hola , mundo ."), "Hola, mundo.")


class TestResolveRegion(unittest.TestCase):

    def test_none_means_no_crop(self):
        self.assertIsNone(resolve_region(None))
        self.assertIsNone(resolve_region(False))

    def test_bottom_uses_default_dialogue_region(self):
        self.assertEqual(resolve_region("bottom"), DEFAULT_DIALOGUE_REGION)

    def test_preset_names_return_measured_regions(self):
        self.assertEqual(resolve_region("dialogue"), REGION_PRESETS["dialogue"])
        self.assertEqual(resolve_region("profile"), REGION_PRESETS["profile"])
        self.assertEqual(resolve_region("skills"), REGION_PRESETS["skills"])

    def test_dialogue_preset_matches_default(self):
        self.assertEqual(REGION_PRESETS["dialogue"], DEFAULT_DIALOGUE_REGION)

    def test_tuple_is_normalized_to_floats(self):
        self.assertEqual(
            resolve_region((0, 0.68, 1, 1)), (0.0, 0.68, 1.0, 1.0)
        )

    def test_invalid_region_raises(self):
        with self.assertRaises(OcrError):
            resolve_region("no-valido")


@unittest.skipUnless(HAS_PIL, "Pillow no esta disponible")
class TestPreprocessImage(unittest.TestCase):

    def test_scales_image(self):
        from PIL import Image

        source = Image.new("L", (10, 10), 255)
        result = preprocess_image(source, scale=3)
        self.assertEqual(result.size, (30, 30))

    def test_auto_inverts_dark_background(self):
        from PIL import Image

        dark = Image.new("L", (8, 8), 20)
        result = preprocess_image(dark, scale=1, invert="auto")
        mean = sum(result.histogram()[index] * index for index in range(256)) / 64
        self.assertGreater(mean, 128)

    def test_threshold_produces_binary_image(self):
        from PIL import Image

        source = Image.new("L", (8, 8), 200)
        result = preprocess_image(
            source, scale=1, invert=False, threshold=128
        )
        self.assertEqual(result.getextrema(), (255, 255))

    def test_crop_image_extracts_region(self):
        from PIL import Image

        source = Image.new("L", (100, 100), 255)
        result = crop_image(source, (0.0, 0.5, 1.0, 1.0))
        self.assertEqual(result.size, (100, 50))

    def test_preprocess_with_bottom_crop_reduces_height(self):
        from PIL import Image

        source = Image.new("L", (100, 100), 255)
        result = preprocess_image(source, scale=1, crop="bottom")
        self.assertEqual(result.size, (100, 32))

    def test_preprocess_with_profile_crop_is_valid(self):
        from PIL import Image

        source = Image.new("L", (100, 100), 255)
        result = preprocess_image(source, scale=1, crop="profile")
        left, top, right, bottom = REGION_PRESETS["profile"]
        self.assertEqual(
            result.size,
            (int((right - left) * 100), int((bottom - top) * 100)),
        )

    def test_missing_file_raises_ocr_error(self):
        with self.assertRaises(OcrError):
            preprocess_image("/ruta/que/no/existe.png")


@unittest.skipUnless(
    HAS_PIL and HAS_ENG, "Pillow o el idioma 'eng' no estan disponibles"
)
class TestReadTextFromImage(unittest.TestCase):

    def test_reads_rendered_english_text(self):
        image = _render_text(
            "Master use your Command Spell", width=800, font_size=40
        )
        text = read_text_from_image(image, lang="eng", scale=2)
        self.assertIn("Master", text)
        self.assertIn("Command Spell", text)


@unittest.skipUnless(HAS_PIL, "Pillow no esta disponible")
class TestBuildPromptFromImage(unittest.TestCase):

    def test_builds_prompt_from_rendered_image(self):
        image = _render_text("Master, use your Command Spell.")
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "captura.png"
            image.save(path)

            with mock.patch(
                "core.ocr.read_text_from_image",
                return_value="Master, use your Command Spell.",
            ):
                text, prompt = build_translation_prompt_from_image(str(path))

        self.assertIn("Master", text)
        self.assertIn("Command Spell", prompt)

    def test_empty_ocr_result_raises(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "captura.png"
            from PIL import Image

            Image.new("RGB", (10, 10), "white").save(path)

            with mock.patch(
                "core.ocr.read_text_from_image", return_value="   "
            ):
                with self.assertRaises(OcrError):
                    build_translation_prompt_from_image(str(path))


class TestCli(unittest.TestCase):

    def test_invalid_crop_returns_error(self):
        buffer = io.StringIO()
        with contextlib.redirect_stderr(buffer):
            code = main(["captura.png", "--crop", "izq,arriba"])
        self.assertEqual(code, 2)
        self.assertIn("crop", buffer.getvalue().lower())

    @unittest.skipUnless(HAS_PIL, "Pillow no esta disponible")
    def test_prompt_flag_prints_prompt(self):
        from PIL import Image

        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "captura.png"
            Image.new("RGB", (10, 10), "white").save(path)

            buffer = io.StringIO()
            with mock.patch(
                "core.ocr.read_text_from_image",
                return_value="Master.",
            ):
                with contextlib.redirect_stdout(buffer):
                    code = main([str(path), "--prompt"])

        self.assertEqual(code, 0)
        self.assertIn("PROMPT", buffer.getvalue())


if __name__ == "__main__":
    unittest.main(verbosity=2)
