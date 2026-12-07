// JNI bridge to whisper.cpp — speech-to-text that runs entirely on the phone.
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <string>
#include "whisper.h"

#define TAG "PetakolWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

static std::atomic<bool> g_abort(false);

static bool abort_cb(void *) { return g_abort.load(); }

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

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_alonmeller_petakol_whisper_WhisperLib_nativeInit(JNIEnv *env, jclass, jstring jpath) {
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    cp.flash_attn = true;
    whisper_context *ctx = whisper_init_from_file_with_params(path, cp);
    env->ReleaseStringUTFChars(jpath, path);
    LOGI("init: %p", ctx);
    return (jlong) ctx;
}

JNIEXPORT void JNICALL
Java_com_alonmeller_petakol_whisper_WhisperLib_nativeFree(JNIEnv *, jclass, jlong handle) {
    if (handle) whisper_free((whisper_context *) handle);
}

JNIEXPORT void JNICALL
Java_com_alonmeller_petakol_whisper_WhisperLib_nativeAbort(JNIEnv *, jclass, jboolean value) {
    g_abort.store(value == JNI_TRUE);
}

// Returns the text, or null on failure / abort.
JNIEXPORT jstring JNICALL
Java_com_alonmeller_petakol_whisper_WhisperLib_nativeTranscribe(
        JNIEnv *env, jclass, jlong handle, jfloatArray jsamples, jstring jlang, jint threads) {
    auto *ctx = (whisper_context *) handle;
    if (!ctx) return nullptr;

    const char *lang = env->GetStringUTFChars(jlang, nullptr);
    std::string language(lang);
    env->ReleaseStringUTFChars(jlang, lang);

    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.translate = false;
    p.no_context = false;
    p.single_segment = false;
    p.suppress_blank = true;
    p.suppress_nst = true;
    if (language == "auto") {
        p.language = "auto";
        p.detect_language = false;
    } else {
        p.language = language.c_str();
    }
    p.abort_callback = abort_cb;
    p.abort_callback_user_data = nullptr;

    jsize n = env->GetArrayLength(jsamples);
    jfloat *samples = env->GetFloatArrayElements(jsamples, nullptr);
    int rc = whisper_full(ctx, p, samples, n);
    env->ReleaseFloatArrayElements(jsamples, samples, JNI_ABORT);
    if (rc != 0 || g_abort.load()) {
        LOGI("whisper_full rc=%d abort=%d", rc, (int) g_abort.load());
        return nullptr;
    }

    std::string text;
    int segs = whisper_full_n_segments(ctx);
    for (int i = 0; i < segs; i++) {
        const char *t = whisper_full_get_segment_text(ctx, i);
        if (!t) continue;
        std::string s(t);
        // whisper sometimes emits bracketed non-speech markers like [מוזיקה] / [BLANK_AUDIO]
        size_t a = s.find_first_not_of(" \t\n");
        if (a == std::string::npos) continue;
        if (s[a] == '[' && s.find(']') == s.size() - 1) continue;
        if (!text.empty()) text += ' ';
        text += s.substr(a);
    }
    return utf8_to_jstring(env, text);
}

} // extern "C"
