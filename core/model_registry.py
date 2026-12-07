"""Registro de modelos locales admitidos por ChaldeaTranslator.

Se mantiene un único modelo de traducción validado en el dispositivo:
Index Translate 2B Q4_K_M. No se descargan pesos automáticamente.
"""

from __future__ import annotations

import argparse
import json
import os
from dataclasses import asdict, dataclass
from pathlib import Path


@dataclass(frozen=True)
class ModelSpec:
    id: str
    name: str
    filename: str
    relative_path: str
    parameters: str
    quantization: str
    purpose: str


MODELS: dict[str, ModelSpec] = {
    "index_translate_2b": ModelSpec(
        id="index_translate_2b",
        name="Index Translate 2B",
        filename="Index-Translate-2B.Q4_K_M.gguf",
        relative_path="models/Index-Translate-2B.Q4_K_M.gguf",
        parameters="2B",
        quantization="Q4_K_M",
        purpose="Traducción local inglés/japonés a español latino con terminología Fate.",
    ),
}

DEFAULT_MODEL_ID = "index_translate_2b"


class UnknownModelError(ValueError):
    """El identificador solicitado no existe en el registro."""


def list_models() -> list[ModelSpec]:
    """Devuelve los modelos admitidos, en orden estable."""
    return list(MODELS.values())


def get_model(model_id: str = DEFAULT_MODEL_ID) -> ModelSpec:
    """Obtiene el único modelo admitido; rechaza modelos no registrados."""
    try:
        return MODELS[model_id]
    except KeyError as exc:
        supported = ", ".join(MODELS)
        raise UnknownModelError(
            f"Modelo no admitido: {model_id}. Modelos disponibles: {supported}"
        ) from exc


def resolve_model_path(
    model_id: str = DEFAULT_MODEL_ID,
    path_override: str | None = None,
    home: str | Path | None = None,
) -> Path:
    """Resuelve la ruta del GGUF sin descargarlo ni modificar archivos."""
    spec = get_model(model_id)
    if path_override:
        return Path(path_override).expanduser()

    root = Path(home).expanduser() if home is not None else Path.home()
    return root / spec.relative_path


def _main() -> int:
    parser = argparse.ArgumentParser(description="Registro de modelos de ChaldeaTranslator")
    subparsers = parser.add_subparsers(dest="command", required=True)

    subparsers.add_parser("list", help="Muestra los modelos admitidos")

    resolve_parser = subparsers.add_parser("resolve", help="Resuelve la ruta del modelo")
    resolve_parser.add_argument("--id", default=DEFAULT_MODEL_ID)
    resolve_parser.add_argument("--path-override", default=None)

    args = parser.parse_args()

    if args.command == "list":
        print(json.dumps([asdict(model) for model in list_models()], ensure_ascii=False, indent=2))
        return 0

    try:
        print(resolve_model_path(args.id, args.path_override))
    except UnknownModelError as exc:
        parser.error(str(exc))
    return 0


if __name__ == "__main__":
    raise SystemExit(_main())
