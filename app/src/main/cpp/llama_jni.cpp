// JNI-привязка llama.cpp (b6099) для Qwen3-8B GGUF Q4_K_M, arm64-v8a.
// Собирается в один libllama-android.so (см. docs/QWEN_NATIVE_BUILD.md).
#include <jni.h>
#include <mutex>
#include <string>
#include <vector>
#include <cstring>
#include "llama.h"

namespace {

void jarvis_no_log(enum ggml_log_level, const char *, void *) {}

struct HjEngine {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    std::mutex mu;
};

std::string jstring_utf8(JNIEnv *env, jstring s) {
    if (!s) return {};
    const char *p = env->GetStringUTFChars(s, nullptr);
    std::string out = p ? p : "";
    if (p) env->ReleaseStringUTFChars(s, p);
    return out;
}

HjEngine *as_engine(jlong h) { return reinterpret_cast<HjEngine *>(h); }

// В b6099 публичного llama_batch_add/clear нет (они в examples/common) — вручную.
void batch_reset(llama_batch &b) { b.n_tokens = 0; }
void batch_push(llama_batch &b, llama_token tok, llama_pos pos, bool logits) {
    int32_t i = b.n_tokens++;
    b.token[i] = tok;
    b.pos[i] = pos;
    b.n_seq_id[i] = 1;
    b.seq_id[i][0] = 0;
    b.logits[i] = logits ? 1 : 0;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_example_jarvis_ai_QwenLocalModelEngine_nativeLoad(
        JNIEnv *env, jobject, jstring path, jint threads, jint nctx) {
    llama_backend_init();
    llama_log_set(jarvis_no_log, nullptr);
    std::string p = jstring_utf8(env, path);
    if (p.empty()) return 0;
    llama_model_params mp = llama_model_default_params();
    mp.use_mmap = true;
    mp.use_mlock = false;
    llama_model *model = llama_model_load_from_file(p.c_str(), mp);
    if (!model) return 0;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = nctx > 0 ? (uint32_t)nctx : 2048;
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = threads > 0 ? threads : 4;
    cp.n_threads_batch = cp.n_threads;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) {
        llama_model_free(model);
        return 0;
    }
    auto *e = new HjEngine{model, ctx, {}};
    e->model = model;
    e->ctx = ctx;
    return (jlong)reinterpret_cast<intptr_t>(e);
}

JNIEXPORT jstring JNICALL
Java_com_example_jarvis_ai_QwenLocalModelEngine_nativeGenerate(
        JNIEnv *env, jobject, jlong handle, jstring prompt_j, jint max_tokens) {
    HjEngine *e = as_engine(handle);
    if (!e || !e->ctx || !e->model) return nullptr;
    std::lock_guard<std::mutex> lock(e->mu);
    std::string raw = jstring_utf8(env, prompt_j);
    // Qwen3 ChatML: запрос целиком как ход пользователя, без системной подсказки.
    // /no_think — штатное отключение размышлений Qwen3: ответ без <think>-блока.
    std::string text = "<|im_start|>user\n" + raw + " /no_think<|im_end|>\n<|im_start|>assistant\n";
    const llama_vocab *vocab = llama_model_get_vocab(e->model);
    int32_t n_tok = llama_tokenize(vocab, text.c_str(), (int32_t)text.size(),
                                   nullptr, 0, false, true);
    // Первый вызов с пустым буфером возвращает отрицательное нужное число токенов.
    if (n_tok == 0) return nullptr;
    if (n_tok < 0) n_tok = -n_tok;
    std::vector<llama_token> tokens(n_tok);
    int32_t got = llama_tokenize(vocab, text.c_str(), (int32_t)text.size(), tokens.data(), n_tok, false, true);
    if (got <= 0) return nullptr;
    tokens.resize(got);
    uint32_t n_ctx = llama_n_ctx(e->ctx);
    if ((uint32_t)tokens.size() + 64 >= n_ctx) return nullptr;

    llama_memory_t mem = llama_get_memory(e->ctx);
    if (mem) llama_memory_clear(mem, false);

    llama_batch batch = llama_batch_init(512, 0, 1);
    std::string out;
    int32_t pos = 0;
    // Промпт кусками по n_batch.
    for (size_t i = 0; i < tokens.size(); i += 512) {
        size_t chunk = tokens.size() - i;
        if (chunk > 512) chunk = 512;
        batch_reset(batch);
        for (size_t k = 0; k < chunk; k++) {
            const bool last = (i + k == tokens.size() - 1);
            batch_push(batch, tokens[i + k], pos++, last);
        }
        if (llama_decode(e->ctx, batch) != 0) {
            llama_batch_free(batch);
            return nullptr;
        }
    }
    llama_sampler *sampler = llama_sampler_init_greedy();
    llama_token eos = llama_vocab_eos(vocab);
    // <|im_end|> у Qwen3 — конец хода; eos GGUF обычно тот же id.
    llama_token im_end_buf[4];
    llama_token im_end = -1;
    if (llama_tokenize(vocab, "<|im_end|>", 10, im_end_buf, 4, false, true) == 1) im_end = im_end_buf[0];
    int32_t budget = max_tokens > 0 ? max_tokens : 512;
    for (int32_t gen = 0; gen < budget; gen++) {
        llama_token tok = llama_sampler_sample(sampler, e->ctx, -1);
        if (tok == eos || tok == im_end) break;
        if (pos >= (int32_t)n_ctx - 1) break;
        char buf[256];
        int32_t n = llama_token_to_piece(vocab, tok, buf, (int32_t)sizeof(buf), 0, false);
        if (n > 0) out.append(buf, n);
        batch_reset(batch);
        batch_push(batch, tok, pos++, true);
        if (llama_decode(e->ctx, batch) != 0) break;
    }
    llama_sampler_free(sampler);
    llama_batch_free(batch);
    if (out.empty()) return nullptr;
    return env->NewStringUTF(out.c_str());
}

JNIEXPORT void JNICALL
Java_com_example_jarvis_ai_QwenLocalModelEngine_nativeUnload(
        JNIEnv *, jobject, jlong handle) {
    HjEngine *e = as_engine(handle);
    if (!e) return;
    if (e->ctx) llama_free(e->ctx);
    if (e->model) llama_model_free(e->model);
    delete e;
}

} // extern "C"
