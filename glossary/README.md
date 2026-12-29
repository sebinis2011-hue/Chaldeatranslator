# Módulos del glosario Fate

El archivo `fate.json` es el glosario agregado que consume la aplicación. Los archivos de `modules/` separan la terminología por dominio para facilitar revisión y ampliaciones.

## Política de canon

- `official_confirmed`: el término y el concepto aparecen en una fuente primaria oficial de Fate/Grand Order o TYPE-MOON.
- `community_confirmed`: el término proviene de la convención de traducción aprobada por la comunidad FGO hispana (por ejemplo, la guía de traducción del wiki en español) cuando no existe una localización oficial de Type-Moon al español.
- Los términos japoneses se conservan como fuente primaria; la forma inglesa se usa como alias cuando está respaldada por la localización oficial o el uso oficial del juego.
- Los vídeos oficiales se usan como corroboración y descubrimiento de vocabulario. Una transcripción automática no basta por sí sola para validar un término.
- Vídeos de fans, wikis comunitarias, teorías y fanfiction no son prueba de canon. Si una fuente secundaria ayuda a descubrir una palabra, se verifica después contra una fuente primaria.
- Las entradas ligadas a capítulos, revelaciones o identidades se separan en módulos con etiqueta de spoilers y no se incorporan a los módulos `spoiler_level: none`.
- Los términos ambiguos se mantienen contextuales. En particular, Mana (大源), Od (小源) y Magical Energy (魔力) son conceptos relacionados, pero no intercambiables.

## Fuentes primarias consultadas

- Glosario oficial del anime FGO Babylonia: https://anime.fate-go.jp/ep7-tv/special/word/
- Mundo oficial de FGO: https://www.fate-go.jp/world/1st/
- Sistema de combate oficial de FGO: https://www.fate-go.jp/howto/system.html
- Uso de Craft Essence: https://www.fate-go.jp/howto/craftessence.html
- Materiales oficiales de TYPE-MOON: https://typemoon.com/news/2024/7l_yus
- Vídeo oficial FGO «動画で分かる！Fate/Grand Order» (episodio 1): https://www.youtube.com/watch?v=0iXlhIbL5P0

## Versionado

- Glosario agregado curado: 2.0.0; catálogo Atlas: 3.0.0 (8.735 registros)
- Total de entradas: 234 (209 previas más los 25 términos de la convención de la comunidad FGO hispana en `modules/fgo_community_es.json`)
- `modules/fgo_community_es.json`: capa de convención de la comunidad FGO hispana (`canon_status: community_confirmed`). Registra solo lo que la comunidad SÍ traduce (Invocación/Summon, Ascensión/Ascension, Puntos de amistad/Friend Points, Puntos de vínculo/Bond Points, Habilidades anexables/Append Skills, Interludio/Interlude) y los efectos de estado confirmados (Aumento de ataque/defensa/daño, Regeneración de Sobrecarga de NP, Muerte-Instantánea, resistencias, etc.). El resto de nombres propios y rótulos del juego se conservan en inglés según esa misma convención.
- `modules/fgo_story_chapters.json`: rótulos de arco de los capítulos de la historia principal, con `canon_status: official_confirmed`, `spoiler_level: none`, `mode: contextual` y `confidence: medium`. Cubre la Parte 1.0 (Singularidades Fuyuki→Solomón, wars 100–108), la Parte 1.5 (Epic of Remnant, wars 201–204), la Parte 2.0 (Lostbelts, wars 300–311) y Ordeal Call (wars 400–405). Los nombres de capítulo provienen del `originalName`/`name` de Atlas Academy y se traducen al español (es-419) preservando los nombres propios de lugar.
- `modules/fgo_atlas_academy.json` y `app/src/main/assets/glossary/atlas_names.json`: catálogo Atlas 3.0.0 con 8.735 registros de nombres (arcos, capítulos, Servants, Craft Essences, Command Codes, Mystic Codes, objetos, eventos, Skills, pasivas y Noble Phantasms). El generador 3.0.0 extrae los nombres de Skills, pasivas y Noble Phantasms desde el export localizado JP usando solo id/name/originalName.
- `modules/fgo_atlas_locale_es.json`: capa de política de localización es-419 de las 8.735 entradas de Atlas (generada por `scripts/build_atlas_locale_es.py`). Cada entrada lleva `mode: preserve` (se conserva la forma inglesa oficial) o `mode: translate` (se traduce al español). Aplica la convención de la comunidad: se preservan Servants, Craft Essences, Command/Mystic Codes, objetos, eventos, Skills, Noble Phantasms, clases y rótulos; solo se traducen los capítulos/arcos de la historia principal.
- `scripts/contrast_glossary_atlas.py`: contraste continuo entre el glosario curado y el índice de Atlas. Verifica la integridad de la política de localización, detecta divergencias de traducción en términos `preserve`/`fixed` y revisa las excepciones de la comunidad. Devuelve código de salida distinto de cero ante inconsistencias (`--strict` también falla con avisos).
- El catálogo Atlas es un índice auxiliar de nombres JP/EN, no un diccionario de traducción completa ni una copia de toda la base de datos. Cubre los nombres públicos desde la Parte 1.0 (Fuyuki→Solomón) hasta Ordeal Call, incluyendo los eventos publicados en NA y JP. Los eventos JP usan el export localizado (`name` = inglés oficial, `originalName` = japonés) y aportan el alias EN.
- No incluye perfiles, descripciones, funciones, buffs, diálogos, scripts ni texto de historia. Las exportaciones completas de Atlas pueden contener lore y datos argumentales que no se deben empaquetar como terminología spoiler-free.
- `glossary/fate.json` conserva el glosario curado de 234 términos. El catálogo de nombres Atlas se mantiene separado para no convertir miles de nombres en reglas obligatorias de traducción.
- El catálogo no contiene perfiles ni texto argumental, pero los nombres JP-only de eventos y capítulos pueden revelar contenido de la versión japonesa. Por eso no debe describirse como absolutamente libre de spoilers.


## Licencia y atribución de datos

El catálogo derivado de Atlas Academy contiene datos publicados bajo Open Data Commons Attribution License 1.0 (ODC-BY 1.0). Al redistribuir o modificar estos datos, conserva una atribución visible:

> Contains data from Atlas Academy API (https://api.atlasacademy.io/), licensed under ODC-BY 1.0.

La licencia de los datos de Atlas Academy no sustituye ni modifica la licencia del código fuente de ChaldeaTranslator.

## Uso de las localizaciones JP/EN

Los alias japoneses e ingleses de Atlas Academy sirven para reconocer la entidad del juego. Siguiendo la convención de la comunidad FGO hispana, los nombres propios y rótulos del juego (Servants, Craft Essences, Command/Mystic Codes, objetos, materiales, eventos, habilidades, Noble Phantasms y clases) se conservan en inglés tal como aparecen en el cliente oficial (NA). Solo se traducen los capítulos y arcos de la historia principal y los términos comunes del glosario curado (Invocación, Ascensión, Puntos de amistad/vínculo, Habilidades anexables, Interludio y efectos de estado).

El generador requiere Python 3.10 o posterior y debe ejecutarse con --refresh después de modificar su esquema para regenerar el módulo de origen y el recurso empaquetado.
