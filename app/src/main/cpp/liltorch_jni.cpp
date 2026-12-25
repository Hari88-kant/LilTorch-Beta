#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <chrono>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "LilTorchJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#ifdef LILTORCH_WITH_LLAMA
#include "llama.h"
#include "ggml-backend.h"

namespace {

struct EngineState {
    std::mutex mutex;
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    std::atomic<bool> cancel_requested{false};
    std::atomic<bool> backend_initialized{false};
    std::string active_device = "CPU";
    int32_t ctx_size = 1024;
    int32_t n_threads = 2;
};

EngineState g_state;

void set_env_pair(const char * key, const char * value) {
    if (key && value) {
        setenv(key, value, 1);
    }
}

std::string jstring_to_std(JNIEnv * env, jstring jstr) {
    if (!jstr) return {};
    const char * chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return result;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeIsAvailable(JNIEnv *, jobject) {
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeConfigureEnv(
    JNIEnv * env,
    jobject,
    jstring jLibDir,
    jboolean disableHmx,
    jstring jPowerMode,
    jint opPoll
) {
    std::string libDir = jstring_to_std(env, jLibDir);
    std::string powerMode = jstring_to_std(env, jPowerMode);

    if (!libDir.empty()) {
        set_env_pair("GGML_HEXAGON_LIBHTP_DIR", libDir.c_str());
        std::string adspPath = libDir + ";/system/lib64;/vendor/lib64;/vendor/lib64/rfsa/adsp;/system/vendor/lib64/rfsa/adsp";
        set_env_pair("ADSP_LIBRARY_PATH", adspPath.c_str());
        set_env_pair("CDSP_LIBRARY_PATH", adspPath.c_str());
    }

    // Critical Hexagon NPU correctness fix validated on SM7675 / Hexagon v73
    set_env_pair("GGML_HEXAGON_NHMX", disableHmx ? "0" : "1");
    set_env_pair("GGML_HEXAGON_OPPOLL", std::to_string(opPoll).c_str());
    if (!powerMode.empty()) {
        set_env_pair("GGML_HEXAGON_POWER_MODE", powerMode.c_str());
    }

    LOGI("Configured Hexagon env: nhmx=%d power=%s oppoll=%d libDir=%s",
         disableHmx ? 0 : 1, powerMode.c_str(), opPoll, libDir.c_str());
}

JNIEXPORT jstring JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeListBackends(JNIEnv * env, jobject) {
    std::lock_guard<std::mutex> lock(g_state.mutex);
    if (!g_state.backend_initialized.exchange(true)) {
        ggml_backend_load_all();
        llama_backend_init();
    }
    std::string out;
    size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (!dev) continue;
        if (!out.empty()) out += ",";
        out += ggml_backend_dev_name(dev);
    }
    return env->NewStringUTF(out.c_str());
}

JNIEXPORT jboolean JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeLoadModel(
    JNIEnv * env,
    jobject,
    jstring jModelPath,
    jstring jDeviceName,
    jint nGpuLayers,
    jint ctxSize,
    jint nThreads,
    jboolean flashAttn,
    jboolean useMmap
) {
    std::lock_guard<std::mutex> lock(g_state.mutex);

    if (g_state.ctx) {
        llama_free(g_state.ctx);
        g_state.ctx = nullptr;
    }
    if (g_state.model) {
        llama_model_free(g_state.model);
        g_state.model = nullptr;
    }

    if (!g_state.backend_initialized.exchange(true)) {
        ggml_backend_load_all();
        llama_backend_init();
    }

    std::string modelPath = jstring_to_std(env, jModelPath);
    std::string deviceName = jstring_to_std(env, jDeviceName);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = nGpuLayers;
    mparams.load_mode = useMmap ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;

    // Bind explicit device when requested (HTP0, GPUOpenCL, etc.)
    ggml_backend_dev_t dev_list[2] = {nullptr, nullptr};
    if (!deviceName.empty() && deviceName != "CPU" && deviceName != "AUTO") {
        ggml_backend_dev_t dev = ggml_backend_dev_by_name(deviceName.c_str());
        if (dev) {
            dev_list[0] = dev;
            mparams.devices = dev_list;
            g_state.active_device = deviceName;
        } else {
            LOGW("Requested device '%s' not found; falling back to default device registry", deviceName.c_str());
            g_state.active_device = "CPU";
        }
    } else {
        g_state.active_device = "CPU";
    }

    g_state.model = llama_model_load_from_file(modelPath.c_str(), mparams);
    if (!g_state.model) {
        LOGE("Failed to load model from %s", modelPath.c_str());
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(ctxSize > 0 ? ctxSize : 1024);
    cparams.n_batch = 256;
    cparams.n_threads = nThreads > 0 ? nThreads : 2;
    cparams.n_threads_batch = nThreads > 0 ? nThreads : 2;
    // Matched to llama.cpp b13630 include/llama.h enum llama_flash_attn_type
    cparams.flash_attn_type = flashAttn
        ? LLAMA_FLASH_ATTN_TYPE_ENABLED
        : LLAMA_FLASH_ATTN_TYPE_DISABLED;

    g_state.ctx = llama_init_from_model(g_state.model, cparams);
    if (!g_state.ctx) {
        LOGE("Failed to create llama_context for %s", modelPath.c_str());
        llama_model_free(g_state.model);
        g_state.model = nullptr;
        return JNI_FALSE;
    }

    g_state.ctx_size = ctxSize;
    g_state.n_threads = nThreads;
    g_state.cancel_requested.store(false);
    LOGI("Loaded model successfully: device=%s ngl=%d ctx=%d threads=%d fa=%d",
         g_state.active_device.c_str(), nGpuLayers, ctxSize, nThreads, flashAttn ? 1 : 0);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_state.mutex);
    g_state.cancel_requested.store(true);
    if (g_state.ctx) {
        llama_free(g_state.ctx);
        g_state.ctx = nullptr;
    }
    if (g_state.model) {
        llama_model_free(g_state.model);
        g_state.model = nullptr;
    }
    LOGI("Model unloaded cleanly");
}

JNIEXPORT void JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeCancel(JNIEnv *, jobject) {
    g_state.cancel_requested.store(true);
}

JNIEXPORT jint JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeGenerate(
    JNIEnv * env,
    jobject,
    jstring jPrompt,
    jint maxTokens,
    jfloat temperature,
    jfloat topP,
    jint topK,
    jfloat repeatPenalty,
    jobject callback
) {
    std::lock_guard<std::mutex> lock(g_state.mutex);
    if (!g_state.model || !g_state.ctx || !callback) {
        return -1;
    }

    g_state.cancel_requested.store(false);
    llama_memory_clear(llama_get_memory(g_state.ctx), true);

    std::string prompt = jstring_to_std(env, jPrompt);
    const llama_vocab * vocab = llama_model_get_vocab(g_state.model);

    int32_t n_prompt = -llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
    if (n_prompt <= 0) {
        LOGE("Tokenization failed for prompt of length %zu", prompt.size());
        return -2;
    }
    std::vector<llama_token> tokens(n_prompt);
    if (llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), tokens.data(), static_cast<int32_t>(tokens.size()), true, true) < 0) {
        return -3;
    }

    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onToken = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)Z");
    jmethodID onMetrics = env->GetMethodID(cbClass, "onMetrics", "(IDIDD)V");
    if (!onToken) return -4;

    auto t_start = std::chrono::steady_clock::now();
    llama_batch batch = llama_batch_get_one(tokens.data(), static_cast<int32_t>(tokens.size()));
    if (llama_decode(g_state.ctx, batch) != 0) {
        LOGE("Prompt decode failed");
        return -5;
    }
    auto t_prompt_done = std::chrono::steady_clock::now();
    double prompt_ms = std::chrono::duration<double, std::milli>(t_prompt_done - t_start).count();

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, repeatPenalty, 0.0f, 0.0f));
    if (temperature <= 0.01f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(topK > 0 ? topK : 40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP > 0.0f ? topP : 0.9f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    int generated = 0;
    double ttft_ms = prompt_ms;
    auto t_gen_start = std::chrono::steady_clock::now();
    char buf[256];

    while (generated < maxTokens && !g_state.cancel_requested.load()) {
        llama_token new_token = llama_sampler_sample(smpl, g_state.ctx, -1);
        if (llama_vocab_is_eog(vocab, new_token)) {
            break;
        }
        int n = llama_token_to_piece(vocab, new_token, buf, sizeof(buf) - 1, 0, true);
        if (n > 0) {
            buf[n] = '\0';
            if (generated == 0) {
                ttft_ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t_start).count();
            }
            jstring piece = env->NewStringUTF(buf);
            jboolean keepGoing = env->CallBooleanMethod(callback, onToken, piece);
            env->DeleteLocalRef(piece);
            if (!keepGoing) {
                break;
            }
        }
        generated++;
        batch = llama_batch_get_one(&new_token, 1);
        if (llama_decode(g_state.ctx, batch) != 0) {
            break;
        }
    }

    double gen_ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t_gen_start).count();
    llama_sampler_free(smpl);

    if (onMetrics) {
        double prompt_tps = prompt_ms > 0.0 ? (n_prompt * 1000.0 / prompt_ms) : 0.0;
        double gen_tps = gen_ms > 0.0 ? (generated * 1000.0 / gen_ms) : 0.0;
        env->CallVoidMethod(callback, onMetrics, n_prompt, prompt_tps, generated, gen_tps, ttft_ms);
    }

    return generated;
}

} // extern "C"

#else

// Stub compilation path when built without the llama.cpp source tree.
// In that configuration, LilTorch executes the packaged llama-server b13630 binary.
extern "C" {

JNIEXPORT jboolean JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeIsAvailable(JNIEnv *, jobject) {
    return JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeConfigureEnv(
    JNIEnv *, jobject, jstring, jboolean, jstring, jint) {}

JNIEXPORT jstring JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeListBackends(JNIEnv * env, jobject) {
    return env->NewStringUTF("");
}

JNIEXPORT jboolean JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeLoadModel(
    JNIEnv *, jobject, jstring, jstring, jint, jint, jint, jboolean, jboolean) {
    return JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeUnload(JNIEnv *, jobject) {}

JNIEXPORT void JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeCancel(JNIEnv *, jobject) {}

JNIEXPORT jint JNICALL
Java_dev_liltorch_mobile_engine_LlamaJniEngine_nativeGenerate(
    JNIEnv *, jobject, jstring, jint, jfloat, jfloat, jint, jfloat, jobject) {
    return -100;
}

} // extern "C"

#endif
