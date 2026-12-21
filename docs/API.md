# ChaldeaTranslator HTTP API

## Estado y alcance

La API ofrece una interfaz HTTP para el núcleo Python:

- `GET /health`: comprueba que el proceso API está vivo.
- `GET /health/ready`: comprueba que llama.cpp responde.
- `POST /v1/translate`: traduce con el perfil y el glosario Fate.
- Valida la terminología y la estructura de la traducción.
- Protege las solicitudes de traducción mediante `X-API-Key`.

La API no incluye ni descarga un modelo GGUF. Se conecta a un servidor llama.cpp compatible con OpenAI.

## Modo local en Termux

El script `scripts/termux-local.sh` inicia llama.cpp en el puerto 8080 y FastAPI en el puerto 8000, ambos enlazados únicamente a `127.0.0.1`. Consulta [la guía de Termux](DEVELOPMENT_ENVIRONMENT.md) para compilar e iniciar el sistema.

La clave se genera en el propio dispositivo y se guarda en `$HOME/.config/chaldeatranslator/api.key`. No la guardes en Git ni la compartas.

## Solicitud de traducción

Con los procesos locales iniciados:

```bash
API_KEY="$(cat "$HOME/.config/chaldeatranslator/api.key")"
curl -X POST "http://127.0.0.1:8000/v1/translate" \
  -H "Content-Type: application/json" \
  -H "X-API-Key: $API_KEY" \
  -d '{
    "text": "Master, use your Command Spell.",
    "content_type": "dialogue",
    "context": "A scene from Fate/Grand Order",
    "character": "Ritsuka"
  }'
```

Documentación interactiva: `http://127.0.0.1:8000/docs`.

## Configuración avanzada

- `CHALDEA_API_KEY`: clave necesaria para traducir.
- `CHALDEA_LLAMACPP_URL`: URL base del motor llama.cpp.
- `CHALDEA_MODEL_NAME`: nombre lógico del modelo.
- `CHALDEA_ENGINE_TIMEOUT`: espera máxima de inferencia en segundos.

En modo local, el lanzador configura `CHALDEA_LLAMACPP_URL=http://127.0.0.1:8080` automáticamente.

No expongas la API en una interfaz pública ni cambies el host a `0.0.0.0` sin implementar controles de acceso y TLS.


## Traducción por lotes desde Chaldea-OCR

`POST /v1/translate/ocr` acepta los bloques reconocidos por Chaldea-OCR en una sola solicitud. Requiere el mismo encabezado `X-API-Key` que `/v1/translate`.

Ejemplo:

```bash
curl -X POST "http://127.0.0.1:8000/v1/translate/ocr" \
  -H "Content-Type: application/json" \
  -H "X-API-Key: $API_KEY" \
  -d '{
    "image_width": 1080,
    "image_height": 2400,
    "engine_id": "pp-ocrv6-small-ja",
    "content_type": "dialogue",
    "context": "Captura de Fate/Grand Order.",
    "regions": [
      {
        "id": "dialogue-0",
        "text": "こんにちは、マスター。",
        "bounds": {"left": 20, "top": 1800, "right": 420, "bottom": 1880},
        "confidence": 0.97
      }
    ]
  }'
```

La respuesta devuelve `regions` con `id`, `original_text`, `translation`, `bounds`, `valid` y `errors`. Los identificadores y coordenadas se conservan para que la aplicación Android pueda relacionar cada traducción con su bloque original. Se admiten hasta 32 regiones por solicitud. Las capturas no se envían al traductor, únicamente el texto OCR y sus coordenadas.

Campos adicionales de la respuesta:

- `batch_mode`: `true` cuando todas las regiones se tradujeron en una sola inferencia mediante marcadores `[[OCR_NNN]]`; es el camino rápido del OCR en tiempo real.
- `engine_calls`: número total de llamadas al motor (`1` en lote puro; incluye los intentos de lote descartados y las traducciones individuales si hubo fallback).
- `batch_issues`: incidencias del parseo del lote (marcadores ausentes, duplicados o fuera de rango). Si el lote no es inequívoco se descarta por completo y cada región se traduce por separado, de modo que una traducción nunca se asigna al bloque equivocado.

Parámetro opcional de la solicitud: `max_tokens` (1–16384, por defecto `2048`) acota la longitud total de la respuesta en modo lote; súbelo si envías muchas regiones con texto largo.
