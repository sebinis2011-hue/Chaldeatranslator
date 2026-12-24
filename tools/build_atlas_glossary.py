#!/usr/bin/env python3
"""Genera el glosario FGO de ChaldeaTranslator a partir de los exports de Atlas Academy.

Atlas Academy (https://atlasacademy.io) publica volcados JSON del contenido de
Fate/Grand Order. Este script descarga los catálogos por región (JP con los
nombres japoneses que aparecen en pantalla y NA con los nombres oficiales en
inglés), los empareja por identificador y produce entradas de glosario con
`source` = [nombre JP, nombre EN] y `target` = español.

Reglas de traducción:
  * Servants y Craft Essences: son nombres propios (p. ej. «アルトリア・ペンドラゴン»
    → «Artoria Pendragon»). Se conserva el nombre oficial, que es también su
    forma en español.
  * Objetos, materiales, Command Codes y Mystic Codes: se traducen al español con
    un diccionario curado (DICTIONARY). Lo que no está en el diccionario cae a su
    nombre oficial en inglés, nunca a una traducción inventada.

Salida:
  * glossary/modules/fgo_atlas_catalog.json  (módulo generado)
  * glossary/fate.json                       (agregado canónico + catálogo)
  * app/src/main/assets/glossary/fate.json   (copia que consume la app)

Uso:
  python3 tools/build_atlas_glossary.py            # descarga y regenera todo
  python3 tools/build_atlas_glossary.py --cache /tmp/atlas
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.request
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
CURATED_PATH = PROJECT_ROOT / "glossary" / "fate.json"
MODULE_PATH = PROJECT_ROOT / "glossary" / "modules" / "fgo_atlas_catalog.json"
ASSET_PATH = PROJECT_ROOT / "app" / "src" / "main" / "assets" / "glossary" / "fate.json"

ATLAS_BASE = "https://api.atlasacademy.io/export/{region}/{file}.json"

# (export, categoría, prefijo de id) por región.
EXPORTS = [
    ("nice_servant", "servant", "atlas_servant"),
    ("nice_equip", "craft_essence", "atlas_equip"),
    ("nice_item", "item", "atlas_item"),
    ("nice_command_code", "command_code", "atlas_command_code"),
    ("nice_mystic_code", "mystic_code", "atlas_mystic_code"),
]

# Categorías cuyos nombres son nombres propios: se conserva el nombre oficial.
PROPER_NOUN_CATEGORIES = {"servant", "craft_essence"}

# Diccionario curado EN -> ES para objetos, materiales y sistemas. Se aplica como
# coincidencia exacta (sin distinguir mayúsculas) antes de caer al nombre inglés.
DICTIONARY = {
    # Recursos base
    "qp": "QP",
    "saint quartz": "Cuarzo Sagrado",
    "paid saint quartz": "Cuarzo Sagrado de Pago",
    "free saint quartz": "Cuarzo Sagrado Gratuito",
    "mana prism": "Prisma de Maná",
    "rare prism": "Prisma Raro",
    "friend point": "Punto de Amistad",
    "friend points": "Puntos de Amistad",
    "summon ticket": "Ticket de Invocación",
    "sq fragment": "Fragmento de Cuarzo Sagrado",
    "unregistered spirit origin": "Origen Espiritual No Registrado",
    "grail": "Cáliz",
    "holy grail": "Santo Grial",
    "crystallized lore": "Saber Cristalizado",
    "lore": "Saber Cristalizado",
    "statue": "Estatua",
    "monument": "Monumento",
    "piece": "Fragmento",
    "gem": "Gema",
    "magic gem": "Gema Mágica",
    "secret gem": "Gema Secreta",
    # Frutas / AP
    "golden fruit": "Fruto Dorado",
    "silver fruit": "Fruto Plateado",
    "bronze fruit": "Fruto de Bronce",
    "golden apple": "Manzana Dorada",
    "silver apple": "Manzana Plateada",
    "bronze apple": "Manzana de Bronce",
    "storm pod": "Vaina de Tormenta",
    "blue apple": "Manzana Azul",
    "pure prism": "Prisma Puro",
    # Embers / EXP
    "ember of wisdom": "Brasa de Sabiduría",
    "blaze of wisdom": "Llama de Sabiduría",
    "light of wisdom": "Luz de Sabiduría",
    "star of wisdom": "Estrella de Sabiduría",
    "grand ember": "Brasa Superior",
    "blaze": "Llama",
    "ember": "Brasa",
    # Materiales de mejora (ascensión/skills)
    "proof of hero": "Prueba de Héroe",
    "void's dust": "Polvo del Vacío",
    "void dust": "Polvo del Vacío",
    "dragon fang": "Colmillo de Dragón",
    "hero's proof": "Prueba de Héroe",
    "ghost lantern": "Linterna Fantasma",
    "phoenix feather": "Pluma de Fénix",
    "serpent jewel": "Joya de Serpiente",
    "eternal gear": "Engranaje Eterno",
    "forbidden page": "Página Prohibida",
    "octuplet crystals": "Cristales Óctuples",
    "octuplet crystal": "Cristal Óctuple",
    "homunculus baby": "Bebé Homúnculo",
    "great knight medal": "Medalla de Gran Caballero",
    "knight medal": "Medalla de Caballero",
    "shell of reminiscence": "Concha del Recuerdo",
    "shell of remembrance": "Concha del Recuerdo",
    "stinger of certain death": "Aguijón de la Muerte Segura",
    "evil bone": "Hueso Maldito",
    "meteor horseshoe": "Herradura de Meteorito",
    "claw of chaos": "Garra del Caos",
    "heart of the foreign god": "Corazón del Dios Exterior",
    "heart of a foreign god": "Corazón del Dios Exterior",
    "tearstone of blood": "Lágrima de Sangre",
    "tearstone": "Lágrima",
    "primordial lantern": "Linterna Primordial",
    "spirit root": "Raíz Espiritual",
    "scarab of wisdom": "Escarabajo de la Sabiduría",
    "cursed beast gallstone": "Cálculo Biliar de Bestia Maldita",
    "lamp of evil-sealing": "Lámpara del Sellado del Mal",
    "black beast grease": "Grasa de Bestia Negra",
    "mysterious substance": "Sustancia Misteriosa",
    "mystic spinal fluid": "Líquido Espinal Místico",
    "spinal fluid": "Líquido Espinal",
    "crown of the star": "Corona de la Estrella",
    "stake of purgatory": "Estaca del Purgatorio",
    "star fragment": "Fragmento de Estrella",
    "divine wine": "Vino Divino",
    "sun's scales": "Escamas del Sol",
    "sun scales": "Escamas del Sol",
    "rainbow thread": "Hilo Arcoíris",
    "egg of truth": "Huevo de la Verdad",
    "refined thread": "Hilo Refinado",
    "alchemy stone": "Piedra de Alquimia",
    "dragon's reverse scale": "Escama Inversa de Dragón",
    "scar of a hero": "Cicatriz de un Héroe",
    "hey god": "Hey God",
    "snowflake of reflection": "Copo de Reflexión",
    "flame of the forest": "Llama del Bosque",
    "iron stake": "Estaca de Hierro",
    "fool's chain": "Cadena del Necio",
    "golden horn": "Cuerno Dorado",
    "conquistador's crystal": "Cristal del Conquistador",
    "fairy scales": "Escamas de Hada",
    "fairy's blessing": "Bendición de Hada",
    "eternal ice": "Hielo Eterno",
    "small bell of absolution": "Pequeña Campana de Absolución",
    "dust of the void": "Polvo del Vacío",
    # Clases (Servant)
    "saber": "Saber",
    "archer": "Archer",
    "lancer": "Lancer",
    "rider": "Rider",
    "caster": "Caster",
    "assassin": "Assassin",
    "berserker": "Berserker",
    "ruler": "Ruler",
    "avenger": "Avenger",
    "alter ego": "Alter Ego",
    "moon cancer": "Moon Cancer",
    "foreigner": "Foreigner",
    "pretender": "Pretender",
    "beast": "Beast",
    "shielder": "Shielder",
    "beast i": "Beast I",
    "beast ii": "Beast II",
    "beast iii": "Beast III",
    "beast iv": "Beast IV",
    # Sistemas / interfaz
    "command spell": "Hechizo de Mando",
    "command code": "Código de Comando",
    "mystic code": "Código Místico",
    "craft essence": "Esencia de Arte",
    "noble phantasm": "Phantasm Noble",
    "bond level": "Nivel de Vínculo",
    "bond point": "Punto de Vínculo",
    "ascension": "Ascensión",
    "master level": "Nivel de Master",
    "ap": "PA",
    "exp": "EXP",
    "ce": "EA",
    "np": "PN",
    "grail ascend": "Ascensión de Cáliz",
    "palingenesis": "Palingenesia",
    "strengthening quest": "Misión de Fortalecimiento",
    "interlude": "Interludio",
    "free quest": "Misión Libre",
    "main quest": "Misión Principal",
    "daily quest": "Misión Diaria",
    "emblem": "Emblema",
    "event item": "Objeto de Evento",
    "shop": "Tienda",
    "mana": "Maná",
    # Éter/otros
    "spiritron dress": "Vestido de Espíritu",
    "costume": "Disfraz",
    "command card": "Carta de Comando",
    "card": "Carta",
    "status": "Estado",
    "critical star": "Estrella Crítica",
    "overcharge": "Sobrecarga",
    "additional damage": "Daño Adicional",
    "login bonus": "Bono de Inicio de Sesión",
    "total login bonus": "Bono Total de Inicio de Sesión",
    "present box": "Caja de Regalos",
    "gift": "Regalo",
    # Materiales estándar de ascensión/habilidades (Partes 1.0, 1.4 y 2.0)
    "seed of yggdrasil": "Semilla de Yggdrasil",
    "warhorse's young horn": "Joven Cuerno de Corcel",
    "warhorse young horn": "Joven Cuerno de Corcel",
    "deadly poisonous needle": "Aguja Venenosa Mortal",
    "primordial lanugo": "Lanugo Primordial",
    "mysterious divine wine": "Vino Divino Misterioso",
    "refined magatama": "Magatama Refinado",
    "stake of wailing night": "Estaca de la Noche de Lamentos",
    "mystic gunpowder": "Pólvora Mística",
    "aurora steel": "Acero de Aurora",
    "giant's ring": "Anillo de Gigante",
    "soundless bell": "Campana Silenciosa",
    "reactor core of dawn": "Núcleo de Reactor del Amanecer",
    "tsukumo mirror": "Espejo Tsukumo",
    "arrowhead of malice": "Punta de Flecha de Malicia",
    "crown of silvery light": "Corona de Luz Plateada",
    "fragment of a twinkling star": "Fragmento de Estrella Centelleante",
    "divine leyline spiritron": "Espiritrón de Línea Ley Divina",
    "fruit of eternity": "Fruto de la Eternidad",
    "ball of rainbow thread": "Bola de Hilo Arcoíris",
    "flaming oni lantern plant": "Planta Linterna Oni Ardiente",
    "scale of fantasy": "Escama de Fantasía",
    "ceremonial sword of twilight": "Espada Ceremonial del Crepúsculo",
    "ash of remembrance": "Ceniza del Recuerdo",
    "solar hide": "Piel Solar",
    "obsidian blade": "Hoja de Obsidiana",
    "remnants of madness": "Restos de Locura",
    "ether converger": "Convergente de Éter",
    "flower of the end": "Flor del Fin",
    "golden cauldron": "Caldero Dorado",
    "universal cube": "Cubo Universal",
    "moonlight core": "Núcleo de Luz de Luna",
    "tear of the holy grail": "Lágrima del Santo Grial",
    "lantern of chaldea": "Linterna de Chaldea",
    "beast's footprint": "Huella de Bestia",
    "sand of starlight": "Arena de Luz Estelar",
    "leaf of evocation": "Hoja de Evocación",
    "presidential badge": "Insignia Presidencial",
    "bronze sapling": "Retoño de Bronce",
    "bronzed cobalt fruit": "Fruto de Cobalto Bronceado",
    "golden skull": "Cráneo Dorado",
    "mini ribbon": "Cinta Pequeña",
    "silver bell": "Campana de Plata",
    "gold star": "Estrella Dorada",
    "vacuum tube": "Tubo de Vacío",
    "all-purpose lens": "Lente Multiusos",
    "transistor": "Transistor",
    "hidden key": "Llave Oculta",
    "black cat figurine": "Figurilla de Gato Negro",
    "strawberry ice cream": "Helado de Fresa",
    "mineral water": "Agua Mineral",
    "sharp knife": "Cuchillo Afilado",
    "sea fiend's appendage": "Apéndice de Demonio Marino",
    "sorcery ore fragment": "Fragmento de Mineral de Hechicería",
    "treasure chalice": "Cáliz del Tesoro",
    "crystal ball": "Bola de Cristal",
    "golden rice ball": "Bola de Arroz Dorada",
    "oni gourd": "Calabaza Oni",
    "rice ball of power": "Bola de Arroz del Poder",
    "divine pill": "Píldora Divina",
    "immortal peach": "Melocotón de la Inmortalidad",
    "pork bun": "Pan de Cerdo",
    "talisman of merits": "Talismán de Méritos",
    "grand lotus": "Loto Grandioso",
    "orb of merits": "Orbe de Méritos",
    "dumpling of courage": "Empanadilla del Valor",
    "golden dumpling": "Empanadilla Dorada",
    "roll of brocade": "Rollo de Brocado",
    "dragon palace coral": "Coral del Palacio del Dragón",
    "swift dog bean": "Haba del Perro Veloz",
    "wise monkey bean": "Haba del Mono Sabio",
    "tough pheasant bean": "Haba del Faisán Fuerte",
    "fresh water": "Agua Dulce",
    "food": "Comida",
    "lumber": "Madera",
    "stone": "Piedra",
    "iron": "Hierro",
    "oil": "Aceite",
    "cement": "Cemento",
    "fruitcake": "Pastel de Frutas",
    "shortcake": "Pastel Corto",
    "cheesecake": "Tarta de Queso",
    "silver exchange ticket": "Ticket de Canje de Plata",
    "gold dust": "Polvo de Oro",
    "gold leaf sun fan": "Abanico Solar de Hoja de Oro",
    "junk parts": "Piezas de Desecho",
    "titanium plate": "Placa de Titanio",
    "instant noodles": "Fideos Instantáneos",
    "critical star spoon": "Cuchara de Estrella Crítica",
    "morning star": "Lucero del Alba",
    "fancy sugar": "Azúcar Fino",
    "mystic milk": "Leche Mística",
    "flavor boost": "Refuerzo de Sabor",
    "pure white rose": "Rosa Blanco Puro",
    "bar of gold": "Lingote de Oro",
    "skull corn": "Maíz Calavera",
    "big diamond": "Diamante Grande",
    "god feather": "Pluma Divina",
    "god harp": "Arpa Divina",
    "god arrow": "Flecha Divina",
    "god cartridge": "Cartucho Divino",
    "genius egg": "Huevo del Genio",
    "medjed plush": "Peluche de Medjed",
    "candied fruit": "Fruta Confitada",
    "sweet egg": "Huevo Dulce",
    "rich butter": "Mantequilla Rica",
    "tree spoon": "Cuchara de Madera",
    "cacao chips": "Trozos de Cacao",
    "bitter powder": "Polvo Amargo",
    "intellectual paper": "Papel Intelectual",
    "cool binder": "Carpeta Refrigerante",
    "smart pen": "Pluma Inteligente",
    "space fries": "Patatas Espaciales",
    "galaxy dog": "Perro Galáctico",
    "meteor burger": "Hamburguesa de Meteorito",
    "cosmic medallion": "Medallón Cósmico",
    "mystical ivy": "Hiedra Mística",
    "multipurpose rock": "Roca Multiusos",
    "magical wood": "Madera Mágica",
    "lucky rice balls": "Bolas de Arroz de la Suerte",
    "chompy meal": "Comida Chompy",
    "rope toy": "Juguete de Cuerda",
    "rolly ball": "Pelota Rodante",
    "aurora frappé": "Frappé de Aurora",
    "arctic snow globe": "Esfera de Nieve Ártica",
    "valkyrie ears": "Orejas de Valquiria",
    "valkyrie beret": "Boina de Valquiria",
    "tropical nuts": "Frutos Tropicales Secos",
    "kona beans": "Granos de Kona",
    "primal energy drink": "Bebida Energética Primigenia",
    "brainy curry": "Curry Intelectual",
    "emotional steak": "Filete Emocional",
    "ramune ice pop": "Paleta de Ramune",
    "platypus cookie": "Galleta de Ornitorrinco",
    "koala hugger": "Abrazador de Koalas",
    "imagawayaki": "Imagawayaki",
    "rich dates": "Dátiles Ricos",
    "luxury camel": "Camello de Lujo",
    "golden pot": "Olla Dorada",
    "big candy": "Caramelo Grande",
    "big cookie": "Galleta Grande",
    "big cake": "Pastel Grande",
    "design notebook": "Cuaderno de Diseño",
    "guide rope": "Cuerda Guía",
    "decorative paint": "Pintura Decorativa",
    "king tut meal": "Comida de Tutankamón",
    "craft stone": "Piedra de Artesanía",
    "craft wood": "Madera de Artesanía",
    "craft metal": "Metal de Artesanía",
    "support tool": "Herramienta de Apoyo",
    "miner's helmet": "Casco de Minero",
    "holly plate": "Plato de Acebo",
    "merry fork": "Tenedor Alegre",
    "black cat teacup": "Taza de Té de Gato Negro",
    "christmas pointe shoes": "Zapatillas de Ballet Navideñas",
    "ballet ticket": "Ticket de Ballet",
    "santa hugo": "Santa Hugo",
    "honnoji point": "Punto de Honnoji",
    "altrium": "Altrium",
    "saint quartz fragment": "Fragmento de Cuarzo Sagrado",
    "servant": "Servant",
    "quest clear reward qp": "QP de Recompensa por Completar Misión",
}

# Abreviaturas de mes presentes en los nombres de tickets de canje.
MONTH_ES = {
    "JAN": "ENE", "FEB": "FEB", "MAR": "MAR", "APR": "ABR", "MAY": "MAY",
    "JUN": "JUN", "JUL": "JUL", "AUG": "AGO", "SEP": "SEP", "OCT": "OCT",
    "NOV": "NOV", "DEC": "DIC",
}

# Clases de Servant, usadas por las reglas por patrón.
SERVANT_CLASSES = {
    "saber": "Saber",
    "archer": "Archer",
    "lancer": "Lancer",
    "rider": "Rider",
    "caster": "Caster",
    "assassin": "Assassin",
    "berserker": "Berserker",
}

# Reglas por patrón (regex sobre el nombre en inglés -> plantilla en español).
# Se aplican después de la coincidencia exacta del DICTIONARY y antes del
# fallback al nombre oficial en inglés. Solo se usan cuando la traducción es
# predecible y fiel; nunca inventan nombres propios.
import re as _re

_TICKET_MONTH = _re.compile(r"^exchange ticket \(([A-Za-z]{3}) (\d{4})\)$")
_DL_TICKET = _re.compile(r"^(\d+) million downloads ticket$")
_DL_CELEBRATION = _re.compile(r"^(\d+) mil{1,2} ?dl celebration ticket \((.+)\)$", _re.IGNORECASE)
_DL_CELEBRATION2 = _re.compile(
    r"^(\d+) million downloads(?: worldwide)? celebration ticket$", _re.IGNORECASE
)
_CLASS_PIECE = _re.compile(r"^(" + "|".join(SERVANT_CLASSES) + r") piece$")
_CLASS_MONUMENT = _re.compile(r"^(" + "|".join(SERVANT_CLASSES) + r") monument$")
_CLASS_SEAL = _re.compile(r"^seal of (" + "|".join(SERVANT_CLASSES) + r")$")
_GEM = _re.compile(r"^gem of (" + "|".join(SERVANT_CLASSES) + r")$")
_MAGIC_GEM = _re.compile(r"^magic gem of (" + "|".join(SERVANT_CLASSES) + r")$")
_SECRET_GEM = _re.compile(r"^secret gem of (" + "|".join(SERVANT_CLASSES) + r")$")
_CHOCO_COIN = _re.compile(r"^choco coin of (" + "|".join(SERVANT_CLASSES) + r"|all)$")
_CHOCO_MOLD = _re.compile(r"^chocolate mold: (" + "|".join(SERVANT_CLASSES) + r")$")
_CLASS_BADGE = _re.compile(r"^(bronze|silver|gold) (" + "|".join(SERVANT_CLASSES) + r") badge$")
_HERO_ITEM = _re.compile(r"^hero's (sword|lance|bow|shield|mantle)$")

_BADGE_COLOR = {"bronze": "de Bronce", "silver": "de Plata", "gold": "de Oro"}
_HERO_NOUN = {
    "sword": "Espada", "lance": "Lanza", "bow": "Arco",
    "shield": "Escudo", "mantle": "Manto",
}


def apply_pattern(name: str) -> str | None:
    """Traduce nombres predecibles por patrón; devuelve None si no encaja."""
    lowered = name.strip().lower()

    match = _TICKET_MONTH.match(name.strip().lower())
    if match:
        month = MONTH_ES.get(match.group(1).upper(), match.group(1).upper())
        return f"Ticket de Canje ({month} {match.group(2)})"

    match = _DL_TICKET.match(lowered)
    if match:
        return f"Ticket de {match.group(1)} Millones de Descargas"

    match = _DL_CELEBRATION.match(lowered)
    if match:
        inner = match.group(2).strip()
        inner_es = DICTIONARY.get(inner.lower(), inner)
        return f"Ticket de Celebración por {match.group(1)} Millones de Descargas ({inner_es})"

    match = _DL_CELEBRATION2.match(lowered)
    if match:
        suffix = " (Mundial)" if "worldwide" in lowered else ""
        return f"Ticket de Celebración por {match.group(1)} Millones de Descargas{suffix}"

    match = _CLASS_PIECE.match(lowered)
    if match:
        return f"Fragmento de {SERVANT_CLASSES[match.group(1)]}"

    match = _CLASS_MONUMENT.match(lowered)
    if match:
        return f"Monumento de {SERVANT_CLASSES[match.group(1)]}"

    match = _CLASS_SEAL.match(lowered)
    if match:
        return f"Sello de {SERVANT_CLASSES[match.group(1)]}"

    match = _SECRET_GEM.match(lowered)
    if match:
        return f"Gema Secreta de {SERVANT_CLASSES[match.group(1)]}"

    match = _MAGIC_GEM.match(lowered)
    if match:
        return f"Gema Mágica de {SERVANT_CLASSES[match.group(1)]}"

    match = _GEM.match(lowered)
    if match:
        return f"Gema de {SERVANT_CLASSES[match.group(1)]}"

    match = _CHOCO_COIN.match(lowered)
    if match:
        key = match.group(1)
        label = "Todos" if key == "all" else SERVANT_CLASSES[key]
        return f"Moneda de Chocolate de {label}"

    match = _CHOCO_MOLD.match(lowered)
    if match:
        return f"Molde de Chocolate: {SERVANT_CLASSES[match.group(1)]}"

    match = _CLASS_BADGE.match(lowered)
    if match:
        return f"Insignia {_BADGE_COLOR[match.group(1)]} de {SERVANT_CLASSES[match.group(2)]}"

    match = _HERO_ITEM.match(lowered)
    if match:
        return f"{_HERO_NOUN[match.group(1)]} del Héroe"

    return None


def fetch_export(region: str, file: str, cache_dir: Path) -> list:
    cache_dir.mkdir(parents=True, exist_ok=True)
    target = cache_dir / f"{region}_{file}.json"
    if target.is_file() and target.stat().st_size > 0:
        return json.loads(target.read_text(encoding="utf-8"))
    url = ATLAS_BASE.format(region=region, file=file)
    print(f"  descargando {url}", file=sys.stderr)
    with urllib.request.urlopen(url, timeout=300) as response:
        payload = response.read()
    target.write_bytes(payload)
    return json.loads(payload)


def index_by_id(records: list) -> dict:
    indexed = {}
    for record in records:
        identifier = record.get("id")
        if identifier is None:
            continue
        indexed[identifier] = record
    return indexed


def translate_name(name: str) -> str:
    """Traduce un nombre descriptivo al español.

    Orden: coincidencia exacta en el DICTIONARY, luego reglas por patrón y, si
    nada encaja, se conserva el nombre oficial en inglés (nunca se inventa).
    """
    stripped = name.strip()
    key = stripped.lower()
    if key in DICTIONARY:
        return DICTIONARY[key]
    patterned = apply_pattern(stripped)
    if patterned is not None:
        return patterned
    return name


def build_terms(cache_dir: Path) -> list:
    terms = []
    seen_sources = set()
    for export, category, id_prefix in EXPORTS:
        jp_index = index_by_id(fetch_export("JP", export, cache_dir))
        na_index = index_by_id(fetch_export("NA", export, cache_dir))
        added = 0
        for identifier, jp_record in jp_index.items():
            jp_name = (jp_record.get("name") or "").strip()
            na_record = na_index.get(identifier)
            na_name = (na_record.get("name") or "").strip() if na_record else ""
            if not jp_name and not na_name:
                continue
            sources = [name for name in (jp_name, na_name) if name]
            # Sin duplicados por fuente principal.
            dedupe_key = (sources[0] if sources else "").lower()
            if not dedupe_key or dedupe_key in seen_sources:
                continue
            seen_sources.add(dedupe_key)
            if category in PROPER_NOUN_CATEGORIES:
                target = na_name or jp_name
            else:
                target = translate_name(na_name or jp_name)
            if not target:
                continue
            terms.append(
                {
                    "id": f"{id_prefix}_{identifier}",
                    "category": category,
                    "source": sources,
                    "target": target,
                    "mode": "fixed",
                    "confidence": "atlas",
                    "scope": "community",
                }
            )
            added += 1
        print(f"  {category}: {added} términos", file=sys.stderr)
    return terms


def load_curated() -> dict:
    return json.loads(CURATED_PATH.read_text(encoding="utf-8"))


def write_module(terms: list) -> None:
    module = {
        "metadata": {
            "name": "Chaldea Translator - Atlas Academy FGO Catalog",
            "version": "1.0.0",
            "language": "es-419",
            "source": "https://atlasacademy.io",
            "description": (
                "Catálogo generado desde los exports de Atlas Academy: Servants, "
                "Craft Essences, objetos/materiales, Command Codes y Mystic Codes. "
                "Los nombres propios conservan su forma oficial; los objetos y "
                "materiales se traducen al español con un diccionario curado."
            ),
        },
        "terms": terms,
    }
    MODULE_PATH.parent.mkdir(parents=True, exist_ok=True)
    MODULE_PATH.write_text(json.dumps(module, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def merge_into_aggregate(terms: list) -> int:
    curated = load_curated()
    curated_terms = [t for t in curated.get("terms", []) if not t.get("id", "").startswith("atlas_")]
    known_sources = {s.strip().lower() for t in curated_terms for s in t.get("source", [])}
    new_terms = [t for t in terms if t["source"][0].strip().lower() not in known_sources]
    merged_terms = curated_terms + new_terms
    total = len(merged_terms)
    metadata = dict(curated.get("metadata", {}))
    metadata.update(
        {
            "name": "Chaldea Translator - Fate Glossary",
            "version": "2.1.0",
            "language": "es-419",
            "total_terms": total,
            "description": (
                "Glosario modular canon de Fate y Fate/Grand Order ampliado con el "
                "catálogo completo de Atlas Academy (Servants, Craft Essences, "
                "objetos, materiales, Command Codes y Mystic Codes) con destino en "
                "español. Los nombres propios conservan su forma oficial. Incluye "
                "los capítulos de la historia principal (Partes 1.0, 1.5 y 2.0 y "
                "Ordeal Call) con destino en español."
            ),
        }
    )
    document = {
        "metadata": metadata,
        "rules": curated.get("rules", {}),
        "categories": curated.get("categories", {}),
        "terms": merged_terms,
    }
    serialized = json.dumps(document, ensure_ascii=False, indent=2) + "\n"
    CURATED_PATH.write_text(serialized, encoding="utf-8")
    ASSET_PATH.parent.mkdir(parents=True, exist_ok=True)
    ASSET_PATH.write_text(serialized, encoding="utf-8")
    return total


def main(argv: list) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--cache",
        default=os.environ.get("ATLAS_CACHE", "/tmp/chaldea-atlas"),
        help="Directorio de caché para los exports descargados.",
    )
    args = parser.parse_args(argv)
    cache_dir = Path(args.cache)

    terms = build_terms(cache_dir)
    if not terms:
        print("No se generó ningún término; abortando sin reescribir el glosario.", file=sys.stderr)
        return 1
    write_module(terms)
    total = merge_into_aggregate(terms)
    print(f"Términos nuevos: {len(terms)} · total agregado: {total}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
