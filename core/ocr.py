"""Reconocimiento optico de caracteres (OCR) para ChaldeaTranslator.

Extrae texto de capturas de pantalla (por ejemplo, cajas de dialogo de
Fate/Grand Order) y lo prepara para el pipeline de traduccion existente.

Dependencias opcionales:
- Pillow para el preprocesado de imagen.
- pytesseract + el binario ``tesseract`` para el reconocimiento.

Ninguna de las dos se importa al cargar el modulo: se resuelven de forma
perezosa para que el resto del proyecto (prompts, validacion) siga
funcionando sin ellas. Los idiomas del motor se seleccionan con el
parametro ``lang``; por defecto se pide japones e ingles (``jpn+eng``).
"""

import re
import sys


DEFAULT_LANG = "jpn+eng"
DEFAULT_PSM = 6
DEFAULT_SCALE = 2.0

# Region relativa de la caja de dialogo en una captura completa de FGO
# (izquierda, arriba, derecha, abajo). Cubre el recuadro azul inferior donde
# va el texto del dialogo. Recortar esta zona antes del OCR evita que el motor
# intente leer el arte del personaje y devuelva ruido.
DEFAULT_DIALOGUE_REGION = (0.0, 0.68, 1.0, 1.0)

# Regiones con nombre para las pantallas mas comunes de FGO. Se pasan al
# parametro ``crop`` (o a ``--crop``) por su nombre, sin tener que calcular
# ratios a mano. Los valores son proporciones (0-1) medidas sobre capturas
# reales de 1608x720 y sirven a cualquier resolucion del mismo layout.
REGION_PRESETS = {
    # Caja de dialogo o anuncio en la franja inferior.
    "dialogue": DEFAULT_DIALOGUE_REGION,
    # Panel derecho con la ficha del servant (perfil / descripcion).
    "profile": (0.42, 0.12, 0.95, 1.0),
    # Panel derecho con las habilidades del servant.
    "skills": (0.42, 0.15, 0.98, 1.0),
}

# Alias heredado: ``bottom`` equivale al preset de dialogo.
_REGION_ALIASES = {"bottom": "dialogue"}

# Caracteres de control, espacios de ancho cero y BOM que suelen colarse
# en la salida de tesseract.
_INVISIBLE = re.compile(r"[\u200b-\u200f\u202a-\u202e\ufeff]")
_HORIZONTAL_SPACE = re.compile(r"[ \t\u00a0\u3000]+")
_CJK = re.compile(r"[\u3040-\u30ff\u3400-\u9fff\uff66-\uff9f]")
# Espacio sobrante antes de puntuacion (el OCR suele introducirlo).
_SPACE_BEFORE_PUNCT = re.compile(
    r"\s+([,.!?;:%\u3002\u3001\uff0c\uff01\uff1f\uff1b\uff1a\u2026\u2025"
    r"\uff09\u300d\u300f\u3011])"
)


class OcrError(Exception):
    """Error durante el reconocimiento optico de caracteres."""


def _load_pillow():
    try:
        from PIL import Image, ImageOps
    except ImportError as exc:  # pragma: no cover - depende del entorno
        raise OcrError(
            "Pillow no esta instalado. Instala con: pip install Pillow"
        ) from exc

    return Image, ImageOps


def _mean_luminance(image):
    """Luminancia media (0-255) calculada desde el histograma."""
    histogram = image.histogram()
    total = sum(histogram)

    if total == 0:
        return 255

    weighted = sum(index * count for index, count in enumerate(histogram))
    return weighted / total


def resolve_region(crop):
    """Normaliza el parametro ``crop`` a una caja relativa o ``None``.

    Acepta ``None``/``False`` (sin recorte), un preset con nombre
    (``"dialogue"``, ``"profile"``, ``"skills"``), el alias ``"bottom"``
    (equivale a ``"dialogue"``) o una tupla de cuatro ratios
    ``(izq, arriba, der, abajo)`` en el rango 0-1.
    """
    if not crop:
        return None

    if isinstance(crop, str):
        key = _REGION_ALIASES.get(crop, crop)
        if key in REGION_PRESETS:
            return REGION_PRESETS[key]

        opciones = ", ".join(sorted(REGION_PRESETS))
        raise OcrError(
            "Recorte no valido: usa un preset (" + opciones + "), 'bottom' "
            "o una tupla (izq, arriba, der, abajo)."
        )

    if isinstance(crop, (list, tuple)) and len(crop) == 4:
        return tuple(float(value) for value in crop)

    raise OcrError(
        "Recorte no valido: usa un preset (dialogue, profile, skills), "
        "'bottom' o una tupla (izq, arriba, der, abajo)."
    )


def crop_image(image, region):
    """Recorta ``image`` a la caja relativa ``region`` (ratios 0-1)."""
    left, top, right, bottom = region
    width, height = image.size

    box = (
        int(left * width),
        int(top * height),
        int(right * width),
        int(bottom * height),
    )
    return image.crop(box)


def preprocess_image(
    source, scale=DEFAULT_SCALE, invert="auto", threshold=None, crop=None
):
    """Devuelve una imagen lista para OCR.

    ``source`` puede ser una ruta o un objeto ``PIL.Image``. La imagen se
    pasa a escala de grises, se reescala, se normaliza el contraste y, si
    procede, se invierte (las capturas del juego suelen traer texto claro
    sobre fondo oscuro, que tesseract reconoce peor).

    ``invert`` acepta ``"auto"`` (invierte cuando el fondo es oscuro),
    ``True``/``False``. ``threshold`` (0-255) aplica binarizado si no es
    ``None``. ``crop`` recorta la imagen antes de procesarla: un preset con
    nombre (``"dialogue"``, ``"profile"``, ``"skills"``), el alias
    ``"bottom"`` o una tupla de ratios ``(izq, arriba, der, abajo)``.
    """
    Image, ImageOps = _load_pillow()

    if isinstance(source, Image.Image):
        image = source
    else:
        try:
            image = Image.open(source)
        except (OSError, ValueError) as exc:
            raise OcrError(f"No se pudo abrir la imagen: {source}") from exc

    region = resolve_region(crop)
    if region is not None:
        image = crop_image(image, region)

    image = image.convert("L")

    if scale and scale != 1:
        width = max(1, int(image.width * scale))
        height = max(1, int(image.height * scale))
        image = image.resize((width, height), Image.LANCZOS)

    image = ImageOps.autocontrast(image)

    do_invert = invert is True or (invert == "auto" and _mean_luminance(image) < 128)

    if do_invert:
        image = ImageOps.invert(image)

    if threshold is not None:
        image = image.point(
            lambda pixel: 255 if pixel > threshold else 0
        )

    return image


def extract_text(image, lang=DEFAULT_LANG, psm=DEFAULT_PSM, config=None):
    """Reconoce el texto de una imagen ya preprocesada.

    Devuelve la cadena tal cual la entrega tesseract; para normalizarla
    usa :func:`clean_ocr_text` o :func:`read_text_from_image`.
    """
    try:
        import pytesseract
    except ImportError as exc:  # pragma: no cover - depende del entorno
        raise OcrError(
            "pytesseract no esta instalado. Instala con: pip install pytesseract"
        ) from exc

    if config is None:
        config = f"--psm {psm}"

    try:
        return pytesseract.image_to_string(image, lang=lang, config=config)
    except pytesseract.TesseractNotFoundError as exc:
        raise OcrError(
            "No se encuentra el binario tesseract. Instala el motor y sus "
            "idiomas (por ejemplo: pkg install tesseract tesseract-lang)."
        ) from exc
    except pytesseract.TesseractError as exc:
        raise OcrError(f"Error de tesseract: {exc}") from exc


def clean_ocr_text(text, join_lines=True):
    """Normaliza la salida de OCR.

    Elimina caracteres invisibles, recorta los extremos, colapsa espacios
    repetidos, quita el espacio sobrante antes de la puntuacion y
    descarta lineas vacias o de ruido. Con ``join_lines=True``
    (por defecto) une las lineas en un solo parrafo, util para cajas de
    dialogo que se parten al ajustar el texto.
    """
    if not text:
        return ""

    text = _INVISIBLE.sub("", text)

    lines = []
    for raw_line in text.splitlines():
        line = _HORIZONTAL_SPACE.sub(" ", raw_line).strip()

        if not line:
            continue

        # Descarta restos de una o dos marcas de ruido sin contenido real.
        if len(line) <= 2 and not re.search(r"\w", line):
            continue

        lines.append(line)

    if not join_lines:
        result = "\n".join(lines)
    else:
        # El japones no separa palabras con espacios: unir con vacio evita
        # insertar espacios artificiales al recomponer una linea partida.
        separator = "" if _CJK.search(text) else " "
        result = separator.join(lines)

    return _SPACE_BEFORE_PUNCT.sub(r"\1", result)


def read_text_from_image(
    source,
    lang=DEFAULT_LANG,
    scale=DEFAULT_SCALE,
    psm=DEFAULT_PSM,
    invert="auto",
    threshold=None,
    join_lines=True,
    crop=None,
):
    """Pipeline completo: imagen -> preprocesado -> OCR -> texto limpio.

    ``crop`` permite recortar la region de texto antes del OCR: un preset
    (``"dialogue"``, ``"profile"``, ``"skills"``), ``"bottom"`` o una tupla
    de ratios; recomendable con capturas de pantalla completas.
    """
    image = preprocess_image(
        source, scale=scale, invert=invert, threshold=threshold, crop=crop
    )
    raw_text = extract_text(image, lang=lang, psm=psm)
    return clean_ocr_text(raw_text, join_lines=join_lines)


def build_translation_prompt_from_image(
    source,
    glossary=None,
    content_type="dialogue",
    context=None,
    character=None,
    lang=DEFAULT_LANG,
    **ocr_kwargs,
):
    """OCR de una imagen y construccion del prompt de traduccion.

    Devuelve una tupla ``(texto_reconocido, prompt)``. Es el punto de
    enganche entre el OCR y :func:`core.prompts.build_translation_prompt`.
    """
    from core.prompts import build_translation_prompt

    text = read_text_from_image(source, lang=lang, **ocr_kwargs)

    if not text.strip():
        raise OcrError("No se reconocio texto en la imagen.")

    prompt = build_translation_prompt(
        text,
        glossary=glossary,
        content_type=content_type,
        context=context,
        character=character,
    )

    return text, prompt


def main(argv=None):
    """CLI para probar el OCR con capturas locales.

    Ejemplos:
        python -m core.ocr samples/dialogo.png
        python -m core.ocr samples/*.png --lang jpn
        python -m core.ocr samples/dialogo.png --glossary glossary/fate.json --prompt
    """
    import argparse
    import json

    parser = argparse.ArgumentParser(
        prog="python -m core.ocr",
        description="OCR de capturas para Chaldea Translator.",
    )
    parser.add_argument("images", nargs="+", help="Rutas de las imagenes.")
    parser.add_argument("--lang", default=DEFAULT_LANG)
    parser.add_argument("--psm", type=int, default=DEFAULT_PSM)
    parser.add_argument(
        "--scale",
        type=float,
        default=DEFAULT_SCALE,
        help="Factor de reescalado antes del OCR. Subelo (p. ej. 4) en "
        "capturas de baja resolucion, como las del movil.",
    )
    parser.add_argument(
        "--crop",
        nargs="?",
        const="dialogue",
        default=None,
        help="Recorta la region de texto antes del OCR: un preset "
        "(dialogue, profile, skills), 'bottom' o una tupla "
        "'izq,arriba,der,abajo'. Sin valor usa el preset 'dialogue'.",
    )
    parser.add_argument(
        "--no-join",
        action="store_true",
        help="Conserva los saltos de linea en lugar de unir en un parrafo.",
    )
    parser.add_argument(
        "--glossary",
        metavar="JSON",
        help="Glosario para construir el prompt de traduccion.",
    )
    parser.add_argument(
        "--prompt",
        action="store_true",
        help="Muestra tambien el prompt de traduccion.",
    )
    args = parser.parse_args(argv)

    crop = args.crop
    # Los presets y el alias se pasan tal cual; cualquier otra cadena se
    # interpreta como una tupla de ratios "izq,arriba,der,abajo".
    if isinstance(crop, str) and crop not in REGION_PRESETS and crop not in _REGION_ALIASES:
        try:
            crop = tuple(float(part) for part in crop.split(","))
        except ValueError:
            print("[error] --crop no valido.", file=sys.stderr)
            return 2

    glossary = None
    if args.glossary:
        try:
            with open(args.glossary, encoding="utf-8") as handle:
                glossary = json.load(handle)
        except (OSError, ValueError) as exc:
            print(f"[error] No se pudo leer el glosario: {exc}", file=sys.stderr)
            return 2

    exit_code = 0
    for image in args.images:
        print(f"=== {image} ===")
        try:
            if args.prompt:
                text, prompt = build_translation_prompt_from_image(
                    image,
                    glossary=glossary,
                    lang=args.lang,
                    psm=args.psm,
                    scale=args.scale,
                    join_lines=not args.no_join,
                    crop=crop,
                )
                print(text)
                print("--- PROMPT ---")
                print(prompt)
            else:
                print(
                    read_text_from_image(
                        image,
                        lang=args.lang,
                        psm=args.psm,
                        scale=args.scale,
                        join_lines=not args.no_join,
                        crop=crop,
                    )
                )
        except OcrError as exc:
            print(f"[error] {exc}", file=sys.stderr)
            exit_code = 1

    return exit_code


if __name__ == "__main__":
    sys.exit(main())
