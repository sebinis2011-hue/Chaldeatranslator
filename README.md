# ChaldeaTranslator

Traductor literario multilingüe para videojuegos y novelas visuales, con ejecución local, OCR contextual y memoria de traducción.

## Estado actual

El repositorio contiene el núcleo inicial de construcción de prompts, selección contextual de terminología Fate y validación de traducciones, además de pruebas unitarias.

## Desarrollo

- [Entorno de desarrollo en la nube](docs/DEVELOPMENT_ENVIRONMENT.md)
- [Código principal](core/)
- [Glosario Fate](glossary/fate.json)
- [Pruebas](tests/)

### Ejecutar pruebas localmente

Requiere Python 3.12 o posterior. Desde la raíz del repositorio:

```bash
python -m compileall -q core tests
python -m unittest discover -s tests -v
```

### Desarrollo remoto

Usa **Code → Codespaces → Create codespace** en GitHub. La configuración de `.devcontainer/` prepara el entorno Python remoto y ejecuta las pruebas al iniciar.

GitHub Actions también ejecuta las pruebas automáticamente. Consulta la pestaña **Actions** para ver los resultados.

## Motor de traducción

El script `chaldea-translator.sh` está orientado al entorno Termux y espera una instalación local de `llama.cpp` y el modelo GGUF Index-Translate-2B. El entorno cloud de desarrollo no incluye ni ejecuta ese modelo automáticamente.

```bash
./chaldea-translator.sh serve    # carga el modelo una sola vez (llama-server)
./chaldea-translator.sh          # lee texto por stdin y traduce
./chaldea-translator.sh stop     # detiene el servidor
```

El modo `serve` evita recargar el modelo en cada ejecución, que es la causa principal de la lentitud. Si el servidor no está activo, la traducción recurre al modo de una sola ejecución (`llama-cli`). Los hilos se ajustan automáticamente al número de núcleos (`CHALDEA_THREADS` para fijarlos).

## OCR

El módulo [core/ocr.py](core/ocr.py) extrae texto de capturas (por ejemplo, cajas de diálogo de Fate/Grand Order) y lo conecta con el pipeline de traducción:

```python
from core.ocr import build_translation_prompt_from_image

texto, prompt = build_translation_prompt_from_image("captura.png")
```

Requiere dependencias opcionales: `Pillow` y `pytesseract`, más el motor `tesseract` con los idiomas necesarios (el japonés es `jpn`). Si alguna falta, el resto del proyecto (prompts y validación) sigue funcionando.

### Probar con capturas locales

Guarda tus capturas en `samples/` (esa carpeta está en `.gitignore`, así que no se suben al repositorio) y pruébalas desde la terminal:

```bash
python -m core.ocr samples/dialogo.png --lang jpn
python -m core.ocr samples/dialogo.png --glossary glossary/fate.json --prompt
```

Sin `--prompt` solo imprime el texto reconocido. Con `--lang jpn` fuerzas el idioma del motor.

### Recortar la zona de texto

Con capturas **completas** (personaje + interfaz), usa `--crop` para que el OCR lea solo la zona del texto y no el arte del personaje. Hay presets por tipo de pantalla:

```bash
python -m core.ocr samples/dialogo.png --lang jpn --crop dialogue   # caja de dialogo (franja inferior)
python -m core.ocr samples/perfil.png  --lang jpn --crop profile    # ficha/perfil del servant (panel derecho)
python -m core.ocr samples/skills.png  --lang jpn --crop skills     # habilidades del servant (panel derecho)
```

`--crop` sin valor usa el preset `dialogue` (la caja inferior). El alias `bottom` equivale a `dialogue`. También acepta una tupla de proporciones `izq,arriba,der,abajo`:

```bash
python -m core.ocr samples/dialogo.png --crop 0,0.68,1,1
```

En capturas de baja resolución (como las del móvil) sube el reescalado con `--scale`:

```bash
python -m core.ocr samples/dialogo.png --lang jpn --crop dialogue --scale 4
```

Recortar la región correcta es lo que marca la diferencia: sin recorte se cuela el arte y la interfaz y la salida sale con ruido; con el preset adecuado el texto del juego se reconoce limpio.

## App Android (APK)

La carpeta [android/](android/) contiene una app Android nativa (Kotlin) que hace el OCR y la traducción **en el propio teléfono**:

- OCR con ML Kit (modelo japonés incluido), sin subir las capturas a ningún sitio.
- Traducción con la interfaz `TranslationEngine`; la implementación por defecto usa ML Kit en el dispositivo (japonés → inglés → español) y descarga los modelos la primera vez.
- No necesita Termux ni PC: es un APK normal que se instala y se abre.

### Compilarlo

Requiere JDK 17 y el Android SDK. Desde `android/`:

```bash
./gradlew assembleDebug
```

El APK queda en `android/app/build/outputs/apk/debug/app-debug.apk`.

También se compila solo con GitHub Actions: cada push que toque `android/` genera el APK como artifact descargable (**Actions → Android APK**).

Nota: esta primera versión pesa bastante porque incluye los modelos de ML Kit dentro del propio APK.

## Privacidad

No subas `config/settings.json`, modelos GGUF, tokens, claves API, historiales privados ni archivos de usuario al repositorio.
