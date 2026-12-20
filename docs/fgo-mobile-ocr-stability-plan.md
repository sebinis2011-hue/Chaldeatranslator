# ChaldeaTranslator: OCR móvil, fidelidad visual y estabilidad

Estado de referencia: PR #19, rama `feature/fgo-native-dialogue-overlay`, commit `bf4b41e9fe45e1e5486f42104eabcb1e2ffebb04`. Esta nota es una hoja de ruta técnica, no una afirmación de que los benchmarks o las pruebas físicas ya se hayan ejecutado.

## 1. Estado verificado de PR #19

- PR abierta, draft, no fusionada.
- El workflow Android del commit de referencia terminó correctamente.
- Pasaron los tests unitarios, el ensamblado de la APK debug y las comprobaciones de ELF nativo/alineación de 16 KB.
- Artefacto publicado: `chaldeatranslator-debug-arm64`.
- La prueba visual en un teléfono real con FGO sigue siendo obligatoria: CI no puede certificar ausencia de parpadeo, legibilidad ni borrado perfecto del japonés.

## 2. Comparación de OCR japonés para ARM64

| Motor/modelo | Papel recomendado | Ventajas | Riesgos y coste |
|---|---|---|---|
| PP-OCRv5 Mobile | Línea base actual | Modelo móvil compacto; ya está integrado; Apache-2.0 | Medir errores de kana/kanji pequeños, texto vertical y frases fragmentadas. |
| PP-OCRv6 Small | Primer candidato de reemplazo | Reconocimiento multilingüe que incluye japonés; tamaño publicado de reconocimiento cercano a 20 MB | No asumir que la mejora de benchmark de servidor se traslada a SM4450; requiere exportación/validación ONNX y prueba térmica. |
| PP-OCRv6 Medium | Referencia de calidad | Mayor precisión publicada en el benchmark de PaddleOCR; japonés incluido | Tamaño y memoria mayores; no debe ser el modo predeterminado sin medir RAM y latencia en el teléfono objetivo. |
| PP-OCRv6 Tiny | Solo experimento controlado | Muy pequeño | Hay discrepancias entre fuentes sobre la cobertura japonesa real del modelo tiny. No adoptarlo sin verificar diccionario, kana y CER en un corpus japonés real. |
| Meiki OCR | Especialista japonés alternativo | Detector y reconocedor orientados a japonés; posible variante MNN | Licencia LGPL-3.0 de los modelos; verificar redistribución, lector vertical y coste de integración. |
| MangaOCR / Hayai OCR | Refinamiento opcional de recortes | Reconocimiento de líneas/bloques japoneses complejos, útil como segunda pasada | No reemplazan por sí solos el detector de regiones; más memoria, tiempo y complejidad. |
| Tesseract Japanese | Control de referencia | Offline, CPU, sencillo de empaquetar | Esperar menor robustez en tipografía estilizada, fondos de juego y texto pequeño; sirve como baseline, no como primera opción. |

### Benchmark obligatorio en el dispositivo objetivo

Usar el mismo conjunto de al menos 50 capturas de FGO, con transcripción correcta revisada manualmente. Separar:
- diálogo horizontal de una y varias líneas;
- texto vertical;
- nombres de personaje y etiquetas de ubicación;
- texto pequeño, antialiasing, partículas y fondos con textura;
- diálogo que cambia mientras el overlay anterior sigue visible.

Registrar por motor:
- CER (Character Error Rate) y WER;
- recall/precision de detección de regiones;
- latencia p50/p95 de detector, recognizer y pipeline completo;
- memoria máxima, tiempo de carga en frío, temperatura y consumo;
- fallos, bloqueos y fotogramas descartados tras 10-15 minutos.

No comparar solo la inferencia aislada: medir captura → OCR → agrupación → traducción → composición.

## 3. Aceleración Snapdragon

1. Mantener CPU ONNX como baseline estable y fallback obligatorio.
2. Probar primero los modelos ONNX con el runtime actual y medir el reparto real de operaciones.
3. Evaluar Qualcomm QNN Execution Provider en una rama experimental separada. La disponibilidad de un paquete Android ARM64 no garantiza que el SM4450, el backend HTP ni todos los operadores del modelo sean compatibles.
4. No diseñar la app alrededor de NNAPI como apuesta a largo plazo: Android marca NNAPI como deprecated desde Android 15. Conservarlo solo como experimento comparativo si el dispositivo lo expone correctamente.
5. Activar aceleración únicamente si supera CPU en latencia p95, estabilidad y consumo, sin degradar CER. Mantener fallback automático ante errores de inicialización.

## 4. Reconstrucción fiel del cuadro de diálogo FGO

La implementación actual borra el recorte OCR y dibuja texto traducido. Es un buen primer reemplazo, pero no reconstruye todavía el panel completo.

Pilares propuestos:
1. **Detección de panel:** estimar el rectángulo del cuadro de diálogo y su zona segura, sin confundir retratos, botones, fondos ni etiquetas.
2. **Separación de capas:** tratar nombre del personaje, cuerpo del diálogo, narración, opciones y UI como tipos distintos. No traducir nombres propios ni botones por accidente.
3. **Máscara de glifos:** combinar regiones OCR, bordes y expansión adaptativa para cubrir antialiasing sin borrar adornos del panel.
4. **Fondo reconstruido:** preferir interpolación/continuidad local y gradientes cuando el panel no sea plano; reservar el color mediano para áreas realmente uniformes. Telea debe ser fallback, no una solución universal.
5. **Composición geométrica:** conservar esquinas, bordes, transparencias, textura y posición del panel original. Dibujar el español dentro del área de texto detectada, no sobre el retrato ni sobre la UI.
6. **Tipografía adaptable:** ajustar tamaño, interlineado y saltos de línea según el área útil; impedir que el texto invada el nombre del personaje o salga del panel.
7. **Transición atómica:** preparar fondo y traducción fuera del hilo principal y publicar ambos juntos, usando una generación de diálogo para descartar resultados antiguos.
8. **Fallback reversible:** si la confianza OCR/traducción es baja, conservar el cuadro original y mostrar un indicador discreto en lugar de borrar texto que no se pudo reconstruir.

Crear un corpus de capturas antes de ajustar parámetros visuales. Cada cambio debe compararse con imágenes de referencia y pruebas de regresión.

## 5. MediaProjection y overlays en Android 16

Lo que ya está:
- callback de parada y limpieza de recursos;
- callback de resize que reemplaza ImageReader y redimensiona VirtualDisplay;
- captura de frames con acquireLatestImage y cierre en finally;
- captura limpia temporal para evitar realimentación del overlay;
- timeout para restaurar la capa si no llega un frame.

Lo que falta endurecer:
1. Añadir manejo de `onCapturedContentVisibilityChanged`: pausar OCR y decidir la visibilidad del overlay cuando el usuario comparte una ventana y esta deja de estar visible.
2. Añadir un contador de generación de captura. Cada resize invalida frames y resultados OCR de generaciones anteriores.
3. Probar carreras entre callback de resize, ImageReader listener, OCR en curso y onStop. Ningún Bitmap, Image ni Surface debe liberarse mientras siga en uso.
4. Centralizar la propiedad de recursos de cada sesión: MediaProjection, VirtualDisplay, ImageReader y Surface se crean y destruyen una sola vez.
5. Mantener una única llamada a createVirtualDisplay por token y pedir consentimiento nuevo para una sesión nueva.
6. Medir el coste del ocultamiento temporal. Probar experimentalmente `FLAG_SECURE` en la ventana del overlay para evitar que la propia traducción aparezca en la captura, pero no activarlo por defecto hasta comprobar que no produce recortes, cuadros negros ni incompatibilidades del fabricante.
7. Añadir pruebas de rotación, cambio de tamaño, cambio entre captura de pantalla completa y ventana, detención desde el sistema, pantalla bloqueada y revocación de permiso.

## 6. Pilares de estabilidad del proyecto

- **Pilar A: reproducibilidad.** Capturas de prueba versionadas, transcripciones de referencia y configuración exacta del dispositivo.
- **Pilar B: contratos.** Interfaces claras entre captura, OCR, agrupación, glosario, traducción y renderizado.
- **Pilar C: memoria.** Límites para bitmaps, colas acotadas, liberación explícita y una sola inferencia activa.
- **Pilar D: concurrencia.** Resultados etiquetados por generación; nada antiguo puede sobrescribir el diálogo nuevo.
- **Pilar E: degradación segura.** Fallback CPU, overlay reversible y no borrar el original ante baja confianza.
- **Pilar F: observabilidad.** p50/p95, RAM, temperatura, descartes, fallos por etapa y exportación de diagnóstico sin capturas privadas por defecto.
- **Pilar G: compatibilidad.** Android 16, ARM64, alineación 16 KB, permisos y sesiones MediaProjection.
- **Pilar H: canon lingüístico.** Términos con fuente primaria, nivel de confianza, contexto y pruebas para evitar traducciones inconsistentes.

## 7. Puertas de aceptación

- CI Android y Python verdes.
- Tests de unidad y pruebas de recursos/concurrencia verdes.
- 50 capturas de referencia con CER y latencia documentadas.
- Sesión de 15 minutos sin cierre, bloqueo ni crecimiento continuo de memoria.
- Sin traducciones antiguas, nombres de personajes alterados ni UI traducida por error.
- El usuario confirma en el Vivo que el panel se ve natural y que no hay parpadeo molesto.

## Fuentes técnicas

- PaddleOCR PP-OCRv6: https://www.paddleocr.ai/latest/en/version3.x/algorithm/PP-OCRv6/PP-OCRv6.html
- PaddleOCR Android ONNX demo: https://github.com/PaddlePaddle/PaddleOCR/blob/main/docs/version3.x/inference_deployment/cross_platform/android_deployment.en.md
- PP-OCRv6 Android reference implementation: https://github.com/PaddlePaddle/PaddleOCR
- ONNX Runtime NNAPI: https://onnxruntime.ai/docs/execution-providers/NNAPI-ExecutionProvider.html
- Qualcomm QNN EP: https://github.com/onnxruntime/onnxruntime-qnn
- Android MediaProjection: https://developer.android.com/media/grow/media-projection
- Android WindowManager FLAG_SECURE: https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE
- FGO official battle system: https://www.fate-go.jp/howto/system.html
