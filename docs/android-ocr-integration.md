# ChaldeaTranslator Android: OCR integrado sin Termux

## Arquitectura actualizada

ChaldeaTranslator es la aplicación Android principal. El flujo local previsto es:

1. El usuario concede una sesión de captura de pantalla mediante MediaProjection.
2. El servicio de captura examina una cuadrícula pequeña de luminancia y sólo crea un recorte cuando detecta un cambio.
3. PP-OCRv6-small reconoce japonés localmente mediante ONNX Runtime.
4. El filtro FGO descarta controles UI evidentes y conserva texto desconocido.
5. DialogueBlockAssembler agrupa fragmentos de la misma línea y líneas próximas sin eliminar regiones no vacías.
6. ScreenCoordinateMapper transforma las cajas del recorte a coordenadas de pantalla.
7. TranslationPipeline traduce localmente con el GGUF cargado por llama.cpp/JNI y el glosario Fate empaquetado.
8. La capa flotante presenta las traducciones sobre el juego.

No se inicia Python, FastAPI, Termux, llama-server ni un endpoint localhost. No se solicita una clave X-API-Key y las capturas no salen del dispositivo.

## Recursos

- El GGUF de traducción se importa desde el selector de documentos de Android y se guarda en almacenamiento privado de la app.
- Los modelos PP-OCRv6-small se descargan desde revisiones fijadas y se verifican por SHA-256 antes de usarse.
- Se carga un único GGUF y un único contexto nativo por proceso.
- Captura y OCR usan una cola limitada y una cuadrícula de luminancia pequeña para reducir trabajo repetido.

## Alcance y límites

- El agrupamiento es geométrico y está optimizado para texto horizontal; no es un parser semántico ni un modelo de lectura vertical.
- El filtro UI es heurístico. Conserva texto incierto para evitar pérdidas silenciosas.
- Las traducciones se dibujan en una capa flotante; no editan los píxeles originales de FGO.
- El permiso MediaProjection es temporal y debe concederse de nuevo para cada nueva sesión.
- La CI puede verificar compilación, pruebas unitarias, empaquetado ARM64 y alineación ELF de 16 KB. No demuestra precisión OCR, calidad de traducción, temperatura, memoria pico ni estabilidad en el Vivo V2436.

## Pruebas necesarias

- Capturas FGO JP de diálogo, evento, combate y menús.
- Cambios de escena y escritura progresiva del cuadro de texto.
- Inicio, pausa, reanudación, parada, revocación y rotación de MediaProjection.
- Sesiones de 15 y 30 minutos con FGO abierto.
- Medir memoria Java/nativa, tiempo OCR, tiempo de inferencia, batería y temperatura.
