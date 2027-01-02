#pragma once
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    int64_t load_ms;
    int64_t prefill_ms;
    int64_t decode_ms;
    int32_t prompt_tokens;
    int32_t generated_tokens;
    int32_t context_used;
    int32_t context_limit;
    int32_t model_layers;
    int64_t model_size_bytes;
    int32_t gpu_layers_requested;
    int32_t gpu_offload_supported;
    int32_t kv_reused_tokens;
    int32_t ctx_reused;
} lt_stats;

int lt_load(const char *path, int gpu_layers);
int lt_load_ex(const char *path, int gpu_layers, int use_mmap);
int lt_configure(int context_length, int threads, float temperature, float top_p);
// prompt_tokens reports newly evaluated (non-cached) tokens; kv_reused_tokens reports reused prefix tokens.
int lt_begin(const char *const *roles, const char *const *texts, int count, int max_tokens);
// Returns bytes, 0 at end or cancelled, -1 on error. Result remains valid until next call.
int lt_next(const char **bytes);
void lt_cancel(void);
void lt_get_stats(lt_stats *out);
// Clears KV cache and turn state while retaining the reusable inference context.
void lt_reset(void);
// Frees context, batch, and KV buffers under OS memory pressure while keeping the mmap model handle.
void lt_trim_memory(void);
void lt_unload(void);
const char *lt_error(void);

#ifdef __cplusplus
}
#endif
