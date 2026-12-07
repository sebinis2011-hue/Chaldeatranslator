# Protocolo de calidad de traducción

Este protocolo sirve para evaluar cambios de prompts y reglas sin cambiar el modelo ni depender de servicios de traducción de pago.

## Reglas del experimento

1. Mantener fijo el modelo **Index Translate 2B Q4_K_M**, su archivo GGUF y los parámetros de inferencia.
2. Usar exactamente los mismos fragmentos de entrada antes y después de cada cambio.
3. Guardar una referencia española revisada por una persona para cada fragmento. No tratar la salida de otro modelo como referencia perfecta.
4. Separar errores de significado, voz/personaje, fluidez, terminología, continuidad y estructura.
5. No declarar una mejora hasta comparar las salidas reales del modelo local.

## Conjunto de pruebas recomendado

Mantener un conjunto pequeño y equilibrado, organizado por tipo:

- Diálogo: sarcasmo, bromas, interrupciones, honoríficos, registros distintos y frases incompletas.
- Narración: descripciones, ritmo, metáforas y transiciones de escena.
- Pensamientos: dudas, contradicciones, ironía interna y subtexto.
- Habilidades: nombres de técnicas, condiciones, cifras, limitaciones y relaciones causales.
- Continuidad: pronombres, referentes y términos recurrentes a lo largo de varios fragmentos.
- Estructura: saltos de línea, etiquetas, marcadores y nombres que no deben cambiar.

Usar fragmentos breves y representativos que el usuario tenga derecho a aportar. No incorporar al repositorio público capítulos completos ni grandes bloques de guion comercial de Fate/Grand Order.

## Hoja de revisión humana

Para cada salida, calificar de 1 a 5:

| Dimensión | Pregunta |
|---|---|
| Fidelidad | ¿Conserva todos los hechos, relaciones e intención del original? |
| Voz | ¿Suena al personaje correcto y mantiene su registro? |
| Naturalidad | ¿Suena a español latinoamericano fluido, sin calcos evidentes? |
| Continuidad | ¿Respeta referentes y terminología de fragmentos cercanos? |
| Terminología | ¿Aplica correctamente los términos fijados y distingue los contextuales? |
| Estructura | ¿Conserva líneas, turnos, marcadores y formato? |

Anotar también cada error concreto y su corrección aprobada. Un promedio alto no debe ocultar errores críticos de significado o nombres.

## Métricas automáticas y límites

- Mantener las comprobaciones locales de términos obligatorios, líneas repetidas y estructura.
- chrF/chrF++ puede añadirse como métrica automática offline cuando haya referencias humanas; sirve para comparar variantes, no para decidir por sí sola si una traducción literaria es buena.
- COMET y métricas neuronales similares no se incluyen en el teléfono por defecto: pueden exigir modelos y dependencias adicionales que no justifican el coste de RAM, almacenamiento y mantenimiento para este dispositivo.
- BLEU no debe ser el único criterio: una traducción válida puede diferir de la referencia en palabras o puntuación.

## Registro por cambio

Registrar en cada experimento: commit, versión del prompt, modelo/cuanti­zación, parámetros, fragmentos usados, salidas, referencias, calificaciones y errores. Cambiar una sola variable principal por experimento para poder atribuir el resultado.

La primera implementación de \`instTrans\` es una mejora de compatibilidad con el formato oficial de instrucciones de Index-Translate; su ganancia literaria todavía debe confirmarse ejecutando el modelo local con el conjunto de pruebas.
