# Native Snapdragon ARM64 Libraries (llama.cpp b13630)

Place the verified ARM64 Snapdragon binaries from the official release here before compiling a fully self-contained APK:

- Release: `https://github.com/ggml-org/llama.cpp/releases/download/b13630/llama-b13630-bin-android-arm64-snapdragon.tar.gz`
- Commit: `feee865ca632e12074ea7bf8b40f4ea4b4de5499`
- Archive SHA-256: `10a4774be4c4f0ce288cb127d95d3af0057f02f993aa28e3d1ba2b7acec857b8`

Run from project root:

```bash
./scripts/fetch_llama_cpp.sh
```

Required staged files (Android 10-16 W^X requires executable binaries in `jniLibs/arm64-v8a/` with `useLegacyPackaging = true`):

- `libllama_server.so` (renamed from `bin/llama-server`)
- `libllama*.so`
- `libggml.so`
- `libggml-base.so`
- `libggml-cpu.so`
- `libggml-opencl.so`
- `libggml-hexagon.so`
- `libggml-htp-v73.so` (and v75/v79/v81 if present for future devices)
- `libmtmd.so` / `libc++_shared.so` (if referenced by `DT_NEEDED`)

Do not commit the 76 MB archive or extracted `.so` binaries directly into Git; `.github/workflows/android-ci.yml` downloads and verifies them automatically.
