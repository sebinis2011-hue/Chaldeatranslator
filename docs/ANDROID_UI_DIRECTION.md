# Android UI direction — Operations Console

Estado: prototipo visual en una rama experimental. No representa una versión funcional de inferencia.

## Objetivo

Esta línea desarrolla una experiencia Android nativa distinta del flujo de Termux. Termux conserva su enfoque de terminal y ejecución local; esta variante explora una interfaz de aplicación orientada a sesiones de traducción, estado del motor y recursos narrativos.

## Identidad visual

- Concepto: consola de operaciones de Chaldea, no una terminal de comandos.
- Paleta: azul noche, paneles azul pizarra, acento dorado y estado secundario menta.
- Jerarquía: estado del motor → nueva traducción → perfil narrativo → resultado.
- Navegación: tres destinos principales (Traducir, Biblioteca y Ajustes).
- Diseño móvil: tarjetas apiladas, controles grandes y contenido desplazable.

## Funciones visibles en el prototipo

- Selector de idioma origen/destino.
- Entrada de texto original.
- Perfiles Diálogo, Narración, Pensamiento y Habilidad.
- Panel de estado del modelo Index Translate 2B.
- Espacios para resultado, biblioteca e información de privacidad.

## Límites explícitos

- El botón no ejecuta inferencia: solo valida que haya texto y comunica el estado real del prototipo.
- El motor JNI de llama.cpp no está conectado.
- No hay historial persistente, gestor de modelos, OCR ni sincronización.
- La biblioteca muestra estados vacíos honestos; no se inventan traducciones de ejemplo.
- No se ha verificado aún la compilación en CI ni en un dispositivo real.

## Principios de arquitectura para la siguiente fase

1. Mantener el motor de inferencia detrás de `InferenceEngine`; la UI nunca debe llamar JNI directamente.
2. Usar estado unidireccional: eventos de UI hacia ViewModel y estado observable hacia Compose.
3. Separar historial/glosario/configuración de las pantallas mediante repositorios.
4. Persistir primero en local; cualquier función de red futura debe ser opcional y explicada.
5. Medir RAM, temperatura, latencia y consumo antes de activar opciones de inferencia.
6. Mantener la paridad de perfiles y glosario con el núcleo Python mediante fixtures de prueba.

## Fuentes de diseño y arquitectura

- Android Developers — Compose UI architecture: https://developer.android.com/develop/ui/compose/architecture
- Android Developers — Offline-first data layer: https://developer.android.com/topic/architecture/data-layer/offline-first
- Android Developers — Data layer: https://developer.android.com/topic/architecture/data-layer
- Android Developers — Architecture recommendations: https://developer.android.com/topic/architecture/recommendations

## Próxima puerta de calidad

La primera meta es que `:app:testDebugUnitTest` y `:app:assembleDebug` pasen en GitHub Actions. Después se revisarán accesibilidad, tamaños de pantalla, navegación, estado de proceso y rendimiento antes de conectar el modelo.
