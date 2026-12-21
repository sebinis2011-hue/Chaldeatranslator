"""API HTTP de ChaldeaTranslator.

La API orquesta prompts, glosario, motor y validacion. No aloja ni descarga
el modelo: llama.cpp debe estar disponible en CHALDEA_LLAMACPP_URL.
"""

import hmac
import json
import os
import threading
from pathlib import Path
from typing import Literal

from fastapi import Depends, FastAPI, Header, HTTPException, status
from pydantic import BaseModel, Field, field_validator

from core.batch import parse_batch_translations
from core.engine import EngineUnavailableError, LlamaCppServerEngine
from core.prompts import build_batch_translation_prompt, build_translation_prompt
from core.validator import validate_translation


PROJECT_ROOT = Path(__file__).resolve().parent.parent
GLOSSARY_PATH = PROJECT_ROOT / "glossary" / "fate.json"

_glossary_cache: dict = {"key": None, "data": None}
_glossary_lock = threading.Lock()


def load_fate_glossary():
    """Load the Fate glossary, parsing the JSON file only when it changes.

    Real-time OCR sends several requests per second; re-reading and
    re-parsing the glossary on every call wastes CPU on the phone and
    adds avoidable latency to the hot path.
    """
    try:
        stat = GLOSSARY_PATH.stat()
        cache_key = (stat.st_mtime_ns, stat.st_size)
    except OSError as exc:
        raise RuntimeError("No se pudo leer el glosario Fate.") from exc

    with _glossary_lock:
        if _glossary_cache["key"] == cache_key and _glossary_cache["data"] is not None:
            return _glossary_cache["data"]

        try:
            glossary = json.loads(GLOSSARY_PATH.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise RuntimeError("No se pudo cargar el glosario Fate.") from exc

        _glossary_cache["key"] = cache_key
        _glossary_cache["data"] = glossary
        return glossary


app = FastAPI(
    title="ChaldeaTranslator API",
    description=(
        "API de traduccion literaria con glosario contextual de Fate. "
        "Requiere un servidor llama.cpp compatible con OpenAI."
    ),
    version="0.2.0",
)


class TranslationRequest(BaseModel):
    text: str = Field(min_length=1, max_length=20000)
    content_type: Literal["dialogue", "narration", "thought", "ability"] = "dialogue"
    context: str | None = Field(default=None, max_length=4000)
    character: str | None = Field(default=None, max_length=120)
    max_tokens: int = Field(default=512, ge=1, le=2048)

    @field_validator("text")
    @classmethod
    def validate_text(cls, value: str) -> str:
        value = value.strip()
        if not value:
            raise ValueError("El texto no puede estar vacío.")
        return value


class OcrBounds(BaseModel):
    left: int = Field(ge=0)
    top: int = Field(ge=0)
    right: int = Field(gt=0)
    bottom: int = Field(gt=0)

    @field_validator("right")
    @classmethod
    def validate_right(cls, value: int, info):
        left = info.data.get("left")
        if left is not None and value <= left:
            raise ValueError("El borde derecho debe estar después del izquierdo.")
        return value

    @field_validator("bottom")
    @classmethod
    def validate_bottom(cls, value: int, info):
        top = info.data.get("top")
        if top is not None and value <= top:
            raise ValueError("El borde inferior debe estar después del superior.")
        return value


class OcrRegion(BaseModel):
    id: str = Field(min_length=1, max_length=80)
    text: str = Field(min_length=1, max_length=20000)
    bounds: OcrBounds
    confidence: float | None = Field(default=None, ge=0.0, le=1.0)

    @field_validator("text")
    @classmethod
    def validate_region_text(cls, value: str) -> str:
        value = value.strip()
        if not value:
            raise ValueError("El texto OCR no puede estar vacío.")
        return value


class OcrTranslationRequest(BaseModel):
    image_width: int = Field(gt=0, le=16384)
    image_height: int = Field(gt=0, le=16384)
    engine_id: str = Field(min_length=1, max_length=120)
    content_type: Literal["dialogue", "narration", "thought", "ability"] = "dialogue"
    context: str | None = Field(default=None, max_length=4000)
    regions: list[OcrRegion] = Field(min_length=1, max_length=32)
    max_tokens: int = Field(default=2048, ge=1, le=16384)


class TranslationResponse(BaseModel):
    translation: str
    valid: bool
    errors: list[str]
    warnings: list[str]
    glossary: str


class OcrRegionTranslation(BaseModel):
    id: str
    original_text: str
    translation: str
    bounds: OcrBounds
    valid: bool
    errors: list[str]
    warnings: list[str]


class OcrTranslationResponse(BaseModel):
    engine_id: str
    image_width: int
    image_height: int
    glossary: str
    regions: list[OcrRegionTranslation]
    batch_mode: bool
    engine_calls: int
    batch_issues: list[str] = []


def require_api_key(x_api_key: str | None = Header(default=None, alias="X-API-Key")):
    expected = os.getenv("CHALDEA_API_KEY", "")
    if not expected:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="API protegida: configura CHALDEA_API_KEY antes de traducir.",
        )
    if not x_api_key or not hmac.compare_digest(x_api_key, expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Clave API ausente o incorrecta.",
        )


def get_engine():
    return LlamaCppServerEngine()


@app.get("/health/live")
@app.get("/health")
def health():
    """Comprueba que el proceso API está vivo; no garantiza que haya IA disponible."""
    return {
        "status": "ok",
        "engine_configured": get_engine().is_configured,
        "api_key_configured": bool(os.getenv("CHALDEA_API_KEY")),
    }


@app.get("/health/ready")
def readiness():
    """Comprueba que el servidor llama.cpp responde a su endpoint /health."""
    engine = get_engine()
    if not engine.is_configured:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="CHALDEA_LLAMACPP_URL no está configurada.",
        )
    if not engine.check_health():
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="El servidor llama.cpp no está disponible.",
        )
    return {"status": "ready", "engine": "llama.cpp"}


def translate_text(
    text: str,
    *,
    content_type: str,
    context: str | None,
    glossary: dict,
    engine: LlamaCppServerEngine,
    max_tokens: int = 512,
):
    prompt = build_translation_prompt(
        text,
        glossary=glossary,
        content_type=content_type,
        context=context,
        character=None,
    )
    try:
        translated = engine.translate(prompt, max_tokens=max_tokens)
    except EngineUnavailableError as exc:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=str(exc),
        ) from exc
    return translated, validate_translation(text, translated, glossary)


@app.post(
    "/v1/translate",
    response_model=TranslationResponse,
    dependencies=[Depends(require_api_key)],
)
def translate(
    payload: TranslationRequest,
    engine: LlamaCppServerEngine = Depends(get_engine),
):
    glossary = load_fate_glossary()
    translated, validation = translate_text(
        payload.text,
        content_type=payload.content_type,
        context=payload.context,
        glossary=glossary,
        engine=engine,
        max_tokens=payload.max_tokens,
    )
    return TranslationResponse(
        translation=translated,
        valid=validation["valid"],
        errors=validation["errors"],
        warnings=validation["warnings"],
        glossary=glossary["metadata"]["name"],
    )


def _translate_region(
    region,
    content_type,
    context,
    glossary,
    engine,
    max_tokens=512,
):
    translated, validation = translate_text(
        region.text,
        content_type=content_type,
        context=context,
        glossary=glossary,
        engine=engine,
        max_tokens=max_tokens,
    )
    return OcrRegionTranslation(
        id=region.id,
        original_text=region.text,
        translation=translated,
        bounds=region.bounds,
        valid=validation["valid"],
        errors=validation["errors"],
        warnings=validation["warnings"],
    )


@app.post(
    "/v1/translate/ocr",
    response_model=OcrTranslationResponse,
    dependencies=[Depends(require_api_key)],
)
def translate_ocr(
    payload: OcrTranslationRequest,
    engine: LlamaCppServerEngine = Depends(get_engine),
):
    """Traduce bloques OCR conservando identificadores y coordenadas.

    Con dos o más regiones se empaqueta todo el fotograma en una única
    inferencia con marcadores [[OCR_NNN]]; esto reduce la latencia de
    N llamadas secuenciales a 1 llamada, que es la clave del OCR en
    tiempo real. Si el parseo del lote no es inequívoco (marcadores
    ausentes, duplicados, fuera de rango o salida truncada), la
    respuesta del lote se descarta y cada región se traduce por
    separado, de modo que una traducción nunca se asigna al bloque
    equivocado.
    """
    glossary = load_fate_glossary()
    engine_calls = 0
    batch_mode = False
    batch_issues: list[str] = []

    translated_regions: list[OcrRegionTranslation] = []
    if len(payload.regions) > 1:
        blocks = [
            (index, region.text)
            for index, region in enumerate(payload.regions, start=1)
        ]
        try:
            prompt, _ = build_batch_translation_prompt(
                blocks,
                glossary=glossary,
                content_type=payload.content_type,
                context=payload.context,
            )
            batch_output = engine.translate(
                prompt,
                max_tokens=payload.max_tokens,
            )
            engine_calls += 1
            parsed = parse_batch_translations(batch_output, len(blocks))
        except EngineUnavailableError:
            raise
        except ValueError as exc:
            parsed = {"complete": False, "issues": [str(exc)], "translations": {}}

        if parsed["complete"]:
            batch_mode = True
            for index, region in enumerate(payload.regions, start=1):
                translated = parsed["translations"][index]
                validation = validate_translation(
                    region.text, translated, glossary
                )
                translated_regions.append(
                    OcrRegionTranslation(
                        id=region.id,
                        original_text=region.text,
                        translation=translated,
                        bounds=region.bounds,
                        valid=validation["valid"],
                        errors=validation["errors"],
                        warnings=validation["warnings"],
                    )
                )
        else:
            batch_issues = list(parsed.get("issues", []))

    if not batch_mode:
        for region in payload.regions:
            translated_regions.append(
                _translate_region(
                    region,
                    content_type=payload.content_type,
                    context=payload.context,
                    glossary=glossary,
                    engine=engine,
                )
            )
            engine_calls += 1

    return OcrTranslationResponse(
        engine_id=payload.engine_id,
        image_width=payload.image_width,
        image_height=payload.image_height,
        glossary=glossary["metadata"]["name"],
        regions=translated_regions,
        batch_mode=batch_mode,
        engine_calls=engine_calls,
        batch_issues=batch_issues,
    )
