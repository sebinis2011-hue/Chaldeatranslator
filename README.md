# ChaldeaTranslator

Traductor literario para videojuegos y novelas visuales, con ejecución local y una API HTTP opcional.

## Estado del proyecto

La base incluye prompts compatibles con el formato de restricciones `instTrans` de Index-Translate, selección contextual de terminología Fate, validación terminológica y una API FastAPI que se comunica con un servidor llama.cpp compatible con la API de OpenAI.

La app Android ejecuta OCR y traducción localmente. No incluye pesos GGUF en el APK: el usuario importa el modelo que desea utilizar. El catálogo ofrece Hy-MT3 1.8B, Index Translate 2B y un perfil experimental Qwen2.5 0.5B Q4_0 para equipos con menos memoria. Qwen es multilingüe general y no está afinado específicamente para FGO, por lo que su calidad debe validarse antes de usarlo como traductor principal.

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

## App Android y OCR

- Captura de pantalla con MediaProjection y reemplazo mediante una capa flotante.
- OCR japonés y vertical mediante MeikiOCR; PaddleOCR se usa como respaldo y como ruta directa para pantallas en inglés.
- El proyecto ya no integra Google ML Kit. Los motores OCR se ejecutan en el dispositivo después de descargar sus modelos.
- El índice Atlas Academy acompaña al glosario curado, pero no convierte miles de nombres en reglas obligatorias para el modelo.
- Los APK se generan por separado para `arm64-v8a` y `armeabi-v7a`. Los equipos identificados por Android como de poca RAM usan PaddleOCR con un hilo, un contexto GGUF más pequeño y sesiones OCR/modelo por turnos.
- El modo de poca memoria es una estrategia de reducción de presión de RAM, no una garantía para todo teléfono de 1 GB; el modelo GGUF elegido y la RAM realmente disponible siguen siendo determinantes.

## Calidad de traducción

Los prompts separan restricciones obligatorias de indicaciones de estilo y contexto. La terminología fija se envía como mapeo obligatorio; la terminología contextual se presenta como orientación. La solicitud usa temperatura `0` y desactiva el modo de razonamiento del modelo para traducción directa.

La terminología en español (es-419) sigue la convención de la comunidad hispana y adopta las formas del parche comunitario de FGO (**Proyecto Grand Order** / **Rayshift Translate** y el wiki FGO/TYPE-MOON en español). El detalle y los créditos están en [glossary/README.md](glossary/README.md).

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
- No se encontró un SDK de analítica/telemetría en las dependencias Android revisadas. Los diagnósticos se guardan localmente; no incluyen el texto traducido de pantalla.
- El aprendizaje de términos guarda candidatos en el almacenamiento privado del dispositivo. La sincronización Atlas es opcional y la inicia el usuario.
- La app necesita Internet para descargar por primera vez los modelos OCR y para la sincronización opcional; la inferencia y el OCR posteriores son locales.
- La compilación todavía no está lista para F-Droid: ONNX Runtime y OpenCV llegan como dependencias binarias precompiladas. Hay que sustituirlas o compilar sus bibliotecas desde el código fuente y verificar la reproducibilidad antes de publicar.
- El código OCR adaptado de Chaldea-OCR está sujeto a GPL-3.0; consulta `THIRD_PARTY_NOTICES.md` antes de redistribuir el APK.
