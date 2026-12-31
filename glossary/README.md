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

## Parche en español y convención de localización

Chaldea Translator adopta la terminología del parche de español de FGO para mantener coherencia con lo que la comunidad hispana ya ve en el juego. El parche se distribuye a través de **Proyecto Grand Order** (proyectograndorder.es, X/Twitter `@FGO_Esp`, Discord «Fate/Grand Order Español») y se aplica con la herramienta **Rayshift Translate** (github.com/rayshift/translatefgo), que parte de la traducción oficial NA para el contenido antiguo y de traducción automática asistida para los eventos recientes.

Formas adoptadas (antes conservadas en inglés) según el parche y el wiki en español:

| Inglés (Atlas) | Forma del parche (es-419) |
| --- | --- |
| Human Order | Orden Humano |
| Human Order Foundation | Fundamento del Orden Humano |
| Human Order Restoration | Restauración del Orden Humano |
| Human Order Revision | Revisión del Orden Humano |
| Human Order Incineration | Incineración del Orden Humano |
| Pseudo-Singularity | Pseudo-Singularidad |
| Fantasy Tree | Árbol de la Fantasía |
| Spiritron | Espiritrón |
| Age of Gods | Era de los Dioses |
| Proper / Pan-Human History | Gran Historia del Hombre |
| Lost Depth | Profundidad Perdida |
| Alien God | Dios Alienígena |
| Remnant Order | Orden Remanente |
| Mobile Singularity | Singularidad Móvil |

### Términos del lore según el wiki TYPE-MOON en español (2.3.0)

Solo entran en el aviso corto del teléfono las entradas `fixed` o `preserve`.

| Original | Traducción |
| --- | --- |
| 特異点 / Singularity | Singularidad |
| 聖杯 / Holy Grail | Santo Grial |
| 魔術 / Magecraft | hechicería |
| 魔術師 / Magus | hechicero |
| 魔力 / Magical Energy | energía mágica |
| 魔眼 / Mystic Eyes | Ojos Místicos |
| 神霊 / Divine Spirit | Espíritu Divino |
| 根源 / the Root (contextual) | la Raíz |
| Anti-Army, Anti-Fortress, Anti-Unit, Anti-World | Anti-Ejército, Anti-Fortaleza, Anti-Unidad, Anti-Mundo |

`Command Spell`, `Noble Phantasm`, clases y habilidades se mantienen en inglés, como en el parche y el wiki de FGO en español.

Se sigue conservando en inglés lo que el parche también deja en inglés (nombres propios de Servants, Craft Essences, Command/Mystic Codes, clases, habilidades, Noble Phantasms, objetos, materiales, eventos y rótulos del juego). El detalle vive en `modules/fgo_human_order_rayshift.json` (adopción directa, versión 1.1.0) y `modules/fgo_community_es.json` (convención de interfaz).

### Créditos

La terminología del parche proviene de:

- **Proyecto Grand Order** — parche comunitario de FGO en español (web proyectograndorder.es, X/Twitter `@FGO_Esp`).
- **Rayshift Translate** — herramienta de aplicación del parche (github.com/rayshift/translatefgo).
- **Wiki FGO / TYPE-MOON en español** — guía de traducción y páginas de terminología.

Estas fuentes son comunitarias: se usan como referencia de convención de localización, no como fuente primaria de canon (ver «Política de canon»).

## Versionado

- Glosario agregado curado: 2.3.0; capa de localización es-419: 1.0.0; catálogo Atlas: 3.0.0 (8.735 registros)
- Total de entradas: 245 (209 previas de `main`, los 25 términos de `modules/fgo_community_es.json`, los 7 términos del parche en `modules/fgo_human_order_rayshift.json` 1.1.0 y los 4 rótulos del final de Ordeal Call en `modules/fgo_story_chapters.json` 1.2.0)
- `modules/fgo_story_chapters.json`: rótulos de arco de los capítulos de la historia principal, con `canon_status: official_confirmed`, `spoiler_level: none`, `mode: contextual` y `confidence: medium`. Versión 1.2.0. Cubre la Parte 1.0 (Singularidades Fuyuki→Solomón, wars 100–108), la Parte 1.5 (Epic of Remnant, wars 201–204), la Parte 2.0 (Lostbelts, wars 300–311) y Ordeal Call, incluido el cierre del arco y el capítulo final (war-40401, war-40501, war-406/40601, war-407/40701, war-500 y war-501: «Prólogo del Capítulo Final», «Capítulo Final», «El comienzo de After Time» y «Capítulo ??? - Past Chaldea»). Los nombres de capítulo provienen del `originalName`/`name` de Atlas Academy y se traducen al español (es-419) preservando los nombres propios de lugar. Todos los rótulos de capítulo/arco del catálogo Atlas tienen ya forma española (el contraste no registra pendientes).
- `modules/fgo_human_order_rayshift.json`: terminología de Orden Humano, Rayshift y fundamentos (`canon_status: official_confirmed`, versión 1.1.0). Adopta las formas del parche en español (Proyecto Grand Order / Rayshift Translate): Orden Humano, Fundamento/Valor del Fundamento del Orden Humano, Restauración/Revisión/Incineración del Orden Humano, Pseudo-Singularidad, Historia Humana, Orden Remanente, Gran Historia del Hombre, Profundidad Perdida, Dios Alienígena, Singularidad Móvil y Árbol de la Fantasía; conserva en inglés los rótulos oficiales de arco y las denominaciones institucionales sin forma española confirmada.
- `modules/fgo_community_es.json`: convención de la comunidad FGO hispana (`canon_status: community_confirmed`). Recoge lo que el wiki en español sí traduce (Puntos de amistad, Puntos de vínculo, Habilidades anexables, Interludio y los efectos de estado) frente a lo que conserva en inglés (Servants, Craft Essences, clases, habilidades, Noble Phantasms, objetos, eventos y rótulos del juego).
- `modules/fgo_atlas_locale_es.json`: capa de localización es-419 generada por `scripts/build_atlas_locale_es.py` (`canon_status: community_policy`). Asigna a cada una de las 8.735 entradas del catálogo Atlas un `target` y un `mode` (`preserve` para nombres propios y rótulos; `translate` para capítulos y arcos). Es un artefacto generado: no se edita a mano.
- `modules/fgo_atlas_academy.json` y `app/src/main/assets/glossary/atlas_names.json`: catálogo Atlas 3.0.0 con 8.735 registros de nombres (arcos, capítulos, Servants, Craft Essences, Command Codes, Mystic Codes, objetos, eventos, Skills, pasivas y Noble Phantasms). El generador 3.0.0 extrae los nombres de Skills, pasivas y Noble Phantasms desde el export localizado JP usando solo id/name/originalName.
- El catálogo Atlas es un índice auxiliar de nombres JP/EN, no un diccionario de traducción completa ni una copia de toda la base de datos. Cubre los nombres públicos desde la Parte 1.0 (Fuyuki→Solomón) hasta Ordeal Call, incluyendo los eventos publicados en NA y JP. Los eventos JP usan el export localizado (`name` = inglés oficial, `originalName` = japonés) y aportan el alias EN.
- No incluye perfiles, descripciones, funciones, buffs, diálogos, scripts ni texto de historia. Las exportaciones completas de Atlas pueden contener lore y datos argumentales que no se deben empaquetar como terminología spoiler-free.
- `glossary/fate.json` conserva el glosario curado de 245 términos. El catálogo de nombres Atlas se mantiene separado para no convertir miles de nombres en reglas obligatorias de traducción.
- El catálogo no contiene perfiles ni texto argumental, pero los nombres JP-only de eventos y capítulos pueden revelar contenido de la versión japonesa. Por eso no debe describirse como absolutamente libre de spoilers.

## Contraste continuo con Atlas

`scripts/contrast_glossary_atlas.py` compara el glosario curado y la capa de localización es-419 contra el catálogo Atlas (la fuente de verdad) y avisa de cualquier divergencia:

- Errores: la localización no cubre 1:1 el índice, cambia el tipo de una entrada, traduce algo que no es capítulo/arco, traduce un capítulo sin respaldo del glosario curado, o no conserva el nombre oficial en las entradas `preserve`.
- Avisos: rótulos de capítulo/arco todavía en japonés (pendientes de forma española) y términos curados que traducen un nombre propio sin citar la convención de la comunidad.

Se ejecuta en CI (`python-ci.yml`) y tras cada actualización del catálogo (`atlas-glossary-refresh.yml`). Usa `--strict` para tratar los avisos como errores y `--json` para un informe legible por máquina. La comparación es offline y determinista: la descarga de datos en vivo la hace `build_atlas_glossary.py --refresh`.


## Licencia y atribución de datos

El catálogo derivado de Atlas Academy contiene datos publicados bajo Open Data Commons Attribution License 1.0 (ODC-BY 1.0). Al redistribuir o modificar estos datos, conserva una atribución visible:

> Contains data from Atlas Academy API (https://api.atlasacademy.io/), licensed under ODC-BY 1.0.

La licencia de los datos de Atlas Academy no sustituye ni modifica la licencia del código fuente de ChaldeaTranslator.

## Uso de las localizaciones JP/EN

Los alias japoneses e ingleses de Atlas Academy sirven para reconocer la entidad del juego. Siguiendo la convención de la comunidad FGO hispana (guía de traducción del wiki en español), el resultado en español conserva en inglés los nombres propios y los rótulos del juego —Servants, Craft Essences, Command/Mystic Codes, objetos, materiales, eventos, habilidades, Noble Phantasms, clases, rasgos, atributos y alineaciones— y traduce al español los rótulos de capítulos y arcos de la historia principal (Singularidad, Pseudo-Singularidad, Lostbelt, Ordeal Call) junto con los términos comunes ya establecidos del glosario (Invocación, Ascensión, Puntos de amistad, Puntos de vínculo, Habilidades anexables, Interludio y los efectos de estado). La capa `modules/fgo_atlas_locale_es.json` materializa esa política para el catálogo completo.

El generador requiere Python 3.10 o posterior y debe ejecutarse con --refresh después de modificar su esquema para regenerar el módulo de origen y el recurso empaquetado. Tras actualizar el catálogo, `build_atlas_locale_es.py` regenera la capa es-419 y `contrast_glossary_atlas.py` verifica la coherencia.
