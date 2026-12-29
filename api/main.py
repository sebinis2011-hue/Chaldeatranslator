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
from core.prompts import build_ocr_correction_prompt, build_translation_prompt
from core.validator import sanitize_correction, validate_translation


PROJECT_ROOT = Path(__file__).resolve().parent.parent
GLOSSARY_PATH = PROJECT_ROOT / "glossary" / "fate.json"


def _merge_glossary(base: dict, modules: list[dict]) -> dict:
    """Fusiona modulos en el glosario canonico; el canonico tiene prioridad."""
    terms = list(base.get("terms", []))
    seen_ids = {term.get("id") for term in terms if isinstance(term, dict)}
    seen_sources = {
        str(source).strip().casefold()
        for term in terms
        if isinstance(term, dict)
        for source in term.get("source", [])
    }
    for module in modules:
        for term in module.get("terms", []):
            if not isinstance(term, dict):
                continue
            term_id = term.get("id")
            target = term.get("target")
            sources = term.get("source", [])
            if not term_id or not target or not sources:
                continue
            if any(str(source).strip().casefold() in seen_sources for source in sources):
                continue
            if term_id in seen_ids:
                continue
            seen_ids.add(term_id)
            terms.append(term)
    merged = dict(base)
    merged["terms"] = terms
    return merged


def load_fate_glossary():
    try:
        base = json.loads(GLOSSARY_PATH.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise RuntimeError("No se pudo cargar el glosario Fate.") from exc
    modules_dir = PROJECT_ROOT / "glossary" / "modules"
    modules = []
    if modules_dir.is_dir():
        for path in sorted(modules_dir.glob("*.json")):
            try:
                modules.append(json.loads(path.read_text(encoding="utf-8")))
            except (OSError, json.JSONDecodeError):
                continue
    # El modulo de nombres de Atlas se versiona comprimido (assets Android).
    gz_path = PROJECT_ROOT / "app" / "src" / "main" / "assets" / "glossary" / "modules" / "atlas_names.json.gz"
    if gz_path.is_file():
        try:
            import gzip
            modules.append(json.loads(gzip.decompress(gz_path.read_bytes()).decode("utf-8")))
        except (OSError, json.JSONDecodeError):
            pass
    return _merge_glossary(base, modules)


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
    # Correccion OCR previa a la traduccion. Activada por defecto porque limpia
    # artefactos de lectura; desactivar para traducir sin coste extra de inferencia.
    correct_ocr: bool = True


class TranslationResponse(BaseModel):
    translation: str
    valid: bool
    errors: list[str]
    warnings: list[str]
    glossary: str


class OcrRegionTranslation(BaseModel):
    id: str
    original_text: str
    corrected_text: str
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
    character: str | None = None,
):
    prompt = build_translation_prompt(
        text,
        glossary=glossary,
        content_type=content_type,
        context=context,
        character=character,
    )
    try:
        translated = engine.translate(prompt, max_tokens=max_tokens)
    except EngineUnavailableError as exc:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=str(exc),
        ) from exc
    return translated, validate_translation(text, translated, glossary)


def correct_ocr_text(
    text: str,
    *,
    glossary: dict,
    engine: LlamaCppServerEngine,
    max_tokens: int = 512,
) -> str:
    """Limpia artefactos de OCR antes de traducir.

    Pasa el texto por el corrector local y aplica la barrera de seguridad
    `sanitize_correction`: si la correccion no es fiable se conserva el
    texto OCR original, de modo que el corrector nunca invente contenido.
    """
    prompt = build_ocr_correction_prompt(text, glossary=glossary)
    try:
        proposal = engine.translate(prompt, max_tokens=max_tokens)
    except EngineUnavailableError as exc:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=str(exc),
        ) from exc
    return sanitize_correction(text, proposal)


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
        character=payload.character,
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
    response_model=OcrTranslationResponse,
    dependencies=[Depends(require_api_key)],
)
def translate_ocr(
    payload: OcrTranslationRequest,
    engine: LlamaCppServerEngine = Depends(get_engine),
):
    """Traduce en lote bloques OCR y conserva sus identificadores y coordenadas."""
    glossary = load_fate_glossary()
    translated_regions = []
    for region in payload.regions:
        corrected = region.text
        if payload.correct_ocr:
            corrected = correct_ocr_text(
                region.text,
                glossary=glossary,
                engine=engine,
            )
        translated, validation = translate_text(
            corrected,
            content_type=payload.content_type,
            context=payload.context,
            glossary=glossary,
            engine=engine,
        )
        translated_regions.append(
            OcrRegionTranslation(
                id=region.id,
                original_text=region.text,
                corrected_text=corrected,
                translation=translated,
                bounds=region.bounds,
                valid=validation["valid"],
                errors=validation["errors"],
                warnings=validation["warnings"],
            )
        )
    return OcrTranslationResponse(
        engine_id=payload.engine_id,
        image_width=payload.image_width,
        image_height=payload.image_height,
        glossary=glossary["metadata"]["name"],
        regions=translated_regions,
    )
