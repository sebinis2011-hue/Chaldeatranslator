# Evaluación de modelos de traducción para llama.cpp

Análisis para elegir el modelo de traducción con el mejor equilibrio
entre potencia (calidad) y capacidad (memoria/velocidad en el
dispositivo) dentro del ecosistema llama.cpp. Última revisión:
diciembre de 2026, con fuentes verificadas listadas al final.

## Requisitos de ChaldeaTranslator

- Inferencia 100% local en Android/Termux vía `llama-server` (API
  compatible con OpenAI).
- Salida en español latino (es-419) desde inglés y japonés.
- Seguimiento de instrucciones con formato `instTrans`: mapeos
  terminológicos obligatorios, restricciones de formato y notas de
  estilo. Un modelo de chat genérico no respeta los mapeos fijos con la
  misma fiabilidad.
- Contexto por petición moderado: el prompt `instTrans` con glosario
  contextual más 1–32 bloques OCR cabe en 4–8K tokens.
- Presupuesto de RAM en teléfono: el modelo completo debe vivir en
  ~1,5–2 GB dejando espacio al sistema, a la app y a la caché KV.

## Comparación de candidatas

| Modelo | GGUF Q4_K_M | JA→ES / EN→ES | Restricciones `instTrans` | RAM total aprox. (2K–4K ctx) | Veredicto en móvil |
| --- | --- | --- | --- | --- | --- |
| **Index-Translate-2B** (actual) | ~1,31 GB | Nativo, 150 idiomas | Entrenado para ello (formato oficial) | ~2,0 GB | **Recomendado por defecto** |
| Qwen3-4B-Instruct | ~2,5 GB | Buena calidad general | Parcial (prompt genérico) | ~3,5 GB | Solo escritorio o ≥8 GB libres |
| Gemma-3-4B (instruct) | ~2,4 GB | Buena prosa literaria | Parcial (prompt genérico) | ~3,4 GB | Alternativa de mayor potencia |
| NLLB-200 / MADLAD-400 | No chat | Traducción MT clásica | No siguen instrucciones/glosario | Variable | Descartadas: no admiten mapeos terminológicos ni perfiles de contenido |
| Sakura-14B / modelos JA→ZH grandes | ~9 GB | Alta calidad JA | No es-419 ni restricciones | ~11 GB | Fuera de alcance en Termux |

Notas clave:

1. **Index-Translate-2B** es de la familia bilibili/Index-Translate
   (150 idiomas, traducción con terminología y formato restringidos).
   El GGUF oficial está cuantizado y validado contra la conversión F16
   con divergencia KL por token; la guía del repositorio indica que
   Q4_K_M coincide "casi textualmente" con la referencia BF16 en
   comprobaciones de generación greedy. Eso significa que la cuantización
   Q4_K_M no es una degradación ciega: fue validada.
2. **Q4_K_M (1,31 GB)** es el punto óptimo calidad/velocidad. Si el
   dispositivo tiene ≥4 GB de RAM libres, **Q5_K_M (1,45 GB)** ofrece una
   pérdida de calidad aún menor con coste de decodificación casi
   idéntico; la ganancia es marginal pero real en texto literario.
3. **Qwen3-4B-Instruct Q4_K_M** produce prosa española más natural en
   fragmentos largos, pero dobla la memoria y reduce la velocidad de
   decodificación a menos de la mitad en el mismo hardware, además de
   obedecer peor los mapeos terminológicos duros. Solo tiene sentido en
   portátiles/escritorio.
4. **mmproj (proyector multimodal)**: el GGUF oficial incluye
   `mmproj-Q8_0` (0,36 GB), que permite traducción directa de imágenes.
   Es una vía futura interesante para el OCR en tiempo real (OCR +
   traducción en un solo modelo), pero hoy duplica la memoria necesaria
   y el pipeline PaddleOCR + lote ya funciona; se deja documentado como
   experimento, no como recomendación.

## Recomendación

- **Por defecto en Termux: Index-Translate-2B Q4_K_M.** Es el único
  modelo que cumple los tres requisitos a la vez: entrenado para
  traducción con restricciones `instTrans`, cobertura nativa de
  español, y cabe cómodamente en la RAM de un teléfono.
- **Opción de mayor calidad si hay RAM: Q5_K_M del mismo modelo.**
  Cambiar la cuantización no requiere tocar el registro ni los prompts:
  solo sustituir el GGUF y actualizar `CHALDEA_MODEL_PATH`.
- **Escritorio o tablets con ≥8 GB libres: Qwen3-4B-Instruct Q4_K_M**
  como motor de mayor potencia, manteniendo el mismo formato de prompt
  (el encabezado `instTrans` sigue siendo instrucciones válidas para un
  modelo instructivo).

## Mejoras de rendimiento ya implementadas en el pipeline

Estas mejoras reducen la latencia sin cambiar de modelo:

1. **Traducción OCR en una sola inferencia** (`core/batch.py`): todos
   los bloques del fotograma viajan en un prompt con marcadores
   `[[OCR_NNN]]`. N llamadas secuenciales se convierten en 1; el prefill
   de instrucciones y glosario se paga una vez por fotograma y no por
   bloque. Si el parseo del lote no es inequívoco, se hace fallback
   región por región (nunca se asigna una traducción al bloque
   equivocado).
2. **Caché de prefijos de llama.cpp**: `llama-server` reutiliza la KV
   cache del prefijo común entre peticiones del mismo slot. Mantener
   fijo el encabezado del prompt (género + instrucción inicial) y
   variar solo fuente/glosario al final aprovecha esa reutilización; por
   eso no se reordena el formato `instTrans` oficial.
3. **Caché del glosario en la API** (`api/main.py`): el JSON se parsea
   una vez y solo se recarga si cambia el archivo.
4. **Keep-alive HTTP** (`core/engine.py`): conexiones reutilizadas entre
   llamadas al motor; menos handshakes TCP por fotograma.
5. **Caché KV cuantizada (opt-in)**: `CHALDEA_KV_CACHE_QUANT=1` arranca
   `llama-server` con `--flash-attn --cache-type-k q8_0
   --cache-type-v q8_0`, reduciendo memoria de la caché y el ancho de
   banda de memoria, que es el cuello de botella dominante en CPU móvil.

Medición pendiente: estas mejoras están validadas por tests unitarios
(de comportamiento, no de latencia). Antes de declarar ganancias
numéricas, medir en dispositivo: latencia OCR→traducción con 1 bloque y
con ≥6 bloques, RSS/PSS del proceso, y tokens/s de decodificación, con
el protocolo de `docs/TRANSLATION_QUALITY.md`.

## Fuentes

- IndexTeam/Index-Translate-2B-GGUF (Hugging Face): cuantizaciones,
  validación KL vs F16, formato `instTrans`, mmproj, `-c 32768`.
- bilibili/Index-Translate: familia multilingüe de 150 idiomas con
  traducción restringida por terminología y formato.
- ggml-org/llama.cpp (discusión #8860 y documentación del servidor):
  reutilización de la caché de prefijos entre peticiones del mismo slot.
