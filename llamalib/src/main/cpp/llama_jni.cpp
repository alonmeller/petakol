// JNI bridge to llama.cpp — a local language model that writes the note on the phone.
#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <string>
#include <vector>
#include "llama.h"

#define TAG "PetakolLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

static std::atomic<bool> g_abort(false);

struct Handle {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    int n_batch = 512;
};

static jstring utf8_to_jstring(JNIEnv *env, const std::string &s) {
    jbyteArray bytes = env->NewByteArray((jsize) s.size());
    env->SetByteArrayRegion(bytes, 0, (jsize) s.size(), (const jbyte *) s.data());
    jclass strCls = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(strCls, "<init>", "([BLjava/lang/String;)V");
    jstring enc = env->NewStringUTF("UTF-8");
    auto out = (jstring) env->NewObject(strCls, ctor, bytes, enc);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(enc);
    return out;
}

static std::string jstring_to_utf8(JNIEnv *env, jstring js) {
    jclass strCls = env->FindClass("java/lang/String");
    jmethodID getBytes = env->GetMethodID(strCls, "getBytes", "(Ljava/lang/String;)[B");
    jstring enc = env->NewStringUTF("UTF-8");
    auto arr = (jbyteArray) env->CallObjectMethod(js, getBytes, enc);
    jsize n = env->GetArrayLength(arr);
    std::string out((size_t) n, '\0');
    env->GetByteArrayRegion(arr, 0, n, (jbyte *) out.data());
    env->DeleteLocalRef(arr);
    env->DeleteLocalRef(enc);
    return out;
}

static std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text, bool add_special) {
    int n = -llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), nullptr, 0, add_special, true);
    if (n <= 0) return {};
    std::vector<llama_token> toks((size_t) n);
    int got = llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), toks.data(), n, add_special, true);
    if (got < 0) return {};
    toks.resize((size_t) got);
    return toks;
}

static std::string format_chat(llama_model *model, const std::string &user) {
    const char *tmpl = llama_model_chat_template(model, nullptr);
    llama_chat_message msg = {"user", user.c_str()};
    std::vector<char> buf(user.size() * 2 + 1024);
    int n = llama_chat_apply_template(tmpl, &msg, 1, true, buf.data(), (int32_t) buf.size());
    if (n > (int) buf.size()) {
        buf.resize((size_t) n + 16);
        n = llama_chat_apply_template(tmpl, &msg, 1, true, buf.data(), (int32_t) buf.size());
    }
    if (n < 0) {
        // Fallback: Gemma format.
        return "<start_of_turn>user\n" + user + "<end_of_turn>\n<start_of_turn>model\n";
    }
    return std::string(buf.data(), (size_t) n);
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_alonmeller_petakol_llm_LlamaLib_nativeLoad(JNIEnv *env, jclass, jstring jpath, jint n_ctx, jint threads) {
    llama_backend_init();
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model *model = llama_model_load_from_file(path, mp);
    env->ReleaseStringUTFChars(jpath, path);
    if (!model) return 0;

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = (uint32_t) n_ctx;
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) {
        llama_model_free(model);
        return 0;
    }
    auto *h = new Handle();
    h->model = model;
    h->ctx = ctx;
    h->n_batch = 512;
    LOGI("loaded, n_ctx=%u", llama_n_ctx(ctx));
    return (jlong) h;
}

JNIEXPORT void JNICALL
Java_com_alonmeller_petakol_llm_LlamaLib_nativeFree(JNIEnv *, jclass, jlong handle) {
    auto *h = (Handle *) handle;
    if (!h) return;
    if (h->ctx) llama_free(h->ctx);
    if (h->model) llama_model_free(h->model);
    delete h;
}

JNIEXPORT void JNICALL
Java_com_alonmeller_petakol_llm_LlamaLib_nativeAbort(JNIEnv *, jclass, jboolean value) {
    g_abort.store(value == JNI_TRUE);
}

JNIEXPORT jint JNICALL
Java_com_alonmeller_petakol_llm_LlamaLib_nativeContextSize(JNIEnv *, jclass, jlong handle) {
    auto *h = (Handle *) handle;
    return h ? (jint) llama_n_ctx(h->ctx) : 0;
}

JNIEXPORT jint JNICALL
Java_com_alonmeller_petakol_llm_LlamaLib_nativeCountTokens(JNIEnv *env, jclass, jlong handle, jstring jtext) {
    auto *h = (Handle *) handle;
    if (!h) return 0;
    std::string text = jstring_to_utf8(env, jtext);
    return (jint) tokenize(llama_model_get_vocab(h->model), text, false).size();
}

// Sends one user message through the model's chat template and returns the reply.
// Returns null on failure or abort.
JNIEXPORT jstring JNICALL
Java_com_alonmeller_petakol_llm_LlamaLib_nativeGenerate(
        JNIEnv *env, jclass, jlong handle, jstring jprompt, jint max_tokens, jfloat temperature) {
    auto *h = (Handle *) handle;
    if (!h) return nullptr;
    const llama_vocab *vocab = llama_model_get_vocab(h->model);

    std::string prompt = format_chat(h->model, jstring_to_utf8(env, jprompt));
    std::vector<llama_token> toks = tokenize(vocab, prompt, true);
    int n_ctx = (int) llama_n_ctx(h->ctx);
    if (toks.empty() || (int) toks.size() + max_tokens > n_ctx) {
        LOGI("prompt too long: %d tokens (ctx %d)", (int) toks.size(), n_ctx);
        return nullptr;
    }

    llama_memory_clear(llama_get_memory(h->ctx), true);

    for (size_t i = 0; i < toks.size(); i += (size_t) h->n_batch) {
        if (g_abort.load()) return nullptr;
        int n = (int) std::min((size_t) h->n_batch, toks.size() - i);
        llama_batch batch = llama_batch_get_one(toks.data() + i, n);
        if (llama_decode(h->ctx, batch) != 0) {
            LOGI("decode failed on prompt");
            return nullptr;
        }
    }

    llama_sampler_chain_params sp = llama_sampler_chain_default_params();
    llama_sampler *smpl = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 256, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(1234));

    std::string out;
    char piece[256];
    bool ok = true;
    for (int i = 0; i < max_tokens; i++) {
        if (g_abort.load()) { ok = false; break; }
        llama_token tok = llama_sampler_sample(smpl, h->ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;
        int n = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, false);
        if (n > 0) out.append(piece, (size_t) n);
        llama_token t = tok;
        llama_batch batch = llama_batch_get_one(&t, 1);
        if (llama_decode(h->ctx, batch) != 0) break;
    }
    llama_sampler_free(smpl);
    if (!ok) return nullptr;
    return utf8_to_jstring(env, out);
}

} // extern "C"
