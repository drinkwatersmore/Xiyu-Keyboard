// The JNI side of the writing model, for com.yuanzhe.kotomo.ai.LlmNative (LocalLlm.kt). Text
// crosses as UTF-8 byte arrays: JNI's own strings are modified UTF-8 and mangle emoji.
#include <jni.h>

#include <string>
#include <vector>

#include "ggml-backend.h"
#include "kotomo_llm.h"
#include "llama.h"

namespace {

std::string bytes(JNIEnv * env, jbyteArray array) {
    const jsize n = env->GetArrayLength(array);
    std::string s(static_cast<size_t>(n), '\0');
    env->GetByteArrayRegion(array, 0, n, reinterpret_cast<jbyte *>(s.data()));
    return s;
}

jbyteArray array(JNIEnv * env, const std::string & s) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(s.size()));
    if (a) env->SetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
    return a;
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_yuanzhe_kotomo_ai_LlmNative_init(JNIEnv * env, jclass, jstring lib_dir) {
    // Nothing is logged: the prompts hold the person's text.
    llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
    const char * dir = env->GetStringUTFChars(lib_dir, nullptr);
    ggml_backend_load_all_from_path(dir);
    env->ReleaseStringUTFChars(lib_dir, dir);
    llama_backend_init();
    return static_cast<jint>(ggml_backend_reg_count());
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_yuanzhe_kotomo_ai_LlmNative_load(JNIEnv * env, jclass, jstring path, jint threads) {
    const char * p = env->GetStringUTFChars(path, nullptr);
    kotomo::Llm * llm = kotomo::Llm::load(p, threads);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(llm);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_yuanzhe_kotomo_ai_LlmNative_generate(JNIEnv * env, jclass, jlong handle, jbyteArray prompt, jint max_tokens,
                                              jfloat temperature, jint seed, jobject sink) {
    auto * llm = reinterpret_cast<kotomo::Llm *>(handle);
    if (!llm) return nullptr;
    jmethodID on_text = nullptr;
    if (sink) on_text = env->GetMethodID(env->GetObjectClass(sink), "onText", "([B)Z");
    kotomo::Llm::Sampling s;
    s.temperature = temperature;
    s.seed = static_cast<uint32_t>(seed);
    std::string out;
    const int r = llm->generate(bytes(env, prompt), max_tokens, s, [&](const std::string & text) {
        if (!on_text) return true;
        jbyteArray a = array(env, text);
        const jboolean go = env->CallBooleanMethod(sink, on_text, a);
        env->DeleteLocalRef(a);
        if (env->ExceptionCheck()) return false;
        return go == JNI_TRUE;
    }, out);
    if (env->ExceptionCheck()) return nullptr;
    return r < 0 ? nullptr : array(env, out);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_yuanzhe_kotomo_ai_LlmNative_score(JNIEnv * env, jclass, jlong handle, jbyteArray prefix, jobjectArray candidates) {
    auto * llm = reinterpret_cast<kotomo::Llm *>(handle);
    if (!llm) return nullptr;
    std::vector<std::string> list;
    const jsize n = env->GetArrayLength(candidates);
    for (jsize i = 0; i < n; ++i) {
        auto * item = static_cast<jbyteArray>(env->GetObjectArrayElement(candidates, i));
        list.push_back(bytes(env, item));
        env->DeleteLocalRef(item);
    }
    std::vector<float> scores;
    if (llm->score(bytes(env, prefix), list, scores) != 0) return nullptr;
    jfloatArray out = env->NewFloatArray(n);
    if (out) env->SetFloatArrayRegion(out, 0, n, scores.data());
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuanzhe_kotomo_ai_LlmNative_cancel(JNIEnv *, jclass, jlong handle) {
    if (handle) reinterpret_cast<kotomo::Llm *>(handle)->cancel();
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuanzhe_kotomo_ai_LlmNative_free(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<kotomo::Llm *>(handle);
}
