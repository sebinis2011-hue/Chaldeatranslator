# ChaldeaTranslator

Traductor literario para videojuegos y novelas visuales, con ejecución local y una API HTTP opcional.

## Estado del proyecto

La base incluye construcción de prompts, selección contextual de terminología Fate, validación terminológica y una API FastAPI que se comunica con un servidor llama.cpp compatible con la API de OpenAI.

La API y el motor de inferencia son componentes separados. El repositorio no incluye el modelo GGUF ni aloja un modelo de IA.

## Aplicación Android integrada (en desarrollo)

La rama Android integra en **una sola APK ChaldeaTranslator + Chaldea-OCR**:
- OCR japonés PP-OCRv6-small mediante ONNX Runtime/OpenCV.
- Captura de FGO con MediaProjection, detección de cambios y análisis del recorte inferior.
- Agrupación de fragmentos de texto y mapeo de coordenadas para el overlay.
- Traducción local con llama.cpp/JNI, GGUF importado desde Android y glosario Fate.
- Sin Termux, Python, FastAPI, servidor localhost ni clave X-API-Key en el flujo de la APK.

El GGUF no se incluye en la APK: se importa desde el selector de documentos y queda en el almacenamiento privado de ChaldeaTranslator. Los modelos OCR se descargan una vez desde revisiones fijadas y se verifican por SHA-256.

**Estado:** prototipo integrado en la PR #11. La CI comprueba compilación, pruebas unitarias y alineación nativa de 16 KB; todavía falta la validación física en Android 16 (precisión FGO, RAM, temperatura, interacción táctil y sesiones largas). No se presenta como versión estable.

## Backend Python local heredado (opcional, desarrollo)

Esta ruta conserva el backend Python/FastAPI histórico para desarrollo y pruebas. **No es necesaria para instalar ni utilizar la APK Android nativa**, que ejecuta OCR y llama.cpp directamente dentro de la aplicación.

1. Clona este repositorio dentro del almacenamiento privado de Termux.
2. Ejecuta `bash scripts/termux-setup.sh` para instalar herramientas, compilar `llama-server` y preparar el entorno Python.
3. Coloca un modelo GGUF compatible en `$HOME/models/`.
4. Inicia ambos procesos con:

```bash
CHALDEA_MODEL_PATH="$HOME/models/TU_MODELO.gguf" bash scripts/termux-local.sh start
```

El servidor y la API escuchan únicamente en `127.0.0.1`; no se exponen a la red Wi-Fi. Para detenerlos, usa `bash scripts/termux-local.sh stop`. Consulta [la guía detallada de Termux](docs/DEVELOPMENT_ENVIRONMENT.md).

La compilación se realiza en el teléfono y puede tardar, calentar el dispositivo y consumir varios GB temporales. Mantén el teléfono ventilado, conectado a corriente si es seguro y cierra otras aplicaciones pesadas. El modelo no se descarga automáticamente.

## Desarrollo y pruebas

- Python recomendado: 3.12.
- Instala las dependencias: `python -m pip install -r requirements.txt`.
- Comprueba la sintaxis: `python -m compileall -q api core tests`.
- Ejecuta las pruebas: `python -m unittest discover -s tests -v`.
- GitHub Actions valida Python 3.12 y 3.13, dependencias, scripts Bash y pruebas unitarias.

## API HTTP

La API ofrece `GET /health`, `GET /health/ready` y `POST /v1/translate`. Consulta [la documentación de la API](docs/API.md).

## Privacidad y costes

- El modo Termux es local y no requiere alojamiento ni inferencia de pago.
- No subas modelos GGUF, archivos de configuración privados, claves API ni historiales personales.
- Codespaces es opcional; úsalo solo dentro de la cuota gratuita y sin activar facturación.
- OCR contextual y memoria persistente siguen pendientes de implementación y validación.

## Desarrollo de la aplicación Android

La aplicación Android está en la rama `feature/android-translation-assistant` y su integración OCR se mantiene en la PR #11. La aplicación utiliza Kotlin + Jetpack Compose, JNI/llama.cpp y PP-OCRv6-small con ONNX Runtime.

Para compilar desde un entorno de desarrollo compatible, importa la raíz del repositorio en Android Studio y selecciona el módulo `:app`. La CI usa JDK 17, Gradle 8.9, NDK 28.2 y CMake 3.31.6.

No instalar una APK de CI como versión estable: es una compilación de desarrollo y necesita pruebas reales en el dispositivo objetivo.
