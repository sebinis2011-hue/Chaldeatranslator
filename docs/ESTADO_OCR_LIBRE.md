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

## Optimización de RAM y tamaño (CI run 52134945452, verde)

| APK | Antes | Ahora |
| --- | --- | --- |
| debug | 102,8 MB | 85,9 MB (sin ML Kit) |
| release (R8 + recursos reducidos, es/en) | no existía | 62,6 MB |

Lo que queda grande: `libopencv_java5.so` 32,7 MB (52 % del release) y `libonnxruntime.so` 17,9 MB. OpenCV solo se usa para redimensionar, umbrales, contornos, perspectiva e inpainting; reescribirlo en Kotlin/C++ propio ahorraría ~30 MB pero toca todo el camino del OCR y no se puede probar sin el teléfono, así que NO se hizo.

RAM (cambios, sin medir en dispositivo):
- `MemoryProfile`: con menos de 3 GB de RAM el contexto de llama.cpp baja de 2048 a 1024, el lote de 512 a 256, el OCR usa 1 hilo y un solo motor ONNX (Paddle, sin Meiki).
- ONNX Runtime: sin arena de CPU ni optimización de patrón de memoria, para no retener el pico de memoria.
- Perfil de memoria con pruebas JVM (`MemoryProfileTest`).

**Límite honesto:** un Android de 1 GB de RAM no puede ejecutar Hy-MT 1.8B. El GGUF Q8_0 pesa ~1,9 GB y Q4_K_M ~1,1 GB, más que toda la RAM. El perfil bajo ayuda en 2-3 GB. Para 1 GB hace falta un modelo ≤0,5B (peor calidad) o traducción sin LLM; no está implementado.

## Glosario frente a Atlas Academy
- `fate.json`: 180 términos curados a mano. `atlas_names.json`: 5514 nombres (477 servants, 2737 CE, 239 command codes, 28 mystic codes, 1394 objetos, 596 eventos, 40 capítulos), generado el 2026-12-25 por `scripts/build_atlas_glossary.py`.
- NO tiene «todo el contenido» de Atlas: por diseño solo nombres, sin habilidades, Noble Phantasms, enemigos, misiones, perfiles ni historia. No pude comparar con la API en vivo desde este entorno (descarga completa bloqueada); el recuento exacto de servants actuales no está verificado.
- Nada de lo anterior se borró; no encontré funciones claramente sin uso que borrar con seguridad (lo único eliminado fue ML Kit).
