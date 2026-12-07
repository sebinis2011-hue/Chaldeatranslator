import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from core.model_registry import (
    DEFAULT_MODEL_ID,
    MODELS,
    UnknownModelError,
    get_model,
    list_models,
    resolve_model_path,
)


class TestModelRegistry(unittest.TestCase):
    def test_only_one_translation_model_is_registered(self):
        self.assertEqual(list(MODELS), [DEFAULT_MODEL_ID])
        self.assertEqual(len(list_models()), 1)

    def test_default_model_is_index_translate_2b_q4_k_m(self):
        model = get_model()
        self.assertEqual(model.name, "Index Translate 2B")
        self.assertEqual(model.filename, "Index-Translate-2B.Q4_K_M.gguf")
        self.assertEqual(model.quantization, "Q4_K_M")

    def test_default_path_is_under_termux_home_models(self):
        with TemporaryDirectory() as home:
            path = resolve_model_path(home=home)
        self.assertEqual(
            path,
            Path(home) / "models" / "Index-Translate-2B.Q4_K_M.gguf",
        )

    def test_custom_path_override_is_respected(self):
        path = resolve_model_path(path_override="~/custom/fgo.gguf")
        self.assertEqual(path, Path("~/custom/fgo.gguf").expanduser())

    def test_unknown_model_is_rejected(self):
        with self.assertRaises(UnknownModelError):
            get_model("qwen")

    def test_empty_or_unknown_model_does_not_silently_fallback(self):
        with self.assertRaises(UnknownModelError):
            resolve_model_path("qwen")


if __name__ == "__main__":
    unittest.main(verbosity=2)
