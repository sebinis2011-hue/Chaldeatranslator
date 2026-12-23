import re


class ValidationError(Exception):
    """Error durante la validacion de una traduccion."""


def contains_term(text, term):
    if not text or not term:
        return False

    if re.fullmatch(r"[^\w\s]+", term):
        return term in text

    if all(ord(char) < 128 for char in term):
        pattern = r"(?<!\w)" + re.escape(term) + r"(?!\w)"
        return re.search(pattern, text, flags=re.IGNORECASE) is not None

    return term.casefold() in text.casefold()


def validate_non_empty(source, translation):
    errors = []

    if not isinstance(source, str) or not source.strip():
        errors.append("El texto original esta vacio o no es valido.")

    if not isinstance(translation, str) or not translation.strip():
        errors.append("La traduccion esta vacia o no es valida.")

    return errors


def validate_terminology(source, translation, glossary):
    errors = []

    for term in glossary.get("terms", []):
        mode = term.get("mode")
        target = term.get("target")
        sources = term.get("source", [])

        if not target or not sources:
            continue

        source_found = any(
            contains_term(source, item) for item in sources
        )

        if not source_found:
            continue

        if mode in ("fixed", "preserve"):
            if not contains_term(translation, target):
                errors.append(
                    f"Terminologia obligatoria ausente: {target}"
                )

    return errors


def validate_structure(source, translation):
    warnings = []

    source_lines = [line for line in source.splitlines() if line.strip()]
    translated_lines = [
        line for line in translation.splitlines() if line.strip()
    ]

    if len(source_lines) > 1 and len(translated_lines) < len(source_lines):
        warnings.append(
            "La traduccion tiene menos lineas no vacias que el original."
        )

    return warnings


def detect_repeated_lines(translation):
    warnings = []
    seen = set()

    for line in translation.splitlines():
        normalized = line.strip()

        if not normalized:
            continue

        key = normalized.casefold()

        if key in seen:
            warnings.append(
                f"Posible linea repetida: {normalized}"
            )
        else:
            seen.add(key)

    return warnings


def validate_translation(source, translation, glossary):
    errors = validate_non_empty(source, translation)

    if errors:
        return {
            "valid": False,
            "errors": errors,
            "warnings": []
        }

    errors.extend(
        validate_terminology(source, translation, glossary)
    )

    warnings = validate_structure(source, translation)
    warnings.extend(detect_repeated_lines(translation))

    return {
        "valid": len(errors) == 0,
        "errors": errors,
        "warnings": warnings
    }


def _count_scripts(text):
    """Cuenta caracteres CJK (kana/kanji) y latinos por separado."""
    cjk = 0
    latin = 0

    for char in text:
        code = ord(char)
        is_cjk = (
            0x3040 <= code <= 0x30FF
            or 0x3400 <= code <= 0x4DBF
            or 0x4E00 <= code <= 0x9FFF
            or 0xF900 <= code <= 0xFAFF
        )
        if is_cjk:
            cjk += 1
        elif char.isalpha() and code < 0x2E80:
            latin += 1

    return latin, cjk


def validate_correction(original, corrected):
    """Valida la salida de un corrector OCR frente al texto original.

    Detecta alucinaciones tipicas del corrector LLM: texto vacio,
    eliminacion de un sistema de escritura completo (por ejemplo, perder
    los kanjis de una linea) o cambios desproporcionados de longitud.
    """
    errors = []
    warnings = []

    if not isinstance(original, str) or not original.strip():
        errors.append("El texto OCR original esta vacio o no es valido.")

    if not isinstance(corrected, str) or not corrected.strip():
        errors.append("El texto corregido esta vacio o no es valido.")

    if errors:
        return {"valid": False, "errors": errors, "warnings": warnings}

    original_stripped = original.strip()
    corrected_stripped = corrected.strip()

    ratio = len(corrected_stripped) / len(original_stripped)
    if ratio < 0.5 or ratio > 2.0:
        warnings.append(
            "La correccion cambia mucho la longitud del texto; "
            "posible alucinacion."
        )

    original_latin, original_cjk = _count_scripts(original)
    corrected_latin, corrected_cjk = _count_scripts(corrected)

    if original_cjk > 0 and corrected_cjk == 0:
        errors.append(
            "La correccion elimino los caracteres CJK del original."
        )

    if original_latin > 0 and corrected_latin == 0:
        errors.append(
            "La correccion elimino los caracteres latinos del original."
        )

    original_lines = [line for line in original.splitlines() if line.strip()]
    corrected_lines = [line for line in corrected.splitlines() if line.strip()]

    if len(corrected_lines) < len(original_lines):
        warnings.append(
            "La correccion elimino lineas no vacias del original."
        )

    return {
        "valid": len(errors) == 0,
        "errors": errors,
        "warnings": warnings
    }


def sanitize_correction(original, corrected):
    """Devuelve la correccion solo si es segura; si no, el texto original.

    Es una barrera de seguridad: ante cualquier duda (correccion invalida
    o sospechosa) se conserva el texto OCR original, de modo que el
    corrector nunca pueda introducir texto inventado en el pipeline.
    """
    report = validate_correction(original, corrected)

    if report["valid"] and not report["warnings"]:
        return corrected

    return original
