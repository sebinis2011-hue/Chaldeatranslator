import os
import unittest
from unittest.mock import patch

from fastapi.testclient import TestClient

from api.main import app, get_engine


class FakeEngine:
    is_configured = True
    translation = "Hola, Master. Usa tu Command Spell."

    def __init__(self, correction=None):
        self.correction = correction
        self.prompts = []

    def translate(self, prompt, max_tokens=512):
        self.prompt = prompt
        self.max_tokens = max_tokens
        self.prompts.append(prompt)
        # El corrector OCR usa un prompt propio; el resto son traducciones.
        if self.correction is not None and prompt.startswith(
            "INSTRUCCIONES DE CORRECCION OCR"
        ):
            return self.correction
        return self.translation


class TestTranslationAPI(unittest.TestCase):
    def setUp(self):
        self.engine = FakeEngine()
        app.dependency_overrides[get_engine] = lambda: self.engine
        self.client = TestClient(app)
        self.key_patch = patch.dict(os.environ, {"CHALDEA_API_KEY": "test-secret"})
        self.key_patch.start()

    def tearDown(self):
        self.key_patch.stop()
        app.dependency_overrides.clear()

    def test_health_does_not_require_authentication(self):
        response = self.client.get("/health")
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["status"], "ok")

    def test_translation_requires_api_key(self):
        response = self.client.post(
            "/v1/translate",
            json={"text": "Hello, Master."},
        )
        self.assertEqual(response.status_code, 401)

    def test_translation_uses_glossary_and_returns_validation(self):
        response = self.client.post(
            "/v1/translate",
            headers={"X-API-Key": "test-secret"},
            json={
                "text": "Master, use your Command Spell.",
                "content_type": "dialogue",
            },
        )
        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertEqual(body["translation"], "Hola, Master. Usa tu Command Spell.")
        self.assertTrue(body["valid"])
        self.assertIn("Command Spell", self.engine.prompt)
        self.assertEqual(body["glossary"], "Chaldea Translator - Fate Glossary")

    def test_ocr_batch_translation_preserves_ids_and_bounds(self):
        response = self.client.post(
            "/v1/translate/ocr",
            headers={"X-API-Key": "test-secret"},
            json={
                "image_width": 1080,
                "image_height": 2400,
                "engine_id": "pp-ocrv6-small-ja",
                "content_type": "dialogue",
                "context": "Fate/Grand Order",
                "regions": [
                    {
                        "id": "dialogue-0",
                        "text": "こんにちは、マスター。",
                        "bounds": {"left": 20, "top": 1800, "right": 420, "bottom": 1880},
                        "confidence": 0.97,
                    }
                ],
            },
        )
        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertEqual(body["engine_id"], "pp-ocrv6-small-ja")
        self.assertEqual(body["image_width"], 1080)
        self.assertEqual(len(body["regions"]), 1)
        region = body["regions"][0]
        self.assertEqual(region["id"], "dialogue-0")
        self.assertEqual(region["original_text"], "こんにちは、マスター。")
        # La correccion propuesta no respeta el original (pierde los kanjis),
        # asi que la barrera de seguridad conserva el texto OCR tal cual.
        self.assertEqual(region["corrected_text"], "こんにちは、マスター。")
        self.assertEqual(region["translation"], "Hola, Master. Usa tu Command Spell.")
        self.assertEqual(region["bounds"]["left"], 20)
        self.assertTrue(region["valid"])

    def test_ocr_correction_replaces_artifact_when_safe(self):
        self.engine = FakeEngine(correction="こんにちは、マスター。")
        app.dependency_overrides[get_engine] = lambda: self.engine
        response = self.client.post(
            "/v1/translate/ocr",
            headers={"X-API-Key": "test-secret"},
            json={
                "image_width": 1080,
                "image_height": 2400,
                "engine_id": "pp-ocrv6-small-ja",
                "regions": [
                    {
                        "id": "dialogue-0",
                        "text": "こんにちは、マスタ一。",
                        "bounds": {"left": 20, "top": 1800, "right": 420, "bottom": 1880},
                    }
                ],
            },
        )
        self.assertEqual(response.status_code, 200)
        region = response.json()["regions"][0]
        self.assertEqual(region["original_text"], "こんにちは、マスタ一。")
        self.assertEqual(region["corrected_text"], "こんにちは、マスター。")
        self.assertEqual(region["translation"], "Hola, Master. Usa tu Command Spell.")

    def test_ocr_correction_can_be_disabled(self):
        self.engine = FakeEngine(correction="こんにちは、マスター。")
        app.dependency_overrides[get_engine] = lambda: self.engine
        response = self.client.post(
            "/v1/translate/ocr",
            headers={"X-API-Key": "test-secret"},
            json={
                "image_width": 1080,
                "image_height": 2400,
                "engine_id": "pp-ocrv6-small-ja",
                "correct_ocr": False,
                "regions": [
                    {
                        "id": "dialogue-0",
                        "text": "こんにちは、マスタ一。",
                        "bounds": {"left": 20, "top": 1800, "right": 420, "bottom": 1880},
                    }
                ],
            },
        )
        self.assertEqual(response.status_code, 200)
        region = response.json()["regions"][0]
        self.assertEqual(region["corrected_text"], "こんにちは、マスタ一。")
        # Sin correccion solo hay una llamada al motor (la traduccion).
        self.assertEqual(len(self.engine.prompts), 1)

    def test_ocr_batch_requires_api_key(self):
        response = self.client.post(
            "/v1/translate/ocr",
            json={
                "image_width": 100,
                "image_height": 200,
                "engine_id": "test",
                "regions": [
                    {
                        "id": "dialogue-0",
                        "text": "こんにちは",
                        "bounds": {"left": 0, "top": 10, "right": 80, "bottom": 40},
                    }
                ],
            },
        )
        self.assertEqual(response.status_code, 401)

    def test_ocr_batch_rejects_invalid_bounds(self):
        response = self.client.post(
            "/v1/translate/ocr",
            headers={"X-API-Key": "test-secret"},
            json={
                "image_width": 100,
                "image_height": 200,
                "engine_id": "test",
                "regions": [
                    {
                        "id": "dialogue-0",
                        "text": "こんにちは",
                        "bounds": {"left": 40, "top": 10, "right": 20, "bottom": 40},
                    }
                ],
            },
        )
        self.assertEqual(response.status_code, 422)

    def test_ocr_batch_rejects_bounds_outside_image(self):
        response = self.client.post(
            "/v1/translate/ocr",
            headers={"X-API-Key": "test-secret"},
            json={
                "image_width": 100,
                "image_height": 200,
                "engine_id": "test",
                "regions": [
                    {
                        "id": "dialogue-0",
                        "text": "こんにちは",
                        "bounds": {"left": 10, "top": 10, "right": 150, "bottom": 40},
                    }
                ],
            },
        )
        self.assertEqual(response.status_code, 422)

    def test_translation_passes_character_to_prompt(self):
        response = self.client.post(
            "/v1/translate",
            headers={"X-API-Key": "test-secret"},
            json={"text": "Master, use your Command Spell.", "character": "Mash"},
        )
        self.assertEqual(response.status_code, 200)
        self.assertIn("Mash", self.engine.prompt)

    def test_rejects_empty_text(self):
        response = self.client.post(
            "/v1/translate",
            headers={"X-API-Key": "test-secret"},
            json={"text": ""},
        )
        self.assertEqual(response.status_code, 422)

    def test_rejects_whitespace_only_text(self):
        response = self.client.post(
            "/v1/translate",
            headers={"X-API-Key": "test-secret"},
            json={"text": "  \n\t  "},
        )
        self.assertEqual(response.status_code, 422)

    def test_readiness_returns_503_when_engine_url_is_missing(self):
        with patch.dict(os.environ, {"CHALDEA_LLAMACPP_URL": ""}):
            response = self.client.get("/health/ready")
        self.assertEqual(response.status_code, 503)

    def test_rejects_unknown_content_profile(self):
        response = self.client.post(
            "/v1/translate",
            headers={"X-API-Key": "test-secret"},
            json={"text": "Hello", "content_type": "poem"},
        )
        self.assertEqual(response.status_code, 422)


if __name__ == "__main__":
    unittest.main(verbosity=2)
