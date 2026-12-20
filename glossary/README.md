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

- Glosario agregado: 1.5.0
- Total de entradas: 165
- Ampliación: Chain Bonus, ventajas/desventajas de clase y efectos oficiales de ataque, NP y críticos.
- Los módulos incluidos en esta versión no contienen revelaciones argumentales.


## Ampliación 1.5.0

Se añadieron siete términos de combate a `fgo_battle_system_advanced.json`, contrastados con la página oficial del sistema de batalla de FGO: https://www.fate-go.jp/howto/system.html. El agregado `glossary/fate.json` y la copia empaquetada en `app/src/main/assets/glossary/fate.json` deben permanecer sincronizados.
