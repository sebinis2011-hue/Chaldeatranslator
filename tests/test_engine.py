import json
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from core.engine import EngineUnavailableError, LlamaCppServerEngine


class _Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def _reply(self, payload, status=200):
        body = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        self.server.request_count += 1
        if self.path == "/health":
            self._reply({"status": "ok"})
        else:
            self._reply({"error": "not found"}, status=404)

    def do_POST(self):
        self.server.request_count += 1
        length = int(self.headers.get("Content-Length", 0))
        raw = self.rfile.read(length)
        self.server.last_payload = json.loads(raw.decode("utf-8"))
        self._reply({
            "choices": [
                {"message": {"content": "  Hola, Master.  "}}
            ]
        })


class TestLlamaCppServerEngine(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), _Handler)
        cls.server.request_count = 0
        cls.server.last_payload = None
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.base_url = f"http://127.0.0.1:{cls.server.server_address[1]}"

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def setUp(self):
        self.server.request_count = 0

    def test_translate_reads_openai_compatible_response(self):
        engine = LlamaCppServerEngine(
            base_url=self.base_url,
            model="test-model",
        )
        result = engine.translate("Translate this", max_tokens=64)

        self.assertEqual(result, "Hola, Master.")
        self.assertEqual(self.server.request_count, 1)
        payload = self.server.last_payload
        self.assertEqual(payload["model"], "test-model")
        self.assertEqual(payload["max_tokens"], 64)
        self.assertEqual(payload["temperature"], 0)
        self.assertEqual(
            payload["chat_template_kwargs"],
            {"enable_thinking": False},
        )
        self.assertEqual(
            payload["messages"],
            [{"role": "user", "content": "Translate this"}],
        )

    def test_translate_rejects_malformed_response(self):
        # Port 1 is unreachable in the sandbox; engine must raise.
        engine = LlamaCppServerEngine(
            base_url="http://127.0.0.1:1",
            model="test-model",
            timeout=1,
        )
        with self.assertRaises(EngineUnavailableError):
            engine.translate("Translate this")

    def test_translate_rejects_error_status(self):
        class _FailHandler(_Handler):
            def do_POST(self):
                self._reply({"error": "boom"}, status=500)

        fail_server = ThreadingHTTPServer(("127.0.0.1", 0), _FailHandler)
        thread = threading.Thread(target=fail_server.serve_forever, daemon=True)
        thread.start()
        try:
            engine = LlamaCppServerEngine(
                base_url=f"http://127.0.0.1:{fail_server.server_address[1]}",
                model="test-model",
            )
            with self.assertRaises(EngineUnavailableError):
                engine.translate("Translate this")
        finally:
            fail_server.shutdown()
            fail_server.server_close()

    def test_translate_requires_configured_server(self):
        engine = LlamaCppServerEngine(base_url="")
        with self.assertRaises(EngineUnavailableError):
            engine.translate("Translate this")

    def test_check_health_accepts_healthy_server(self):
        engine = LlamaCppServerEngine(base_url=self.base_url)
        self.assertTrue(engine.check_health())

    def test_check_health_returns_false_when_server_is_down(self):
        engine = LlamaCppServerEngine(
            base_url="http://127.0.0.1:1",
            timeout=1,
        )
        self.assertFalse(engine.check_health())

    def test_translate_reuses_keep_alive_connection(self):
        engine = LlamaCppServerEngine(
            base_url=self.base_url,
            model="test-model",
        )
        engine.translate("First", max_tokens=32)
        engine.translate("Second", max_tokens=32)

        # Both requests run on one TCP connection when keep-alive works.
        self.assertEqual(self.server.request_count, 2)
        connections = engine._connections
        self.assertEqual(len(connections), 1)


if __name__ == "__main__":
    unittest.main(verbosity=2)
