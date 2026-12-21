import os
import unittest
from unittest.mock import patch

from fastapi.testclient import TestClient

from api.main import app, get_engine


class FakeEngine:
    is_configured = True

    def translate(self, prompt, max_tokens=512):
        self.prompt = prompt
        self.max_tokens = max_tokens
        return "Hola, Master. Usa tu Command Spell."


class FakeBatchEngine:
    """Engine que devuelve salida marcada cuando recibe un prompt por lotes."""

    is_configured = True

    def __init__(self, batch_response=None):
        self.calls = 0
        self.prompts = []
        self.batch_response = batch_response

    def translate(self, prompt, max_tokens=512):
        self.calls += 1
        self.prompts.append(prompt)
        if "[[OCR_001]]" in prompt:
            if self.batch_response is not None:
                return self.batch_response
            return (
                "[[OCR_001]] Master, usa tu Command Spell.\n\n"
                "[[OCR_002]] El clima es agradable."
            )
        return "Hola, Master. Usa tu Command Spell."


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
        self.assertEqual(region["translation"], "Hola, Master. Usa tu Command Spell.")
        self.assertEqual(region["bounds"]["left"], 20)
        self.assertTrue(region["valid"])

    def test_ocr_batch_translation_uses_single_inference(self):
        engine = FakeBatchEngine()
        app.dependency_overrides[get_engine] = lambda: engine
        try:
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
                            "text": "Master, use your Command Spell.",
                            "bounds": {"left": 20, "top": 1800, "right": 420, "bottom": 1880},
                        },
                        {
                            "id": "narration-0",
                            "text": "The weather is nice.",
                            "bounds": {"left": 20, "top": 300, "right": 620, "bottom": 380},
                        },
                    ],
                },
            )
        finally:
            app.dependency_overrides.pop(get_engine, None)

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertTrue(body["batch_mode"])
        self.assertEqual(body["engine_calls"], 1)
        self.assertEqual(body["batch_issues"], [])
        self.assertEqual(len(body["regions"]), 2)
        self.assertEqual(body["regions"][0]["translation"], "Master, usa tu Command Spell.")
        self.assertEqual(body["regions"][1]["translation"], "El clima es agradable.")
        self.assertEqual(body["regions"][0]["id"], "dialogue-0")
        self.assertEqual(body["regions"][1]["id"], "narration-0")
        self.assertTrue(body["regions"][0]["valid"])

        # El prompt del lote lleva los marcadores y la restricción de integridad.
        batch_prompt = engine.prompts[0]
        self.assertIn("[[OCR_001]]", batch_prompt)
        self.assertIn("[[OCR_002]]", batch_prompt)
        self.assertIn("never merge, split, reorder, or omit blocks", batch_prompt)

    def test_ocr_batch_falls_back_when_markers_are_missing(self):
        # La salida del lote llega sin marcadores: el lote se descarta y
        # cada región se traduce por separado.
        engine = FakeBatchEngine(
            batch_response="Hola, Master. Usa tu Command Spell."
        )
        app.dependency_overrides[get_engine] = lambda: engine
        try:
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
                            "text": "Hello, Master.",
                            "bounds": {"left": 20, "top": 1800, "right": 420, "bottom": 1880},
                        },
                        {
                            "id": "narration-0",
                            "text": "The weather is nice.",
                            "bounds": {"left": 20, "top": 300, "right": 620, "bottom": 380},
                        },
                    ],
                },
            )
        finally:
            app.dependency_overrides.pop(get_engine, None)

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertFalse(body["batch_mode"])
        # 1 intento de lote + 2 traducciones individuales de respaldo.
        self.assertEqual(body["engine_calls"], 3)
        self.assertTrue(body["batch_issues"])
        self.assertEqual(len(body["regions"]), 2)
        self.assertEqual(body["regions"][0]["id"], "dialogue-0")
        self.assertEqual(body["regions"][1]["id"], "narration-0")
        # Cada región recibe su propia traducción; nunca la de otro bloque.
        self.assertTrue(all(region["translation"] for region in body["regions"]))

    def test_ocr_single_region_skips_batch(self):
        engine = FakeBatchEngine()
        app.dependency_overrides[get_engine] = lambda: engine
        try:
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
                            "text": "Hello, Master.",
                            "bounds": {"left": 0, "top": 10, "right": 80, "bottom": 40},
                        }
                    ],
                },
            )
        finally:
            app.dependency_overrides.pop(get_engine, None)

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertFalse(body["batch_mode"])
        self.assertEqual(body["engine_calls"], 1)
        self.assertEqual(body["batch_issues"], [])

    def test_glossary_is_cached_until_file_changes(self):
        from api import main as api_main

        first = api_main.load_fate_glossary()
        second = api_main.load_fate_glossary()
        self.assertIs(first, second)

        # Un cambio de mtime invalida la caché y se recarga el JSON.
        os.utime(api_main.GLOSSARY_PATH, None)
        try:
            third = api_main.load_fate_glossary()
        except RuntimeError:
            self.fail("El glosario recargado no debió fallar")
        self.assertEqual(third["metadata"], first["metadata"])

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
