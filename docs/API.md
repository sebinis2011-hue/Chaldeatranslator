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


## Integración con Chaldea-OCR

`POST /v1/translate/ocr` recibe hasta 32 regiones OCR por solicitud y devuelve una traducción por región, conservando el `id`, la confianza y las coordenadas originales. La imagen no se transmite: PaddleOCR la procesa localmente en Android y solo se envía el texto reconocido.

Ejemplo de cuerpo:

```json
{
  "image_width": 1280,
  "image_height": 720,
  "engine_id": "paddleocr-android-ppocrv6",
  "content_type": "dialogue",
  "context": "Escena de Fate/Grand Order",
  "regions": [
    {
      "id": "dialogue-1",
      "text": "こんにちは、マスター。",
      "bounds": {"left": 40, "top": 500, "right": 600, "bottom": 580},
      "confidence": 0.96
    }
  ]
}
```

El endpoint usa la misma clave `X-API-Key` y el mismo motor local llama.cpp que `/v1/translate`. Para evitar inferencias excesivas en el teléfono, el lote está limitado a 32 regiones y cada texto a 2.000 caracteres. Las regiones deben estar dentro de las dimensiones declaradas de la imagen.
