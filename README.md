# ChaldeaTranslator

Traductor literario para videojuegos y novelas visuales, con ejecución local y una API HTTP opcional.

## Estado del proyecto

La base incluye prompts compatibles con el formato de restricciones `instTrans` de Index-Translate, selección contextual de terminología Fate, validación terminológica y una API FastAPI que se comunica con un servidor llama.cpp compatible con la API de OpenAI.

El modo local mantiene **un único modelo de traducción: Index Translate 2B Q4_K_M**. Qwen no forma parte de la configuración. El repositorio no incluye los pesos GGUF ni aloja un modelo de IA.

## Ejecutar en Android con Termux

1. Clona este repositorio dentro del almacenamiento privado de Termux.
2. Ejecuta `bash scripts/termux-setup.sh` para instalar herramientas, compilar `llama-server` y preparar el entorno Python.
3. Coloca `Index-Translate-2B.Q4_K_M.gguf` en `$HOME/models/`.
4. Inicia ambos procesos:

```bash
bash scripts/termux-local.sh start
```

El lanzador selecciona el modelo registrado `index_translate_2b`. Para consultar el registro: `.venv/bin/python -m core.model_registry list`. Si el archivo está en otra ubicación, define `CHALDEA_MODEL_PATH`.

El servidor y la API escuchan únicamente en `127.0.0.1`; no se exponen a la red Wi-Fi. Para detenerlos, usa `bash scripts/termux-local.sh stop`. Consulta [la guía detallada de Termux](docs/DEVELOPMENT_ENVIRONMENT.md).

La compilación se realiza en el teléfono y puede tardar, calentar el dispositivo y consumir varios GB temporales. Mantén el teléfono ventilado y cierra aplicaciones pesadas. El modelo no se descarga automáticamente.

## Calidad de traducción

Los prompts separan restricciones obligatorias de indicaciones de estilo y contexto. La terminología fija se envía como mapeo obligatorio; la terminología contextual se presenta como orientación. La solicitud usa temperatura `0` y desactiva el modo de razonamiento del modelo para traducción directa.

La calidad literaria no se da por demostrada hasta probar el GGUF local con fragmentos representativos y referencias revisadas. Consulta [el protocolo de calidad](docs/TRANSLATION_QUALITY.md).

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

## Aplicación Android nativa (en desarrollo)

La rama `feature/android-native-app` contiene el inicio de una aplicación Kotlin + Jetpack Compose, separada del modo Termux:

- Proyecto Gradle Android con `minSdk 26`, `compileSdk 35` y objetivo inicial `arm64-v8a` pendiente de enlazar al motor nativo.
- Primera migración de prompts, perfiles, selección de términos y validación a Kotlin.
- Glosario Fate original empaquetado como recurso, sin modificar su contenido.
- Esquema para un Lore Pack con procedencia y niveles de certeza; el paquete inicial está vacío deliberadamente para no introducir afirmaciones de canon sin fuentes.
- Pruebas unitarias Kotlin y workflow de CI para generar una APK debug.

**Estado real:** es un esqueleto de aplicación y núcleo de traducción; todavía no traduce con IA. La integración JNI de llama.cpp, el gestor seguro de GGUF, las descargas reanudables y la evaluación de modelos están pendientes. No instalar como versión funcional todavía.

Para abrirla, importa la raíz del repositorio en Android Studio y selecciona el módulo `:app`. La CI usa Gradle 8.9 y JDK 17.
