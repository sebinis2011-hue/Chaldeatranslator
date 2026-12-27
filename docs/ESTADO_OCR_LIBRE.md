# Estado: OCR libre, sin telemetría y reemplazo del texto

Rama: `fix/ocr-libre-reemplazo-es` (base `70b891b`). `main` no se toca.

## Hecho
- Retirado Google ML Kit (dependencia, `MlKitLatinOcrEngine`, texto de la UI). El inglés (NA) usa PaddleOCR PP-OCRv6-small (Apache-2.0, ONNX Runtime), ya incluido. Meiki solo lee japonés, así que en modo NA se usa Paddle solo.
- Auditoría: ML Kit era el único componente de telemetría/propietario del repo. Nuevo `scripts/check_no_telemetry.sh` y comprobación del manifiesto fusionado en CI.
- Reemplazo del texto: la zona ampliada se rellenaba con un color plano (media de 8 puntos) que no casaba con paneles en degradado. Ahora `PanelColorModel` (medianas de las franjas encima/debajo del texto) y `PatchBackgroundDrawable` dibuja un degradado vertical que continúa el parche reconstruido.

## Pruebas
- JVM: `PanelColorModelTest` (5 casos) añadido; se ejecuta en CI (`gradle :app:testDebugUnitTest`). No hay Gradle/SDK local.
- Banco Python sintético (no está en el repo): el inpainting actual ya quita el japonés en recortes limpios (0,2 % de texto restante). El modelo de fondo reduce el error ~6x en paneles planos/degradados, pero empeora en arte oscuro, por eso se mantiene Telea para el parche.

## Pendiente / no verificado
- **La causa real en el teléfono no está confirmada.** Hipótesis: costura del relleno plano (corregida aquí), caja OCR que no cubre todo el contorno, parpadeo por la ocultación de 120 ms, restauración OpenCV en el hilo principal. Hace falta probar el APK en el Vivo Y39.
- Velocidad y precisión del inglés con Paddle frente a ML Kit sin medir en el dispositivo (la literatura dice: más preciso, más lento).
- F-Droid: `onnxruntime-android` y `opencv` son binarios precompilados; hay que revisar si hace falta compilarlos desde fuente.
