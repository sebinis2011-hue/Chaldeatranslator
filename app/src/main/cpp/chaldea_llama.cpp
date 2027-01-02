#include <atomic>
#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cstdint>
#include <fstream>
#include <mutex>
#include <string>
#include <vector>
#include <llama.h>

#define TAG "ChaldeaLlama"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
llama_model * g_model = nullptr;
llama_context * g_context = nullptr;
int32_t g_context_size = 2048;
int32_t g_threads = 4;
bool g_use_chat_template = false;
// Set from Kotlin when the line being translated has already left the screen.
std::atomic<bool> g_abort{false};
bool g_backend_initialized = false;

// Tokens of the prompt whose key/value pairs are currently resident in the
// context. Consecutive translations share a long instruction/glossary preamble,
// so this lets us reuse that prefix instead of re-running its prefill.
std::vector<llama_token> g_cached_prompt_tokens;

// A model that ignores the end-of-generation token can keep writing the prompt
// template back. These markers halt generation instead of burning the whole
// token budget, which used to take minutes on-device.
constexpr const char * kStopMarkers[] = {
    "</source_text>",
    "<source_text>",
    // Our own prompt headers. They must match even when they sit at position 0
    // of the output: a completion model that ignores the prompt starts echoing
    // from the very first prompt line, which has no preceding newline, so a
    // "\n"-prefixed marker would miss the echo and it would be shown on screen
    // as a bogus "translation". (The batch tag "[[OCR_" is intentionally NOT a
    // stop marker: legitimate batch output starts with it.)
    "Translate the following text into",
    "Translate the following segment",
    "INSTRUCCIONES DE TRADUCCIÓN",
    "TEXTO ORIGINAL",
    "INSTRUCCIONES DE CORRECCIÓN OCR",
    "TEXTO OCR",
    // Marcas propias del formato de traducción: algunos modelos envuelven el
    // resultado en <translated_text>…</translated_text> y un modelo pequeño
    // devuelve también el cierre de estas cabeceras como eco. Cortarlas evita
    // mostrar "TRADUCCIÓN:" o "</translated_text>" en pantalla.
    "TRADUCCIÓN:",
    "<translated_text>",
    "</translated_text>",
    "TEXTO CORREGIDO:",
    "INFORME DEL REVISOR",
    // Chat turn terminators. Some GGUF conversions do not register the model's
    // end-of-turn token as EOG, so generation keeps going until the token
    // budget is exhausted. Matching these strings stops it right after the
    // translation and removes the wasted tokens that dominated latency.
    "<|im_end|>",
    "<|im_start|>",
    "<|eot_id|>",
    "<|endoftext|>",
    "<|end_of_text|>",
    "<|end|>",
    "</s>",
};

void throw_java(JNIEnv * env, const char * message) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls) env->ThrowNew(cls, message);
}

std::string jstring_to_string(JNIEnv * env, jstring value) {
    if (!value) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

// JNI NewStringUTF expects Modified UTF-8, while llama.cpp emits standard UTF-8.
// Convert complete code points to UTF-16 so Japanese and supplementary Unicode
// characters never cross the JNI boundary as malformed Modified UTF-8.
std::u16string utf8_to_utf16(const std::string & input) {
    std::u16string output;
    output.reserve(input.size());
    size_t i = 0;
    while (i < input.size()) {
        const auto first = static_cast<uint8_t>(input[i]);
        uint32_t codepoint = 0xfffd;
        size_t length = 1;
        if (first <= 0x7f) {
            codepoint = first;
        } else if (first >= 0xc2 && first <= 0xdf && i + 1 < input.size()) {
            const auto b1 = static_cast<uint8_t>(input[i + 1]);
            if ((b1 & 0xc0) == 0x80) {
                codepoint = ((first & 0x1f) << 6) | (b1 & 0x3f);
                length = 2;
            }
        } else if (first >= 0xe0 && first <= 0xef && i + 2 < input.size()) {
            const auto b1 = static_cast<uint8_t>(input[i + 1]);
            const auto b2 = static_cast<uint8_t>(input[i + 2]);
            const bool validContinuation = (b1 & 0xc0) == 0x80 && (b2 & 0xc0) == 0x80;
            const bool validScalar = !(first == 0xe0 && b1 < 0xa0) &&
                                     !(first == 0xed && b1 >= 0xa0);
            if (validContinuation && validScalar) {
                codepoint = ((first & 0x0f) << 12) | ((b1 & 0x3f) << 6) | (b2 & 0x3f);
                length = 3;
            }
        } else if (first >= 0xf0 && first <= 0xf4 && i + 3 < input.size()) {
            const auto b1 = static_cast<uint8_t>(input[i + 1]);
            const auto b2 = static_cast<uint8_t>(input[i + 2]);
            const auto b3 = static_cast<uint8_t>(input[i + 3]);
            const bool validContinuation = (b1 & 0xc0) == 0x80 &&
                                           (b2 & 0xc0) == 0x80 &&
                                           (b3 & 0xc0) == 0x80;
            const bool validScalar = !(first == 0xf0 && b1 < 0x90) &&
                                     !(first == 0xf4 && b1 > 0x8f);
            if (validContinuation && validScalar) {
                codepoint = ((first & 0x07) << 18) | ((b1 & 0x3f) << 12) |
                            ((b2 & 0x3f) << 6) | (b3 & 0x3f);
                length = 4;
            }
        }
        i += length;
        if (codepoint <= 0xffff) {
            output.push_back(static_cast<char16_t>(codepoint));
        } else {
            codepoint -= 0x10000;
            output.push_back(static_cast<char16_t>(0xd800 + (codepoint >> 10)));
            output.push_back(static_cast<char16_t>(0xdc00 + (codepoint & 0x3ff)));
        }
    }
    return output;
}

jstring new_java_string(JNIEnv * env, const std::string & utf8) {
    const std::u16string utf16 = utf8_to_utf16(utf8);
    return env->NewString(
        reinterpret_cast<const jchar *>(utf16.data()),
        static_cast<jsize>(utf16.size())
    );
}

// Decodes tokens[start..end) into the context. Tokens before `start` are assumed
// to be already present in the key/value cache with their original positions.
int decode_tokens(const std::vector<llama_token> & tokens, int32_t start) {
    if (!g_context) return -1;

    // llama_decode cannot accept more than ctx_params.n_batch tokens per call.
    // Long translation prompts must be prefilled in bounded chunks.
    constexpr int32_t kDecodeBatch = 512;
    const int32_t total = static_cast<int32_t>(tokens.size());
    if (start >= total) return 0;
    for (int32_t offset = start; offset < total; offset += kDecodeBatch) {
        const int32_t count = std::min(kDecodeBatch, total - offset);
        llama_batch batch = llama_batch_init(count, 0, 1);
        if (!batch.token || !batch.pos || !batch.n_seq_id || !batch.seq_id || !batch.logits) {
            llama_batch_free(batch);
            return -1;
        }
        for (int32_t i = 0; i < count; ++i) {
            const int32_t position = offset + i;
            batch.token[i] = tokens[static_cast<size_t>(position)];
            batch.pos[i] = position;
            batch.n_seq_id[i] = 1;
            batch.seq_id[i][0] = 0;
            batch.logits[i] = (position == total - 1);
        }
        batch.n_tokens = count;
        const int result = llama_decode(g_context, batch);
        llama_batch_free(batch);
        if (result != 0) {
            LOGE("llama_decode prompt prefill failed: ret=%d offset=%d count=%d total=%d",
                 result, offset, count, total);
            return result;
        }
    }
    return 0;
}

std::string apply_chat_template(const std::string & prompt) {
    // HY-MT / Index-Translate are completion-style and require the raw prompt.
    // Qwen2.5 Instruct uses its model-declared chat template and assistant
    // generation prompt. Never guess a template when the GGUF has none.
    if (!g_use_chat_template || !g_model) return prompt;
    const char * tmpl = llama_model_chat_template(g_model, nullptr);
    if (!tmpl) return prompt;
    llama_chat_message message = {"user", prompt.c_str()};
    std::vector<char> formatted(std::max<size_t>(4096, prompt.size() * 4 + 1024));
    int32_t length = llama_chat_apply_template(
        tmpl, &message, 1, true, formatted.data(), static_cast<int32_t>(formatted.size())
    );
    if (length < 0) return prompt;
    if (static_cast<size_t>(length) >= formatted.size()) {
        formatted.resize(static_cast<size_t>(length) + 1);
        length = llama_chat_apply_template(
            tmpl, &message, 1, true, formatted.data(), static_cast<int32_t>(formatted.size())
        );
    }
    if (length < 0 || static_cast<size_t>(length) >= formatted.size()) return prompt;
    return std::string(formatted.data(), static_cast<size_t>(length));
}
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_sebinis2011_chaldeatranslator_inference_LlamaCppEngine_nativeLoadModel(
    JNIEnv * env, jobject, jstring jpath, jint context_size, jint threads, jboolean use_chat_template
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model || g_context) {
        throw_java(env, "Ya existe un modelo cargado.");
        return nullptr;
    }
    const std::string path = jstring_to_string(env, jpath);
    if (path.empty()) {
        throw_java(env, "La ruta del modelo está vacía.");
        return nullptr;
    }
    {
        std::ifstream modelFile(path, std::ios::binary);
        char magic[4] = {};
        if (!modelFile.read(magic, sizeof(magic)) ||
            magic[0] != 'G' || magic[1] != 'G' || magic[2] != 'U' || magic[3] != 'F') {
            throw_java(env, "El archivo seleccionado no contiene una cabecera GGUF válida.");
            return nullptr;
        }
    }
    if (!g_backend_initialized) {
        llama_backend_init();
        g_backend_initialized = true;
    }
    g_context_size = std::clamp(static_cast<int32_t>(context_size), 512, 8192);
    g_threads = std::clamp(static_cast<int32_t>(threads), 1, 8);
    g_use_chat_template = use_chat_template == JNI_TRUE;

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0; // Portable CPU baseline; backend acceleration is a separate tested step.
    g_model = llama_model_load_from_file(path.c_str(), model_params);
    if (!g_model) {
        throw_java(env, "llama.cpp no pudo abrir el GGUF. Comprueba el archivo y su arquitectura.");
        return nullptr;
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(g_context_size);
    // Larger physical batches shorten prompt prefill, which dominates latency
    // on CPU-only devices.
    ctx_params.n_batch = 512;
    ctx_params.n_ubatch = 512;
    ctx_params.n_threads = g_threads;
    ctx_params.n_threads_batch = g_threads;
    g_context = llama_init_from_model(g_model, ctx_params);
    if (!g_context) {
        llama_model_free(g_model);
        g_model = nullptr;
        throw_java(env, "No se pudo reservar memoria para el contexto de inferencia.");
        return nullptr;
    }

    g_cached_prompt_tokens.clear();
    const std::string info = std::string("llama.cpp · CPU · ") + llama_print_system_info();
    LOGI("Loaded GGUF: %s", path.c_str());
    return new_java_string(env, info);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_sebinis2011_chaldeatranslator_inference_LlamaCppEngine_nativeGenerate(
    JNIEnv * env, jobject, jstring jprompt, jint max_tokens
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_context) {
        throw_java(env, "No hay ningún modelo GGUF cargado.");
        return nullptr;
    }
    const std::string prompt = jstring_to_string(env, jprompt);
    if (prompt.empty()) {
        throw_java(env, "El prompt está vacío.");
        return nullptr;
    }
    const std::string formatted = apply_chat_template(prompt);
    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    const int32_t required = -llama_tokenize(
        vocab, formatted.c_str(), static_cast<int32_t>(formatted.size()),
        nullptr, 0, true, true
    );
    if (required <= 0 || required >= g_context_size - 8) {
        throw_java(env, "El prompt supera el contexto disponible del modelo.");
        return nullptr;
    }
    std::vector<llama_token> tokens(static_cast<size_t>(required));
    const int32_t token_count = llama_tokenize(
        vocab, formatted.c_str(), static_cast<int32_t>(formatted.size()),
        tokens.data(), static_cast<int32_t>(tokens.size()), true, true
    );
    if (token_count <= 0) {
        throw_java(env, "No se pudo tokenizar el prompt.");
        return nullptr;
    }
    tokens.resize(static_cast<size_t>(token_count));

    // Reuse the key/value cache for the longest common prefix shared with the
    // previous prompt. The instruction/glossary/context preamble repeats across
    // consecutive translations, so only the changed suffix is decoded again.
    llama_memory_t memory = llama_get_memory(g_context);
    int32_t common = 0;
    const int32_t cached = static_cast<int32_t>(g_cached_prompt_tokens.size());
    while (common < cached && common < token_count &&
           g_cached_prompt_tokens[static_cast<size_t>(common)] ==
               tokens[static_cast<size_t>(common)]) {
        ++common;
    }
    // Always re-decode at least the last token so sampling sees fresh logits.
    if (common >= token_count) common = token_count - 1;
    if (common < 0) common = 0;
    llama_memory_seq_rm(memory, 0, common, -1);

    const int decode_result = decode_tokens(tokens, common);
    if (decode_result != 0) {
        const std::string error = "llama.cpp falló al procesar el prompt (llama_decode=" +
                                  std::to_string(decode_result) + ").";
        throw_java(env, error.c_str());
        return nullptr;
    }
    g_cached_prompt_tokens = tokens;

    // Keep generation inside the configured context window. The old code
    // bounded the prompt but could still request more output tokens than fit.
    const int32_t context_remaining = g_context_size - token_count - 1;
    if (context_remaining <= 0) {
        throw_java(env, "No queda espacio en el contexto para generar la traducción.");
        return nullptr;
    }

    llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
    llama_sampler * sampler = llama_sampler_chain_init(sampler_params);
    if (!sampler) {
        throw_java(env, "No se pudo crear la cadena de muestreo de llama.cpp.");
        return nullptr;
    }
    // Muestreo recomendado por la tarjeta oficial de Hy-MT3
    // (temperature 0.7, top_p 0.6, top_k 20, repetition_penalty 1.05). El
    // decodificado puramente greedy anterior entraba en bucles de repetición:
    // un modelo pequeño de traducción se quedaba repitiendo la misma frase y
    // las cabeceras del prompt en vez de traducir. La penalización rompe esas
    // repeticiones y el muestreo por temperatura impide que vuelva a colapsar
    // en el token más probable una y otra vez.
    const int32_t vocab_size = llama_vocab_n_tokens(vocab);
    llama_sampler_chain_add(sampler, llama_sampler_init_penalties(
        vocab_size, /*penalty_last_n=*/64, /*penalty_repeat=*/1.05f,
        /*penalty_freq=*/0.0f, /*penalty_present=*/0.0f));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(20));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.6f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    const int32_t requested_limit = std::clamp(static_cast<int32_t>(max_tokens), 1, 2048);
    const int32_t limit = std::min(requested_limit, context_remaining);
    std::vector<char> piece(8192);
    for (int32_t i = 0; i < limit && !g_abort.load(); ++i) {
        const llama_token token = llama_sampler_sample(sampler, g_context, -1);
        llama_sampler_accept(sampler, token);
        if (llama_vocab_is_eog(vocab, token)) break;

        int32_t n = llama_token_to_piece(vocab, token, piece.data(),
                                         static_cast<int32_t>(piece.size()), 0, true);
        if (n < 0) {
            piece.resize(static_cast<size_t>(-n) + 1);
            n = llama_token_to_piece(vocab, token, piece.data(),
                                     static_cast<int32_t>(piece.size()), 0, true);
        }
        if (n > 0) output.append(piece.data(), static_cast<size_t>(n));

        // Halt as soon as the model starts echoing the prompt template back.
        // Truncate at the EARLIEST matching marker: a full prompt echo contains
        // several of them, and cutting at the first byte leaves an empty result
        // (which the Kotlin side then retries with the minimal prompt).
        size_t stop_at = std::string::npos;
        for (const char * marker : kStopMarkers) {
            const size_t at = output.find(marker);
            if (at != std::string::npos && at < stop_at) stop_at = at;
        }
        // A translation never needs a blank line: after one, a small model is
        // only adding notes or a second version, which costs seconds.
        const size_t first_text = output.find_first_not_of(" \r\n\t");
        if (first_text != std::string::npos) {
            stop_at = std::min(stop_at, output.find("\n\n", first_text));
        }
        if (stop_at != std::string::npos) {
            output.resize(stop_at);
            break;
        }

        llama_token next = token;
        llama_batch batch = llama_batch_get_one(&next, 1);
        if (llama_decode(g_context, batch) != 0) {
            llama_sampler_free(sampler);
            throw_java(env, "llama.cpp falló durante la generación.");
            return nullptr;
        }
    }
    llama_sampler_free(sampler);
    return new_java_string(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_com_sebinis2011_chaldeatranslator_inference_LlamaCppEngine_nativeSetAbort(
    JNIEnv *, jobject, jboolean abort_generation
) {
    g_abort.store(abort_generation == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_sebinis2011_chaldeatranslator_inference_LlamaCppEngine_nativeUnloadModel(
    JNIEnv *, jobject
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_context) {
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_cached_prompt_tokens.clear();
    g_use_chat_template = false;
}
