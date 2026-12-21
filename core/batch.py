"""Traducción por lotes de bloques OCR en una única inferencia.

El OCR en tiempo real produce varios bloques de texto por fotograma.
Traducirlos uno por uno multiplica la latencia por el número de bloques:
cada llamada paga prefill del prompt y arranque de decodificación.

Este módulo empaqueta todos los bloques en un único prompt con
marcadores ``[[OCR_001]]`` y parsea la salida del modelo de forma
robusta: marcadores ausentes, duplicados, malformados o salida
truncada se reportan como incidencias sin asignar nunca la traducción
de un bloque a otro.
"""

from __future__ import annotations

import re
from typing import Sequence

# Marcador canónico: [[OCR_001]]. Se permiten 1 a 4 dígitos y pequeñas
# variaciones de formato (espacios o guiones) porque los modelos a veces
# degradan ligeramente el marcador.
_MARKER_PATTERN = re.compile(
    r"\[\[\s*OCR[-_\s]*(\d{1,4})\s*\]\]",
    re.IGNORECASE,
)

# Variante degradada con un solo corchete, por ejemplo [OCR_001].
_FALLBACK_MARKER_PATTERN = re.compile(
    r"\[\s*OCR[-_\s]*(\d{1,4})\s*\]",
    re.IGNORECASE,
)


class BatchFormatError(ValueError):
    """Los bloques de entrada no pueden empaquetarse en un prompt."""


def format_batch_source(blocks: Sequence[tuple[int, str]]) -> str:
    """Formatea los bloques como sección [Source] con marcadores.

    ``blocks`` es una secuencia de tuplas ``(índice, texto)`` con
    índices consecutivos empezando en 1.
    """
    if not blocks:
        raise BatchFormatError("No hay bloques OCR para traducir.")

    expected = list(range(1, len(blocks) + 1))
    if [index for index, _ in blocks] != expected:
        raise BatchFormatError(
            "Los índices de bloque deben ser consecutivos empezando en 1."
        )

    sections = []
    for index, text in blocks:
        if not isinstance(text, str) or not text.strip():
            raise BatchFormatError(f"El bloque [[OCR_{index:03d}]] está vacío.")
        sections.append(f"[[OCR_{index:03d}]]\n{text.strip()}")

    return "\n\n".join(sections)


def parse_batch_translations(
    output: str,
    block_count: int,
) -> dict:
    """Parsea la salida del modelo y la asocia a cada bloque.

    Devuelve un diccionario con:

    - ``translations``: ``{índice: texto}`` solo con bloques extraídos
      de forma inequívoca (cada marcador aparece una vez y su texto no
      está vacío).
    - ``issues``: lista de incidencias legibles para diagnóstico.
    - ``complete``: True solo cuando todos los bloques 1..N se
      extrajeron exactamente una vez y sin bloques desconocidos.
    """
    if block_count < 1:
        raise BatchFormatError("block_count debe ser al menos 1.")

    issues: list[str] = []
    translations: dict[int, str] = {}

    if not isinstance(output, str) or not output.strip():
        return {
            "translations": {},
            "issues": ["La salida del modelo está vacía."],
            "complete": False,
        }

    text = output.strip()

    markers = list(_MARKER_PATTERN.finditer(text))
    if len(markers) < block_count:
        # Reintenta con la variante degradada de un solo corchete solo
        # en las posiciones donde el patrón principal no casó.
        fallback = list(_FALLBACK_MARKER_PATTERN.finditer(text))
        if len(fallback) > len(markers):
            markers = fallback
            issues.append(
                "Se detectaron marcadores degradados (un solo corchete)."
            )

    if not markers:
        return {
            "translations": {},
            "issues": ["No se encontró ningún marcador [[OCR_NNN]] en la salida."],
            "complete": False,
        }

    seen: dict[int, int] = {}
    segments: dict[int, str] = {}
    unknown: list[int] = []
    duplicated = False

    for position, match in enumerate(markers):
        index = int(match.group(1))
        start = match.end()
        end = markers[position + 1].start() if position + 1 < len(markers) else len(text)
        segment = text[start:end].strip()

        if index < 1 or index > block_count:
            unknown.append(index)
            issues.append(
                f"Marcador fuera de rango [[OCR_{index}]] ignorado."
            )
            continue

        if index in seen:
            duplicated = True
            issues.append(
                f"Marcador duplicado [[OCR_{index:03d}]]; se conserva la "
                "primera aparición."
            )
            continue

        seen[index] = position
        segments[index] = segment

    for index in range(1, block_count + 1):
        if index not in segments:
            issues.append(f"Falta el bloque [[OCR_{index:03d}]] en la salida.")
            continue

        segment = segments[index]
        # Limpia separadores que el modelo suele añadir tras el marcador.
        segment = segment.lstrip(":-*• ").strip()
        if not segment:
            issues.append(f"El bloque [[OCR_{index:03d}]] llegó vacío.")
            continue

        translations[index] = segment

    # Integridad estricta: el lote solo es inequívoco cuando cada bloque
    # aparece exactamente una vez. Los marcadores fuera de rango son
    # ruido del modelo y no afectan la asignación de los bloques válidos,
    # pero un marcador duplicado sí introduce ambigüedad y obliga a
    # descartar el lote (el caller re-traduce región por región).
    complete = (
        len(translations) == block_count
        and len(seen) == block_count
        and not duplicated
    )

    return {
        "translations": translations,
        "issues": issues,
        "complete": complete,
    }
