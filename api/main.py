"""API HTTP de ChaldeaTranslator.

La API orquesta prompts, glosario, motor y validacion. No aloja ni descarga
el modelo: llama.cpp debe estar disponible en CHALDEA_LLAMACPP_URL.
"""

import hmac
import json
import os
from pathlib import Path
from typing import Literal

from fastapi import Depends, FastAPI, Header, HTTPException, status
from pydantic import BaseModel, Field, field_validator

from core.engine import EngineUnavailableError, LlamaCppServerEngine
from core.prompts import build_translation_prompt
from core.validator import validate_translation


PROJECT_ROOT = Path(__file__).resolve().parent.parent
GLOSSARY_PATH = PROJECT_ROOT / "glossary" / "fate.json"


def load_fate_glossary():
    try:
        return json.loads(GLOSSARY_PATH.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise RuntimeError("No se pudo cargar el glosario Fate.") from exc


app = FastAPI(
    title="ChaldeaTranslator API",
    description=(
        "API de traduccion literaria con glosario contextual de Fate. "
        "Requiere un servidor llama.cpp compatible con OpenAI."
    ),
    version="0.1.1",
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


class TranslationResponse(BaseModel):
    translation: str
    valid: bool
    errors: list[str]
    warnings: list[str]
    glossary: str



class OcrBounds(BaseModel):
    left: int = Field(ge=0)
    top: int = Field(ge=0)
    right: int = Field(gt=0)
    bottom: int = Field(gt=0)

    @field_validator("right")
    @classmethod
    def right_after_left(cls, value: int, info):
        left = info.data.get("left")
        if left is not None and value <= left:
            raise ValueError("right debe ser mayor que left.")
        return value

    @field_validator("bottom")
    @classmethod
    def bottom_after_top(cls, value: int, info):
        top = info.data.get("top")
        if top is not None and value <= top:
            raise ValueError("bottom debe ser mayor que top.")
        return value


class OcrRegionInput(BaseModel):
    id: str = Field(min_length=1, max_length=80)
    text: str = Field(min_length=1, max_length=2000)
    bounds: OcrBounds
    confidence: float | None = Field(default=None, ge=0.0, le=1.0)

    @field_validator("text")
    @classmethod
    def validate_region_text(cls, value: str) -> str:
        value = value.strip()
        if not value:
            raise ValueError("El texto OCR no puede estar vacío.")
        return value


class OcrBatchTranslationRequest(BaseModel):
    image_width: int = Field(gt=0, le=20000)
    image_height: int = Field(gt=0, le=20000)
    engine_id: str = Field(min_length=1, max_length=120)
    regions: list[OcrRegionInput] = Field(min_length=1, max_length=32)
    content_type: Literal["dialogue", "narration", "thought", "ability"] = "dialogue"
    context: str | None = Field(default="Texto extraído de una captura de Fate/Grand Order.", max_length=4000)
    character: str | None = Field(default=None, max_length=120)
    max_tokens: int = Field(default=384, ge=1, le=1024)

    @field_validator("regions")
    @classmethod
    def validate_regions(cls, regions: list[OcrRegionInput], info):
        width = info.data.get("image_width")
        height = info.data.get("image_height")
        ids = [region.id for region in regions]
        if len(ids) != len(set(ids)):
            raise ValueError("Los identificadores de región deben ser únicos.")
        if width is not None and height is not None:
            for region in regions:
                if region.bounds.right > width or region.bounds.bottom > height:
                    raise ValueError("Una región OCR queda fuera de los límites de la imagen.")
        return regions


class OcrTranslatedRegion(BaseModel):
    id: str
    original_text: str
    translation: str
    bounds: OcrBounds
    confidence: float | None
    valid: bool
    errors: list[str]
    warnings: list[str]


class OcrBatchTranslationResponse(BaseModel):
    image_width: int
    image_height: int
    engine_id: str
    regions: list[OcrTranslatedRegion]
    glossary: str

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
    prompt = build_translation_prompt(
        payload.text,
        glossary=glossary,
        content_type=payload.content_type,
        context=payload.context,
        character=payload.character,
    )

    try:
        translated = engine.translate(
            prompt,
            max_tokens=payload.max_tokens,
        )
    except EngineUnavailableError as exc:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=str(exc),
        ) from exc

    validation = validate_translation(
        payload.text,
        translated,
        glossary,
    )

    return TranslationResponse(
        translation=translated,
        valid=validation["valid"],
        errors=validation["errors"],
        warnings=validation["warnings"],
        glossary=glossary["metadata"]["name"],
    )


@app.post(
    "/v1/translate/ocr",
    response_model=OcrBatchTranslationResponse,
    dependencies=[Depends(require_api_key)],
)
def translate_ocr_batch(
    payload: OcrBatchTranslationRequest,
    engine: LlamaCppServerEngine = Depends(get_engine),
):
    """Traduce regiones OCR sin perder sus IDs ni sus coordenadas originales."""
    glossary = load_fate_glossary()
    translated_regions = []
    for region in payload.regions:
        prompt = build_translation_prompt(
            region.text,
            glossary=glossary,
            content_type=payload.content_type,
            context=payload.context,
            character=payload.character,
        )
        try:
            translated = engine.translate(prompt, max_tokens=payload.max_tokens)
        except EngineUnavailableError as exc:
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail=str(exc),
            ) from exc

        validation = validate_translation(region.text, translated, glossary)
        translated_regions.append(
            OcrTranslatedRegion(
                id=region.id,
                original_text=region.text,
                translation=translated,
                bounds=region.bounds,
                confidence=region.confidence,
                valid=validation["valid"],
                errors=validation["errors"],
                warnings=validation["warnings"],
            )
        )

    return OcrBatchTranslationResponse(
        image_width=payload.image_width,
        image_height=payload.image_height,
        engine_id=payload.engine_id,
        regions=translated_regions,
        glossary=glossary["metadata"]["name"],
    )
