#!/usr/bin/env python3
"""Genera el glosario FGO de ChaldeaTranslator a partir de los exports de Atlas Academy.

Atlas Academy (https://atlasacademy.io) publica volcados JSON del contenido de
Fate/Grand Order. Este script descarga los catálogos por región (JP con los
nombres japoneses que aparecen en pantalla y NA con los nombres oficiales en
inglés), los empareja por identificador y produce entradas de glosario con
`source` = [nombre JP, nombre EN] y `target` = español.

Reglas de traducción:
  * Servants: son nombres propios (p. ej. «アルトリア・ペンドラゴン» → «Artoria
    Pendragon»). Se conserva el nombre oficial.
  * Resto del catálogo (Craft Essences, objetos, materiales, Command Codes y
    Mystic Codes): se traducen al español. Primero con el diccionario curado
    (DICTIONARY) y las reglas por patrón; lo que no cubren se traduce por MT
    (Google Translate) aplicando una lista de términos protegidos que evita
    romper nombres canónicos (p. ej. «Caster», «Chaldea»). Las traducciones se
    cachean en tools/atlas_translation_cache.json para que las regeneraciones
    sean deterministas y no dependan de la red.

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
import re
import sys
import urllib.parse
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
# Los Servants son personas (históricas/mitológicas), así que no se traduce su
# nombre; el resto del catálogo sí se traduce al español.
PROPER_NOUN_CATEGORIES = {"servant"}

# MT: endpoint público de Google Translate y caché de traducciones
# (clave «lang:texto» → español) para regeneraciones deterministas y sin red.
MT_ENDPOINT = "https://translate.googleapis.com/translate_a/single"
MT_CACHE_PATH = PROJECT_ROOT / "tools" / "atlas_translation_cache.json"

# Términos canónicos que la MT no debe alterar: se sustituyen por centinelas
# antes de traducir y se restauran con su forma oficial en español. Las claves se
# comparan sin distinguir mayúsculas y se aplican de la más larga a la más corta.
MT_PROTECTIONS = {
    # Sistemas y conceptos de juego
    "command spell": "Hechizo de Mando",
    "command code": "Código de Comando",
    "mystic code": "Código Místico",
    "craft essence": "Esencia de Arte",
    "noble phantasm": "Phantasm Noble",
    "saint quartz": "Cuarzo Sagrado",
    "holy grail": "Santo Grial",
    "spiritron dress": "Vestido de Espíritu",
    "spirit origin": "Origen Espiritual",
    "mana prism": "Prisma de Maná",
    "rare prism": "Prisma Raro",
    "summon ticket": "Ticket de Invocación",
    "bond level": "Nivel de Vínculo",
    "grail": "Cáliz",
    "servant": "Servant",
    "chaldea": "Chaldea",
    "chaldeas": "Chaldeas",
    "master": "Master",
    "lucky beast": "Lucky Beast",
    # Clases de Servant (nombres propios, se conservan tal cual)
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
    "shielder": "Shielder",
    "beast": "Beast",
    # Mismos términos canónicos en japonés (para los nombres que solo existen en
    # JP, sin nombre oficial en inglés).
    "カルデア": "Chaldea",
    "カルデアス": "Chaldeas",
    "サーヴァント": "Servant",
    "マスター": "Master",
    "セイバー": "Saber",
    "アーチャー": "Archer",
    "ランサー": "Lancer",
    "ライダー": "Rider",
    "キャスター": "Caster",
    "アサシン": "Assassin",
    "バーサーカー": "Berserker",
    "ルーラー": "Ruler",
    "アヴェンジャー": "Avenger",
    "アルターエゴ": "Alter Ego",
    "ムーンキャンサー": "Moon Cancer",
    "フォーリナー": "Foreigner",
    "プリテンダー": "Pretender",
    "シールダー": "Shielder",
}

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
# Se aplican después de la coincidencia exacta del DICTIONARY y antes de la MT.
# Solo se usan cuando la traducción es predecible y fiel; nunca inventan nombres.
_TICKET_MONTH = re.compile(r"^exchange ticket \(([A-Za-z]{3}) (\d{4})\)$")
_DL_TICKET = re.compile(r"^(\d+) million downloads ticket$")
_DL_CELEBRATION = re.compile(r"^(\d+) mil{1,2} ?dl celebration ticket \((.+)\)$", re.IGNORECASE)
_DL_CELEBRATION2 = re.compile(
    r"^(\d+) million downloads(?: worldwide)? celebration ticket$", re.IGNORECASE
)
_CLASS_PIECE = re.compile(r"^(" + "|".join(SERVANT_CLASSES) + r") piece$")
_CLASS_MONUMENT = re.compile(r"^(" + "|".join(SERVANT_CLASSES) + r") monument$")
_CLASS_SEAL = re.compile(r"^seal of (" + "|".join(SERVANT_CLASSES) + r")$")
_GEM = re.compile(r"^gem of (" + "|".join(SERVANT_CLASSES) + r")$")
_MAGIC_GEM = re.compile(r"^magic gem of (" + "|".join(SERVANT_CLASSES) + r")$")
_SECRET_GEM = re.compile(r"^secret gem of (" + "|".join(SERVANT_CLASSES) + r")$")
_CHOCO_COIN = re.compile(r"^choco coin of (" + "|".join(SERVANT_CLASSES) + r"|all)$")
_CHOCO_MOLD = re.compile(r"^chocolate mold: (" + "|".join(SERVANT_CLASSES) + r")$")
_CLASS_BADGE = re.compile(r"^(bronze|silver|gold) (" + "|".join(SERVANT_CLASSES) + r") badge$")
_HERO_ITEM = re.compile(r"^hero's (sword|lance|bow|shield|mantle)$")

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


def load_json_cache(path: Path) -> dict:
    if path.is_file():
        try:
            return json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return {}
    return {}


_CJK = re.compile(r"[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff]")
_SENTINEL = re.compile("\ue000(\\d+)\ue001")


def looks_japanese(text: str) -> bool:
    return bool(_CJK.search(text))


def apply_protections(text: str, protections: dict, compiled=None) -> tuple:
    """Sustituye los términos protegidos por centinelas antes de la MT.

    `compiled` permite reutilizar un patrón combinado ya construido (mucho más
    rápido cuando el diccionario de protecciones tiene cientos de entradas).
    """
    if compiled is None:
        compiled = compile_protections(protections)
    pattern, mapping = compiled
    restored: list = []

    def _replace(match):
        restored.append(mapping[match.group(0).lower()])
        return f"\ue000{len(restored) - 1}\ue001"

    return pattern.sub(_replace, text), restored


def compile_protections(protections: dict):
    """Compila todas las protecciones en un único patrón alternado."""
    phrases = sorted(protections, key=len, reverse=True)
    mapping = {phrase.lower(): protections[phrase] for phrase in phrases}
    alternation = "|".join(re.escape(phrase) for phrase in phrases)
    pattern = re.compile(
        r"(?<![0-9A-Za-z])(?:" + alternation + r")(?![0-9A-Za-z])", re.IGNORECASE
    )
    return pattern, mapping


def restore_protections(text: str, restored: list) -> str:
    return _SENTINEL.sub(lambda match: restored[int(match.group(1))], text)


def tidy_translation(text: str) -> str:
    """Da formato de nombre al resultado de la MT: mayúscula inicial y tras «: »."""
    text = (text or "").strip()
    if not text:
        return text
    text = text[0].upper() + text[1:]
    return re.sub(r"(:\s+)(\w)", lambda match: match.group(1) + match.group(2).upper(), text)


class AtlasNameTranslator:
    """Traduce los nombres del catálogo de Atlas al español.

    Orden: diccionario curado → reglas por patrón → traducción automática (MT)
    con protección de términos canónicos. Los resultados de la MT se cachean para
    que las regeneraciones sean deterministas y no vuelvan a depender de la red.
    """

    BATCH = 25

    def __init__(self, cache_path: Path):
        self.cache_path = cache_path
        self.cache = load_json_cache(cache_path)
        self.protections = dict(MT_PROTECTIONS)
        self._compiled = None

    def protect(self, name: str) -> None:
        name = (name or "").strip()
        if name:
            self.protections[name] = name
            self._compiled = None

    def _protections(self):
        if self._compiled is None:
            self._compiled = compile_protections(self.protections)
        return self._compiled

    @staticmethod
    def fixed(name: str) -> str | None:
        stripped = (name or "").strip()
        if stripped.lower() in DICTIONARY:
            return DICTIONARY[stripped.lower()]
        return apply_pattern(stripped)

    @staticmethod
    def lang_of(text: str) -> str:
        return "ja" if looks_japanese(text) else "en"

    def _key(self, lang: str, text: str) -> str:
        return f"{lang}:{text}"

    def get(self, lang: str, text: str) -> str | None:
        return self.cache.get(self._key(lang, text))

    def has(self, lang: str, text: str) -> bool:
        return self._key(lang, text) in self.cache

    def _request(self, text: str, lang: str) -> str | None:
        query = urllib.parse.urlencode(
            [("client", "gtx"), ("sl", lang), ("tl", "es"), ("dt", "t"), ("q", text)]
        )
        request = urllib.request.Request(
            f"{MT_ENDPOINT}?{query}", headers={"User-Agent": "Mozilla/5.0"}
        )
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                payload = json.loads(response.read().decode("utf-8"))
        except (OSError, ValueError) as exc:
            print(f"  aviso: fallo la MT ({exc})", file=sys.stderr)
            return None
        return "".join(segment[0] for segment in payload[0] if segment and segment[0])

    def _translate_one(self, text: str, lang: str) -> None:
        masked, restored = apply_protections(text, self.protections, self._protections())
        translated = self._request(masked, lang)
        value = tidy_translation(restore_protections(translated, restored)) if translated else ""
        self.cache[self._key(lang, text)] = value or text

    def ensure(self, texts, lang: str) -> None:
        """Traduce y cachea los textos pendientes, en lotes separados por saltos
        de línea (la MT los conserva, lo que permite alinear la respuesta)."""
        pending = sorted(text for text in texts if not self.has(lang, text))
        compiled = self._protections()
        for start in range(0, len(pending), self.BATCH):
            chunk = pending[start : start + self.BATCH]
            masked_lines, restores = [], []
            for text in chunk:
                masked, restored = apply_protections(text, self.protections, compiled)
                masked_lines.append(masked)
                restores.append(restored)
            translated = self._request("\n".join(masked_lines), lang)
            lines = translated.split("\n") if translated is not None else None
            if lines is None or len(lines) != len(chunk):
                # La MT alteró los saltos de línea: traducir de una en una.
                for text in chunk:
                    self._translate_one(text, lang)
                continue
            for text, line, restored in zip(chunk, lines, restores):
                value = tidy_translation(restore_protections(line, restored))
                self.cache[self._key(lang, text)] = value or text
            if (start // self.BATCH) % 10 == 9:
                self.save()

    def save(self) -> None:
        self.cache_path.parent.mkdir(parents=True, exist_ok=True)
        self.cache_path.write_text(
            json.dumps(self.cache, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
        )


def build_terms(cache_dir: Path, translator: AtlasNameTranslator) -> list:
    collected = []
    seen_sources = set()
    for export, category, id_prefix in EXPORTS:
        jp_index = index_by_id(fetch_export("JP", export, cache_dir))
        na_index = index_by_id(fetch_export("NA", export, cache_dir))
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
            collected.append(
                {
                    "id": f"{id_prefix}_{identifier}",
                    "category": category,
                    "source": sources,
                    "mode": "fixed",
                    "confidence": "atlas",
                    "scope": "community",
                }
            )

    # Los nombres de los Servants son nombres propios: se protegen para que la MT
    # no los deforme al traducir Craft Essences u otros textos que los citen.
    for term in collected:
        if term["category"] in PROPER_NOUN_CATEGORIES:
            for name in term["source"]:
                translator.protect(name)

    # Resolver el destino: nombre propio oficial o traducción (curada/patrón/MT).
    pending_by_lang: dict = {}
    for term in collected:
        raw = term["source"][-1]
        if term["category"] in PROPER_NOUN_CATEGORIES:
            term["target"] = raw
            continue
        fixed = translator.fixed(raw)
        if fixed is not None:
            term["target"] = fixed
            continue
        pending_by_lang.setdefault(translator.lang_of(raw), set()).add(raw)

    translated_count = 0
    for lang, texts in pending_by_lang.items():
        before = sum(1 for text in texts if translator.has(lang, text))
        translator.ensure(texts, lang)
        translated_count += len(texts) - before

    for term in collected:
        if term.get("target"):
            continue
        raw = term["source"][-1]
        term["target"] = translator.get(translator.lang_of(raw), raw) or raw

    from collections import Counter

    for category, amount in Counter(t["category"] for t in collected).items():
        print(f"  {category}: {amount} términos", file=sys.stderr)
    print(f"  MT nuevas: {translated_count} traducciones por red", file=sys.stderr)
    return collected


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
                "Los nombres de los Servants conservan su forma oficial; el resto "
                "del catálogo (Craft Essences, objetos, códigos) está traducido al "
                "español con diccionario curado, reglas por patrón y MT protegida."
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
            "version": "2.2.0",
            "language": "es-419",
            "total_terms": total,
            "description": (
                "Glosario modular canon de Fate y Fate/Grand Order ampliado con el "
                "catálogo completo de Atlas Academy (Servants, Craft Essences, "
                "objetos, materiales, Command Codes y Mystic Codes) traducido al "
                "español: los nombres de los Servants conservan su forma oficial y "
                "el resto usa diccionario curado, reglas por patrón y MT protegida. "
                "Incluye los capítulos de la historia principal (Partes 1.0, 1.5 y "
                "2.0 y Ordeal Call) con destino en español."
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

    translator = AtlasNameTranslator(MT_CACHE_PATH)
    terms = build_terms(cache_dir, translator)
    translator.save()
    if not terms:
        print("No se generó ningún término; abortando sin reescribir el glosario.", file=sys.stderr)
        return 1
    write_module(terms)
    total = merge_into_aggregate(terms)
    print(f"Términos nuevos: {len(terms)} · total agregado: {total}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
