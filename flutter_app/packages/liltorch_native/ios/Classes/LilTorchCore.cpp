#include "LilTorchCore.h"
#ifdef __APPLE__
#include <llama/llama.h>
#else
#include <llama.h>
#endif
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <exception>
#include <string>
#include <vector>

namespace {
using SteadyClock = std::chrono::steady_clock;

int g_context_limit = 1024;
int g_threads = 2;
float g_temperature = 0.2f;
float g_top_p = 0.9f;
constexpr int kBatch = 128;

llama_model *model = nullptr;
llama_context *ctx = nullptr;
llama_batch_ext *batch = nullptr;
llama_sampler *sampler = nullptr;
int position = 0;
int remaining = 0;
llama_token pending = LLAMA_TOKEN_NULL;
std::string error;
std::string piece;
bool backend_init = false;
std::atomic<bool> g_cancel{false};

lt_stats g_stats{};

int64_t elapsed_ms(SteadyClock::time_point start) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(SteadyClock::now() - start).count();
}

int fail(const char *msg) {
    error = msg ? msg : "Unknown native runtime error.";
    return -1;
}

bool decode(const llama_token *tokens, int count, bool output) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < count; ++i) {
        int idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0) return false;
        llama_pos p = position + i;
        llama_batch_ext_set_pos(batch, idx, &p);
        llama_batch_ext_set_output_logits(batch, idx, output && i == count - 1);
    }
    if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch)) return false;
    position += count;
    g_stats.context_used = position;
    return true;
}
bool lt_abort_cb(void *) {
    return g_cancel.load(std::memory_order_relaxed);
}

void reset_session(bool clear_cancel) {
    if (sampler) llama_sampler_free(sampler);
    if (batch) llama_batch_ext_free(batch);
    if (ctx) llama_free(ctx);
    sampler = nullptr;
    batch = nullptr;
    ctx = nullptr;
    remaining = 0;
    position = 0;
    pending = LLAMA_TOKEN_NULL;
    piece.clear();
    if (clear_cancel) {
        g_cancel.store(false, std::memory_order_relaxed);
    }
    g_stats.context_used = 0;
}
} // namespace

extern "C" const char *lt_error() {
    return error.c_str();
}

extern "C" void lt_cancel() {
    g_cancel.store(true, std::memory_order_relaxed);
}

extern "C" void lt_get_stats(lt_stats *out) {
    if (!out) return;
    *out = g_stats;
}

extern "C" int lt_configure(int context_length, int threads, float temperature, float top_p) {
    if (context_length < 128) context_length = 128;
    if (context_length > 4096) context_length = 4096;
    if (threads < 1) threads = 1;
    if (threads > 8) threads = 8;
    if (std::isnan(temperature) || temperature < 0.0f) temperature = 0.0f;
    if (temperature > 2.0f) temperature = 2.0f;
    if (std::isnan(top_p) || top_p < 0.05f) top_p = 0.05f;
    if (top_p > 1.0f) top_p = 1.0f;
    g_context_limit = context_length;
    g_threads = threads;
    g_temperature = temperature;
    g_top_p = top_p;
    g_stats.context_limit = g_context_limit;
    return 0;
}

extern "C" void lt_reset() {
    reset_session(true);
}

extern "C" void lt_unload() {
    reset_session(true);
    if (model) llama_model_free(model);
    model = nullptr;
    g_stats = lt_stats{};
    g_stats.context_limit = g_context_limit;
}

extern "C" int lt_load_ex(const char *path, int gpu_layers, int use_mmap) {
    try {
        lt_unload();
        if (!path || !*path) return fail("Select a GGUF model first.");
        if (!backend_init) {
            llama_backend_init();
            backend_init = true;
        }
        auto t0 = SteadyClock::now();
        auto params = llama_model_default_params();
        params.n_gpu_layers = gpu_layers;
        params.load_mode = use_mmap ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;
        model = llama_model_load_from_file(path, params);
        if (!model) return fail("GGUF model could not be loaded.");
        if (llama_model_has_encoder(model)) {
            lt_unload();
            return fail("Only decoder-only chat models are supported.");
        }
        g_stats.load_ms = elapsed_ms(t0);
        g_stats.model_layers = llama_model_n_layer(model);
        g_stats.model_size_bytes = static_cast<int64_t>(llama_model_size(model));
        g_stats.gpu_layers_requested = gpu_layers;
        g_stats.gpu_offload_supported = llama_supports_gpu_offload() ? 1 : 0;
        g_stats.context_limit = g_context_limit;
        error.clear();
        return 0;
    } catch (const std::exception &e) {
        lt_unload();
        return fail(e.what());
    } catch (...) {
        lt_unload();
        return fail("Native model load failed.");
    }
}

extern "C" int lt_load(const char *path, int gpu_layers) {
    return lt_load_ex(path, gpu_layers, 1);
}

extern "C" int lt_begin(const char *const *roles, const char *const *texts, int count, int max_tokens) {
    try {
        reset_session(false);
        g_stats.prefill_ms = 0;
        g_stats.decode_ms = 0;
        g_stats.prompt_tokens = 0;
        g_stats.generated_tokens = 0;

        if (g_cancel.load(std::memory_order_relaxed)) {
            return 0;
        }
        if (!model) return fail("Load a model before chatting.");
        if (count < 1 || count > 64 || max_tokens < 1 || max_tokens > 2048) {
            return fail("Invalid conversation or generation limit.");
        }
        const auto *vocab = llama_model_get_vocab(model);
        const char *tmpl = llama_model_chat_template(model, nullptr);
        if (!tmpl) return fail("Model needs a supported built-in chat template.");

        std::vector<llama_chat_message> messages;
        messages.reserve(static_cast<size_t>(count));
        for (int i = 0; i < count; ++i) {
            messages.push_back({roles[i], texts[i]});
        }
        int len = llama_chat_apply_template(tmpl, messages.data(), messages.size(), true, nullptr, 0);
        if (len <= 0 || len > 1024 * 1024) {
            return fail("Chat template is unsupported or prompt is too long.");
        }
        std::vector<char> prompt(static_cast<size_t>(len) + 1);
        if (llama_chat_apply_template(tmpl, messages.data(), messages.size(), true, prompt.data(), prompt.size()) != len) {
            return fail("Failed to format chat template.");
        }
        int n = -llama_tokenize(vocab, prompt.data(), len, nullptr, 0, true, true);
        if (n <= 0 || n + max_tokens > g_context_limit) {
            return fail("Conversation exceeds configured context window. Start a new chat or increase context.");
        }
        std::vector<llama_token> tokens(static_cast<size_t>(n));
        if (llama_tokenize(vocab, prompt.data(), len, tokens.data(), n, true, true) != n) {
            return fail("Failed to tokenize prompt.");
        }

        const int effective_batch = std::min(kBatch, g_context_limit);
        auto cp = llama_context_default_params();
        cp.n_ctx = static_cast<uint32_t>(g_context_limit);
        cp.n_batch = static_cast<uint32_t>(effective_batch);
        cp.n_ubatch = static_cast<uint32_t>(effective_batch);
        cp.n_threads = g_threads;
        cp.n_threads_batch = g_threads;
        ctx = llama_init_from_model(model, cp);
        if (!ctx) return fail("Could not create inference context.");
        llama_set_abort_callback(ctx, lt_abort_cb, nullptr);

        batch = llama_batch_ext_init(ctx);
        if (!batch) {
            lt_reset();
            return fail("Could not create batch.");
        }

        auto sp = llama_sampler_chain_default_params();
        sampler = llama_sampler_chain_init(sp);
        if (!sampler) {
            lt_reset();
            return fail("Could not create sampler.");
        }
        if (g_temperature <= 0.01f) {
            llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
        } else {
            llama_sampler_chain_add(sampler, llama_sampler_init_top_p(g_top_p, 1));
            llama_sampler_chain_add(sampler, llama_sampler_init_temp(g_temperature));
            const uint32_t seed = static_cast<uint32_t>(
                std::chrono::steady_clock::now().time_since_epoch().count() & 0xffffffffu
            );
            llama_sampler_chain_add(sampler, llama_sampler_init_dist(seed));
        }

        auto t_prefill = SteadyClock::now();
        for (int i = 0; i < n; i += effective_batch) {
            if (g_cancel.load(std::memory_order_relaxed)) {
                reset_session(false);
                return 0;
            }
            int size = std::min(effective_batch, n - i);
            if (!decode(tokens.data() + i, size, i + size == n)) {
                if (g_cancel.load(std::memory_order_relaxed)) {
                    reset_session(false);
                    return 0;
                }
                reset_session(false);
                return fail("Prompt evaluation failed.");
            }
        }
        g_stats.prefill_ms = elapsed_ms(t_prefill);
        g_stats.prompt_tokens = n;
        g_stats.context_used = position;
        remaining = max_tokens;
        error.clear();
        return 0;
    } catch (const std::exception &e) {
        lt_reset();
        return fail(e.what());
    } catch (...) {
        lt_reset();
        return fail("Native prompt evaluation failed.");
    }
}

extern "C" int lt_next(const char **bytes) {
    try {
        *bytes = nullptr;
        if (g_cancel.load(std::memory_order_relaxed)) {
            remaining = 0;
            return 0;
        }
        if (!ctx || !sampler || remaining <= 0) return 0;
        const auto *vocab = llama_model_get_vocab(model);
        auto t0 = SteadyClock::now();
        while (remaining > 0) {
            if (g_cancel.load(std::memory_order_relaxed)) {
                remaining = 0;
                return 0;
            }
            if (pending != LLAMA_TOKEN_NULL && !decode(&pending, 1, true)) {
                if (g_cancel.load(std::memory_order_relaxed)) {
                    remaining = 0;
                    return 0;
                }
                lt_reset();
                return fail("Token decode failed.");
            }
            pending = llama_sampler_sample(sampler, ctx, -1);
            --remaining;
            g_stats.generated_tokens += 1;
            if (llama_vocab_is_eog(vocab, pending)) {
                g_stats.decode_ms += elapsed_ms(t0);
                remaining = 0;
                return 0;
            }
            char small[256];
            int n = llama_token_to_piece(vocab, pending, small, sizeof(small), 0, false);
            if (n < 0) {
                if (n < -65536) {
                    lt_reset();
                    return fail("Invalid token piece size.");
                }
                std::vector<char> large(static_cast<size_t>(-n));
                n = llama_token_to_piece(vocab, pending, large.data(), static_cast<int>(large.size()), 0, false);
                if (n < 0) {
                    lt_reset();
                    return fail("Token conversion failed.");
                }
                piece.assign(large.data(), static_cast<size_t>(n));
            } else {
                piece.assign(small, static_cast<size_t>(n));
            }
            if (n > 0) {
                g_stats.decode_ms += elapsed_ms(t0);
                *bytes = piece.data();
                return n;
            }
        }
        g_stats.decode_ms += elapsed_ms(t0);
        return 0;
    } catch (const std::exception &e) {
        lt_reset();
        return fail(e.what());
    } catch (...) {
        lt_reset();
        return fail("Native generation failed.");
    }
}
