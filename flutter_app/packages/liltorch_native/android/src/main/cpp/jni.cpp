#include <jni.h>
#include <string>
#include <vector>
#include "LilTorchCore.h"

namespace {
std::string to_string(JNIEnv *env, jbyteArray a) {
    if (!a) return {};
    auto n = env->GetArrayLength(a);
    std::string s(static_cast<size_t>(n), '\0');
    if (n > 0) {
        env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(s.data()));
    }
    return s;
}
} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_loadNative(JNIEnv *e, jobject, jbyteArray p, jint gpuLayers, jint useMmap) {
    auto path = to_string(e, p);
    return lt_load_ex(path.c_str(), gpuLayers, useMmap);
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_configureNative(JNIEnv *, jobject, jint ctxLen, jint threads, jfloat temperature, jfloat topP) {
    return lt_configure(ctxLen, threads, temperature, topP);
}

extern "C" JNIEXPORT jint JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_beginNative(JNIEnv *e, jobject, jobjectArray roles, jobjectArray texts, jint max) {
    int n = e->GetArrayLength(roles);
    if (n != e->GetArrayLength(texts) || n < 1 || n > 64) return -2;
    std::vector<std::string> r, t;
    r.reserve(static_cast<size_t>(n));
    t.reserve(static_cast<size_t>(n));
    for (int i = 0; i < n; i++) {
        auto a = static_cast<jbyteArray>(e->GetObjectArrayElement(roles, i));
        auto b = static_cast<jbyteArray>(e->GetObjectArrayElement(texts, i));
        r.push_back(to_string(e, a));
        t.push_back(to_string(e, b));
        e->DeleteLocalRef(a);
        e->DeleteLocalRef(b);
    }
    std::vector<const char *> rp, tp;
    rp.reserve(static_cast<size_t>(n));
    tp.reserve(static_cast<size_t>(n));
    for (int i = 0; i < n; i++) {
        rp.push_back(r[i].c_str());
        tp.push_back(t[i].c_str());
    }
    return lt_begin(rp.data(), tp.data(), n, max);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_nextNative(JNIEnv *e, jobject) {
    const char *p = nullptr;
    int n = lt_next(&p);
    if (n < 0) {
        auto c = e->FindClass("java/lang/IllegalStateException");
        e->ThrowNew(c, lt_error());
        return nullptr;
    }
    if (n == 0) return nullptr;
    auto a = e->NewByteArray(n);
    if (a) e->SetByteArrayRegion(a, 0, n, reinterpret_cast<const jbyte *>(p));
    return a;
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_statsNative(JNIEnv *e, jobject) {
    lt_stats s{};
    lt_get_stats(&s);
    jlong values[13] = {
        s.load_ms,
        s.prefill_ms,
        s.decode_ms,
        s.prompt_tokens,
        s.generated_tokens,
        s.context_used,
        s.context_limit,
        s.model_layers,
        s.model_size_bytes,
        s.gpu_layers_requested,
        s.gpu_offload_supported,
        s.kv_reused_tokens,
        s.ctx_reused
    };
    jlongArray arr = e->NewLongArray(13);
    if (arr) e->SetLongArrayRegion(arr, 0, 13, values);
    return arr;
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_errorNative(JNIEnv *e, jobject) {
    return e->NewStringUTF(lt_error());
}

extern "C" JNIEXPORT void JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_cancelNative(JNIEnv *, jobject) {
    lt_cancel();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_resetNative(JNIEnv *, jobject) {
    lt_reset();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_trimMemoryNative(JNIEnv *, jobject) {
    lt_trim_memory();
}

extern "C" JNIEXPORT void JNICALL
Java_dev_liltorch_nativebridge_LilTorchNativePlugin_unloadNative(JNIEnv *, jobject) {
    lt_unload();
}
