#include "LilTorchCore.h"
#ifdef __APPLE__
#include <llama/llama.h>
#else
#include <llama.h>
#endif
#include <algorithm>
#include <exception>
#include <memory>
#include <string>
#include <vector>

namespace {
constexpr int kContext = 2048;
constexpr int kBatch = 128;
llama_model *model = nullptr;
llama_context *ctx = nullptr;
llama_batch_ext *batch = nullptr;
llama_sampler *sampler = nullptr;
int position = 0, remaining = 0;
llama_token pending = LLAMA_TOKEN_NULL;
std::string error, piece;
bool backend_init = false;
int fail(const char *msg) { error = msg; return -1; }
bool decode(const llama_token *tokens, int count, bool output) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < count; ++i) {
        int idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0) return false;
        llama_pos p = position + i;
        llama_batch_ext_set_pos(batch, idx, &p);
        llama_batch_ext_set_output_logits(batch, idx, output && i == count-1);
    }
    if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch)) return false;
    position += count;
    return true;
}
}
extern "C" const char *lt_error() { return error.c_str(); }
extern "C" void lt_reset() {
    if (sampler) llama_sampler_free(sampler);
    if (batch) llama_batch_ext_free(batch);
    if (ctx) llama_free(ctx);
    sampler = nullptr; batch = nullptr; ctx = nullptr;
    remaining = position = 0; pending = LLAMA_TOKEN_NULL; piece.clear();
}
extern "C" void lt_unload() {
    lt_reset();
    if (model) llama_model_free(model);
    model = nullptr;
}
extern "C" int lt_load(const char *path, int gpu_layers) {
    try {
        lt_unload();
        if (!path || !*path) return fail("Select a GGUF model first.");
        if (!backend_init) { llama_backend_init(); backend_init = true; }
        auto params = llama_model_default_params();
        params.n_gpu_layers = gpu_layers;
        model = llama_model_load_from_file(path, params);
        if (!model) return fail("GGUF model could not be loaded.");
        if (llama_model_has_encoder(model)) { lt_unload(); return fail("Only decoder-only chat models are supported."); }
        return 0;
    } catch (const std::exception &e) { lt_unload(); return fail(e.what()); }
    catch (...) { lt_unload(); return fail("Native model load failed."); }
}
extern "C" int lt_begin(const char *const *roles, const char *const *texts, int count, int max_tokens) {
    try {
        lt_reset();
        if (!model) return fail("Load a model before chatting.");
        if (count < 1 || count > 64 || max_tokens < 1 || max_tokens > 512) return fail("Invalid conversation or generation limit.");
        const auto *vocab = llama_model_get_vocab(model);
        const char *tmpl = llama_model_chat_template(model, nullptr);
        if (!tmpl) return fail("Model needs a supported built-in chat template.");
        std::vector<llama_chat_message> messages;
        for (int i=0;i<count;++i) messages.push_back({roles[i], texts[i]});
        int len = llama_chat_apply_template(tmpl, messages.data(), messages.size(), true, nullptr, 0);
        if (len <= 0 || len > 1024*1024) return fail("Chat template is unsupported or prompt is too long.");
        std::vector<char> prompt(len+1);
        if (llama_chat_apply_template(tmpl, messages.data(), messages.size(), true, prompt.data(), prompt.size()) != len)
            return fail("Failed to format chat template.");
        int n = -llama_tokenize(vocab, prompt.data(), len, nullptr, 0, true, true);
        if (n <= 0 || n + max_tokens > kContext) return fail("Conversation exceeds 2048-token context. Start a new chat.");
        std::vector<llama_token> tokens(n);
        if (llama_tokenize(vocab, prompt.data(), len, tokens.data(), n, true, true) != n)
            return fail("Failed to tokenize prompt.");
        auto cp = llama_context_default_params();
        cp.n_ctx = kContext; cp.n_batch = kBatch; cp.n_ubatch = kBatch;
        cp.n_threads = 2; cp.n_threads_batch = 2;
        ctx = llama_init_from_model(model, cp);
        if (!ctx) return fail("Could not create inference context.");
        batch = llama_batch_ext_init(ctx);
        if (!batch) { lt_reset(); return fail("Could not create batch."); }
        auto sp = llama_sampler_chain_default_params();
        sampler = llama_sampler_chain_init(sp);
        if (!sampler) { lt_reset(); return fail("Could not create sampler."); }
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
        for (int i = 0; i < n; i += kBatch) {
            int size = std::min(kBatch, n-i);
            if (!decode(tokens.data()+i, size, i+size==n)) { lt_reset(); return fail("Prompt evaluation failed."); }
        }
        remaining = max_tokens;
        return 0;
    } catch (const std::exception &e) { lt_reset(); return fail(e.what()); }
    catch (...) { lt_reset(); return fail("Native prompt evaluation failed."); }
}
extern "C" int lt_next(const char **bytes) {
    try {
        *bytes = nullptr;
        if (!ctx || !sampler || remaining <= 0) return 0;
        const auto *vocab = llama_model_get_vocab(model);
        while (remaining > 0) {
            if (pending != LLAMA_TOKEN_NULL && !decode(&pending, 1, true))
                return fail("Token decode failed.");
            pending = llama_sampler_sample(sampler, ctx, -1);
            --remaining;
            if (llama_vocab_is_eog(vocab, pending)) { remaining = 0; return 0; }
            char small[256];
            int n = llama_token_to_piece(vocab, pending, small, sizeof(small), 0, false);
            if (n < 0) {
                if (n < -65536) return fail("Invalid token piece size.");
                std::vector<char> large(-n);
                n = llama_token_to_piece(vocab, pending, large.data(), large.size(), 0, false);
                if (n < 0) return fail("Token conversion failed.");
                piece.assign(large.data(), n);
            } else piece.assign(small, n);
            if (n > 0) { *bytes = piece.data(); return n; }
        }
        return 0;
    } catch (const std::exception &e) { return fail(e.what()); }
    catch (...) { return fail("Native generation failed."); }
}
