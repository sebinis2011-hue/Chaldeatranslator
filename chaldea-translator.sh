#!/data/data/com.termux/files/usr/bin/bash
#
# ChaldeaTranslator - motor de traduccion local con llama.cpp.
#
# Modos:
#   ./chaldea-translator.sh serve   Carga el modelo una sola vez (llama-server).
#   ./chaldea-translator.sh         Lee texto por stdin y traduce.
#   ./chaldea-translator.sh stop    Detiene el servidor.
#
# El modo serve evita recargar el modelo en cada ejecucion, que es la causa
# principal de la lentitud. Si el servidor no esta activo, la traduccion
# recurre al modo de una sola ejecucion (llama-cli). Los hilos se toman de
# los nucleos disponibles; define CHALDEA_THREADS para fijarlos.

MODEL="${CHALDEA_MODEL:-$HOME/.cache/huggingface/hub/models--IndexTeam--Index-Translate-2B-GGUF/snapshots/3a0eca6ce931d88d00614d427ab3ed8ff0743902/Index-Translate-2B.Q4_K_M.gguf}"

LLAMA_DIR="${CHALDEA_LLAMA_DIR:-$HOME/llama.cpp}"
LLAMA_CLI="$LLAMA_DIR/build/bin/llama-cli"
LLAMA_SERVER="$LLAMA_DIR/build/bin/llama-server"

HOST="127.0.0.1"
PORT="${CHALDEA_PORT:-8080}"
TMP_DIR="${TMPDIR:-/tmp}"
PID_FILE="$TMP_DIR/chaldea-translator.pid"
LOG_FILE="$TMP_DIR/chaldea-translator.log"

CTX="${CHALDEA_CTX:-2048}"
MAX_TOKENS="${CHALDEA_MAX_TOKENS:-256}"

if command -v nproc >/dev/null 2>&1; then
    CPU_COUNT="$(nproc)"
else
    CPU_COUNT=4
fi
THREADS="${CHALDEA_THREADS:-$CPU_COUNT}"

if [ ! -f "$MODEL" ]; then
    echo "Error: no se encuentra el modelo en $MODEL" >&2
    echo "Define CHALDEA_MODEL con la ruta a tu archivo GGUF." >&2
    exit 1
fi

server_pid() {
    [ -f "$PID_FILE" ] || return 1
    cat "$PID_FILE"
}

server_up() {
    local pid
    pid="$(server_pid)" || return 1
    kill -0 "$pid" 2>/dev/null
}

start_server() {
    if server_up; then
        echo "El servidor ya esta activo (pid $(server_pid), puerto $PORT)."
        return 0
    fi

    echo "================================"
    echo "     CHALDEA TRANSLATOR"
    echo "================================"
    echo "Cargando el modelo una sola vez (llama-server)..."
    echo "Hilos: $THREADS   Puerto: $PORT"

    nohup "$LLAMA_SERVER" \
        -m "$MODEL" \
        --host "$HOST" \
        --port "$PORT" \
        -t "$THREADS" \
        -c "$CTX" \
        --jinja \
        >"$LOG_FILE" 2>&1 &
    echo $! >"$PID_FILE"

    # Espera a que el servidor quede listo.
    local i
    for i in $(seq 1 120); do
        if curl -s "http://$HOST:$PORT/health" >/dev/null 2>&1; then
            echo "Servidor listo en el puerto $PORT."
            return 0
        fi
        if ! server_up; then
            echo "Error: el servidor se detuvo al arrancar. Revisa $LOG_FILE" >&2
            return 1
        fi
        sleep 1
    done

    echo "Aviso: el servidor tardo en responder. Revisa $LOG_FILE" >&2
}

stop_server() {
    if ! server_up; then
        echo "No hay servidor activo."
        rm -f "$PID_FILE"
        return 0
    fi

    local pid
    pid="$(server_pid)"
    kill "$pid" 2>/dev/null
    rm -f "$PID_FILE"
    echo "Servidor detenido (pid $pid)."
}

build_prompt() {
    cat <<EOF
Traduce el siguiente texto al español latino natural. Conserva los nombres propios y la terminología de Fate: Master, Servant y Noble Phantasm. Traduce 令呪 como Hechizo de Comando y 聖杯戦争 como Guerra del Santo Grial. Respeta la personalidad y las emociones de los personajes. Traduce todo el texto sin omitir ni repetir frases. Devuelve solamente la traducción.

$1
EOF
}

translate_via_server() {
    local prompt="$1"
    python3 - "$prompt" "$PORT" "$MAX_TOKENS" <<'PY'
import json
import sys
import urllib.request

prompt, port, max_tokens = sys.argv[1], sys.argv[2], int(sys.argv[3])
payload = json.dumps({
    "messages": [{"role": "user", "content": prompt}],
    "temperature": 0,
    "max_tokens": max_tokens,
    "stream": False,
    "chat_template_kwargs": {"enable_thinking": False},
}).encode("utf-8")

request = urllib.request.Request(
    f"http://127.0.0.1:{port}/v1/chat/completions",
    data=payload,
    headers={"Content-Type": "application/json"},
)

with urllib.request.urlopen(request, timeout=600) as response:
    data = json.load(response)

print(data["choices"][0]["message"]["content"].strip())
PY
}

translate_via_cli() {
    local prompt="$1"
    "$LLAMA_CLI" \
        -m "$MODEL" \
        --jinja \
        --chat-template-kwargs '{"enable_thinking":false}' \
        --temp 0 \
        -c "$CTX" \
        -t "$THREADS" \
        -n "$MAX_TOKENS" \
        -p "$prompt" \
        --no-conversation \
        2>/dev/null
}

read_input() {
    local input=""
    local line
    while IFS= read -r line; do
        [ "$line" = "FIN" ] && break
        input+="$line"$'\n'
    done
    printf '%s' "$input"
}

case "${1:-translate}" in
    serve)
        start_server
        ;;
    stop)
        stop_server
        ;;
    translate|"")
        INPUT="$(read_input)"

        if [ -z "$INPUT" ]; then
            echo "No se introdujo ningún texto."
            exit 1
        fi

        PROMPT="$(build_prompt "$INPUT")"

        if server_up; then
            translate_via_server "$PROMPT"
        else
            translate_via_cli "$PROMPT"
        fi
        ;;
    *)
        echo "Uso: $0 [serve|stop]" >&2
        exit 2
        ;;
esac
