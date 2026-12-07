# Desarrollo y ejecución local

## Android con Termux (sin nube)

El modo local ejecuta dos procesos dentro de Termux:

1. \`llama-server\` carga **Index Translate 2B Q4_K_M**, el único modelo registrado y recomendado para este proyecto.
2. FastAPI conecta con ese motor y expone ChaldeaTranslator en \`127.0.0.1:8000\`.

Todo permanece en el teléfono. Los puertos están vinculados a loopback, no se publican a otros dispositivos de la red.

## Modelo admitido

| Identificador | Modelo | Archivo GGUF |
|---|---|---|
| \`index_translate_2b\` | Index Translate 2B | \`Index-Translate-2B.Q4_K_M.gguf\` |

Se conserva un solo modelo para evitar duplicar descargas, consumo de almacenamiento y configuraciones que no han sido validadas en este proyecto. Qwen no forma parte del registro ni se selecciona como alternativa.

El repositorio no incluye los pesos GGUF ni los descarga automáticamente. Usa una copia legítima del modelo y comprueba su licencia y procedencia antes de descargarla.

La ruta predeterminada es:

\`\`\`bash
$HOME/models/Index-Translate-2B.Q4_K_M.gguf
\`\`\`

Puedes consultar el registro y la ruta que resolverá el lanzador:

\`\`\`bash
.venv/bin/python -m core.model_registry list
.venv/bin/python -m core.model_registry resolve
\`\`\`

Para usar otra ubicación del mismo modelo, define \`CHALDEA_MODEL_PATH\`. No cambia el modelo admitido:

\`\`\`bash
CHALDEA_MODEL_PATH="$HOME/Downloads/Index-Translate-2B.Q4_K_M.gguf" \\
  bash scripts/termux-local.sh start
\`\`\`

## Traducción literaria

Los prompts usan el formato de restricciones \`instTrans\` documentado por el equipo de Index-Translate:

- **Hard constraints**: fidelidad completa, ausencia de omisiones o añadidos, preservación de estructura y mapeos terminológicos obligatorios del glosario Fate.
- **Notes**: español latinoamericano natural (es-419), registro del tipo de contenido, voz del personaje y contexto narrativo.
- Solo se inyectan entradas del glosario cuyos términos fuente aparecen en el fragmento. Los términos contextuales se presentan como orientación, no como sustituciones ciegas.
- La solicitud a llama.cpp usa temperatura \`0\` y \`enable_thinking=false\`, siguiendo la guía de inferencia de Index-Translate para traducción directa.

Esto adapta el formato de instrucciones del modelo; no garantiza por sí solo una traducción literaria perfecta. La calidad real debe revisarse con fragmentos de prueba y referencias humanas aprobadas. Consulta [el protocolo de calidad](TRANSLATION_QUALITY.md).

## Requisitos

- Termux actualizado, instalado desde una fuente oficial del proyecto.
- Android ARM64 (aarch64).
- Espacio libre suficiente para clonar y compilar llama.cpp, instalar dependencias y almacenar el GGUF de Q4_K_M.

## Instalación

\`\`\`bash
bash scripts/termux-setup.sh
\`\`\`

El script instala Clang, CMake, Git, Python, curl y \`libandroid-spawn\`; clona llama.cpp si aún no existe; compila \`llama-server\` y prepara un entorno virtual Python. No instala servicios remotos ni descarga pesos del modelo.

## Inicio y configuración

Con el GGUF en \`$HOME/models/\`:

\`\`\`bash
bash scripts/termux-local.sh start
\`\`\`

El identificador predeterminado es \`index_translate_2b\`. Si se define un identificador desconocido (por ejemplo, uno retirado), el lanzador se detiene con un error claro en lugar de cambiar silenciosamente de modelo.

Variables de entorno:

- \`CHALDEA_MODEL_ID=index_translate_2b\`: identificador del modelo registrado.
- \`CHALDEA_MODEL_PATH\`: ubicación alternativa del mismo GGUF.
- \`CHALDEA_CTX_SIZE=2048\`: contexto predeterminado; baja a 1024 si falta memoria.
- \`CHALDEA_THREADS=4\`: hilos de CPU.
- \`CHALDEA_BUILD_JOBS=2\`: hilos de compilación.

## Control y diagnóstico

\`\`\`bash
bash scripts/termux-local.sh status
bash scripts/termux-local.sh logs
bash scripts/termux-local.sh stop
\`\`\`

La clave de la API se genera localmente y se guarda con permisos privados en \`$HOME/.config/chaldeatranslator/api.key\`. No la publiques ni la subas a Git. Los registros quedan en \`$HOME/.local/share/chaldeatranslator/logs/\`.

La API y llama.cpp se enlazan a \`127.0.0.1\` exclusivamente. No cambies el host a \`0.0.0.0\` para usarlo desde Internet sin una revisión de seguridad adicional.

## Límites reales

- El lanzador usa CPU por defecto; no promete aceleración GPU en Termux.
- La velocidad depende del teléfono, la cuantización, el contexto y la memoria disponible.
- Android puede detener procesos en segundo plano por batería o memoria. Mantén Termux abierto mientras traduces.
- OCR contextual y memoria persistente todavía no forman parte del modo local.
