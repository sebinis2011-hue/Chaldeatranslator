# Módulos del glosario Fate

El archivo `fate.json` es el glosario agregado curado que consume la aplicación. Los archivos de `modules/` separan la terminología por dominio para facilitar revisión y ampliaciones. El módulo `fgo_atlas_academy.json` añade la base de datos de nombres propios generada desde la API pública de Atlas Academy (ver abajo).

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

## Módulo Atlas Academy (nombres propios, v2.0.0)

`modules/fgo_atlas_academy.json` es una base de datos masiva de nombres propios extraída de la API pública de Atlas Academy (https://api.atlasacademy.io, la API comunitaria de Fate/Grand Order) mediante `scripts/build_atlas_glossary.py`. La aplicación la carga desde `app/src/main/assets/glossary/atlas_names.json` y conserva los nombres canónicos tal cual en la traducción al español.

Contenido (solo nombres, ~5.500 entradas):

| Tipo | Descripción | Etiqueta `part` |
| --- | --- | --- |
| `arc` | Rótulos de arco: Observer on Timeless Temple, Epic of Remnant, Cosmos in the Lostbelt | `1.0`, `1.5`, `2.0` |
| `chapter` | Capítulos de la historia principal (Singularity F … Ordeal Call), con subtítulos como alias | `1.0` (Singularity F–Solomon), `1.5` (Pseudo-Singularidades I–IV), `2.0` (Lostbelt 1–7 y prólogo), `oc` (Ordeal Call) |
| `servant` | Roster completo de Servants jugables (NA en inglés + JP en japonés, unidos por id) | — |
| `ce` | Craft Essences | — |
| `command_code` | Command Codes | — |
| `mystic_code` | Mystic Codes | — |
| `item` | Materiales, monedas de evento y objetos de tienda | — |
| `event` | Títulos de eventos (solo `eventQuest`), por región (los ids de evento no coinciden entre NA y JP) | — |

Política anti-spoilers del módulo:

- **Solo nombres.** El generador únicamente lee campos `name`/`longName` de la API; nunca perfiles, `detail`, texto de historia ni diálogos.
- Se excluyen las entradas `enemyCollectionDetail` (nombres de enemigos ligados a revelaciones argumentales).
- Se excluyen nombres derivados o transitorios (`svtCoin`, `itemSelect`) y avisos del sistema disfrazados de títulos.
- Los nombres incluidos son metadatos públicos del juego (gacha, tienda, selección de capítulo); ningún texto argumental.

Regeneración y sincronización:

```bash
python3 scripts/build_atlas_glossary.py            # usa caché local
python3 scripts/build_atlas_glossary.py --refresh  # re-descarga desde la API
```

El script escribe el módulo `glossary/modules/fgo_atlas_academy.json`, la copia empaquetada `app/src/main/assets/glossary/atlas_names.json` y además re-sincroniza `app/src/main/assets/glossary/fate.json` con el agregado curado. Ambos pares de archivos deben permanecer idénticos.

Los capítulos de la historia principal se detectan por las marcas públicas de la API (`mainScenario`, `areaBoardShortcut` y `noticeBoard`), no por rangos fijos de ids; se ignoran las entradas con `name == "-"`. Los atajos de capítulo con `areaBoardShortcut` se resuelven a su capítulo con `id // 100`; los capítulos de historia sin atajo usan su propio `id`.

## Versionado

- Glosario agregado curado: 1.7.0 (180 entradas)
- Módulo Atlas Academy: 2.0.0 (nombres propios, ver contadores en el propio módulo)
- Ampliación 1.7.0: unión de `main` v1.6.1 (166 entradas) y PR #48 v1.6.0 (172 entradas). Aporta de `main` los términos de Edmond Dantès, Château d'If, Prison Tower, Mash, Merlin y Olga Marie; aporta de PR #48 los términos de combate avanzado y los conceptos de arco de las Partes 1.0, 1.5, 2.0 y Ordeal Call, además de Fujimaru Ritsuka.
- Los módulos incluidos en esta versión no contienen revelaciones argumentales.

## Ampliación 1.5.0

Se añadieron siete términos de combate a `fgo_battle_system_advanced.json`, contrastados con la página oficial del sistema de batalla de FGO: https://www.fate-go.jp/howto/system.html. El agregado `glossary/fate.json` y la copia empaquetada en `app/src/main/assets/glossary/fate.json` deben permanecer sincronizados.
