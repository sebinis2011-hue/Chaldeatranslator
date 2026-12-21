"""HTTP adapter for a llama.cpp server using the OpenAI-compatible API.

The model is not downloaded or started by the API. The llama.cpp server
runs separately and is configured through CHALDEA_LLAMACPP_URL.

The adapter keeps HTTP connections alive between calls. Real-time OCR
issues many short requests per second; re-establishing a TCP connection
for every request adds avoidable latency and system churn on a phone.
Connections are cached per timeout value and reused under a lock; a
request that fails on a stale connection is retried once on a fresh one.
"""

import http.client
import json
import os
import threading
from urllib.parse import urlsplit


class EngineUnavailableError(RuntimeError):
    """Raised when the translation engine is not configured or unavailable."""


_TRANSIENT_ERRORS = (
    http.client.HTTPException,
    ConnectionError,
    TimeoutError,
    OSError,
)


class LlamaCppServerEngine:
    def __init__(self, base_url=None, model=None, timeout=None):
        self.base_url = (
            base_url if base_url is not None
            else os.getenv("CHALDEA_LLAMACPP_URL", "")
        ).rstrip("/")
        self.model = model or os.getenv("CHALDEA_MODEL_NAME", "local-model")
        self.timeout = timeout or float(
            os.getenv("CHALDEA_ENGINE_TIMEOUT", "120")
        )
        self._lock = threading.Lock()
        self._connections = {}

    @property
    def is_configured(self):
        return bool(self.base_url)

    def _open_connection(self, timeout):
        parts = urlsplit(self.base_url)
        host = parts.hostname or "127.0.0.1"
        if parts.scheme == "https":
            return http.client.HTTPSConnection(
                host, port=parts.port or 443, timeout=timeout
            )
        return http.client.HTTPConnection(
            host, port=parts.port or 80, timeout=timeout
        )

    def _request(self, method, path, body=None, headers=None, timeout=None):
        """Send one request, reusing a live keep-alive connection.

        Retries once on transient connection errors (for example a
        server that closed an idle keep-alive socket); malformed or
        non-2xx HTTP responses are not retried.
        """
        effective_timeout = self.timeout if timeout is None else timeout
        payload_headers = {"Content-Type": "application/json", **(headers or {})}
        data = None if body is None else json.dumps(
            body, ensure_ascii=False
        ).encode("utf-8")

        with self._lock:
            last_error = None
            for attempt in range(2):
                connection = self._connections.get(effective_timeout)
                fresh = connection is None
                if fresh:
                    connection = self._open_connection(effective_timeout)
                    self._connections[effective_timeout] = connection
                try:
                    connection.request(
                        method,
                        path,
                        body=data,
                        headers=payload_headers,
                    )
                    response = connection.getresponse()
                    raw = response.read()
                    return response.status, raw
                except _TRANSIENT_ERRORS as exc:
                    last_error = exc
                    try:
                        connection.close()
                    except Exception:
                        pass
                    self._connections.pop(effective_timeout, None)
                    if fresh:
                        # A brand-new connection failing twice in a row
                        # means the server is really unreachable.
                        break

            raise EngineUnavailableError(
                "No se pudo contactar con el servidor llama.cpp."
            ) from last_error

    def check_health(self):
        """Return True only when llama.cpp's /health endpoint answers successfully."""
        if not self.is_configured:
            return False

        try:
            status, raw = self._request(
                "GET",
                "/health",
                timeout=min(self.timeout, 5),
            )
        except EngineUnavailableError:
            return False

        if status < 200 or status >= 300:
            return False
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            return False
        return isinstance(payload, dict) and payload.get("status") == "ok"

    def translate(self, prompt, max_tokens=512):
        if not self.is_configured:
            raise EngineUnavailableError(
                "Configura CHALDEA_LLAMACPP_URL para conectar llama.cpp."
            )

        payload = {
            "model": self.model,
            "messages": [{"role": "user", "content": prompt}],
            "temperature": 0,
            "max_tokens": max_tokens,
            "stream": False,
            "chat_template_kwargs": {"enable_thinking": False},
        }

        try:
            status, raw = self._request(
                "POST",
                "/v1/chat/completions",
                body=payload,
            )
        except EngineUnavailableError:
            raise
        except Exception as exc:  # pragma: no cover - defensive
            raise EngineUnavailableError(
                "No se pudo contactar con el servidor llama.cpp."
            ) from exc

        if status < 200 or status >= 300:
            raise EngineUnavailableError(
                "El servidor llama.cpp rechazo la peticion "
                f"(HTTP {status})."
            )

        try:
            result = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise EngineUnavailableError(
                "llama.cpp devolvio una respuesta que no es JSON valido."
            ) from exc

        try:
            translation = result["choices"][0]["message"]["content"]
        except (KeyError, IndexError, TypeError) as exc:
            raise EngineUnavailableError(
                "La respuesta de llama.cpp no contiene una traduccion valida."
            ) from exc

        if not isinstance(translation, str) or not translation.strip():
            raise EngineUnavailableError(
                "llama.cpp devolvio una traduccion vacia."
            )

        return translation.strip()
