# Módulos del glosario Fate

El archivo `fate.json` es el glosario agregado que consume la aplicación. Los archivos de `modules/` separan la terminología por dominio para facilitar revisión y ampliaciones.

## Política de canon

- `official_confirmed`: el término y el concepto aparecen en una fuente primaria oficial de Fate/Grand Order o TYPE-MOON.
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

- Glosario agregado: 1.7.0
- Total de entradas: 180 (unión de `main` 1.6.1 y del PR #48 1.6.0)
- `modules/fgo_atlas_academy.json` y `app/src/main/assets/glossary/atlas_names.json`: nombres de Atlas Academy generados con `scripts/build_atlas_glossary.py` (solo nombres, sin spoilers).
- El catálogo Atlas es un índice auxiliar de nombres, no un diccionario de traducción completa ni una copia de toda la base de datos.
- Incluye nombres JP/EN de Servants, objetos y rótulos públicos; el generador también extrae nombres de Skills, pasivas y Noble Phantasms desde el export localizado JP, solo usando id/name/originalName.
- No incluye perfiles, descripciones, funciones, buffs, diálogos, scripts ni texto de historia. Las exportaciones completas de Atlas pueden contener lore y datos argumentales que no se deben empaquetar como terminología spoiler-free.
- `glossary/fate.json` conserva el glosario curado de 180 términos. El catálogo de nombres Atlas se mantiene separado para no convertir miles de nombres en reglas obligatorias de traducción.
- Los módulos no contienen revelaciones argumentales.


## Licencia y atribución de datos

El catálogo derivado de Atlas Academy contiene datos publicados bajo Open Data Commons Attribution License 1.0 (ODC-BY 1.0). Al redistribuir o modificar estos datos, conserva una atribución visible:

> Contains data from Atlas Academy API (https://api.atlasacademy.io/), licensed under ODC-BY 1.0.

La licencia de los datos de Atlas Academy no sustituye ni modifica la licencia del código fuente de ChaldeaTranslator.

## Uso de las localizaciones JP/EN

Los alias japoneses e ingleses de Atlas Academy sirven para reconocer la entidad del juego. No obligan a conservar el inglés en el resultado español: los nombres de habilidades, Noble Phantasms, objetos, eventos, capítulos y equipamiento se traducen según el contexto. Los nombres propios de Servants y los términos fijos o preservados del glosario curado mantienen sus formas canónicas.

El generador requiere Python 3.10 o posterior y debe ejecutarse con --refresh después de modificar su esquema para regenerar el módulo de origen y el recurso empaquetado.
