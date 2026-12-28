#pragma once
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
int lt_load(const char *path, int gpu_layers);
int lt_begin(const char *const *roles, const char *const *texts, int count, int max_tokens);
// Returns bytes, 0 at end, -1 on error. Result remains valid until next call.
int lt_next(const char **bytes);
void lt_reset(void);
void lt_unload(void);
const char *lt_error(void);
#ifdef __cplusplus
}
#endif
