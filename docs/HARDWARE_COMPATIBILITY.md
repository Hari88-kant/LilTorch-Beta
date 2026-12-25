# Hardware Compatibility

## Primary Target Device

| Attribute | Value |
|---|---|
| Device | Realme GT 6T (`RMX3853`) |
| SoC | Qualcomm Snapdragon 7+ Gen 3 (`SM7675`) |
| GPU | Qualcomm Adreno 732 |
| NPU | Qualcomm Hexagon v73 (`HTP0`) |
| RAM | 8 GB |
| Storage | 256 GB |
| ABI | `arm64-v8a` |
| OS | Android 16 (API 36) |
| Root Required | No |

## Initial Validated Model & Engine

- **Model**: `Qwen2.5-3B-Instruct-Q4_0.gguf` (~1.86 GiB, ~3.40B params)
- **Model SHA-256**: `670d82d0fbee6289b661eb323612c65bd2e97ec8c65cdbd9131aa44d30e9816a`
- **Inference Engine**: `llama.cpp` `b13630` (commit `feee865ca632e12074ea7bf8b40f4ea4b4de5499`)
- **Official Snapdragon Release**: `llama-b13630-bin-android-arm64-snapdragon.tar.gz`
- **Archive SHA-256**: `10a4774be4c4f0ce288cb127d95d3af0057f02f993aa28e3d1ba2b7acec857b8`

## Hexagon NPU Sandbox Considerations (Android 16 APK vs Termux)

Termux hardware access does **not** guarantee identical access inside an isolated Android app sandbox.
Inside a standalone APK:

1. `AndroidManifest.xml` declares optional `<uses-native-library>` entries for `libOpenCL.so`, `libcdsprpc.so`, and `libadsprpc.so` (`android:required="false"`).
2. `useLegacyPackaging = true` and `android:extractNativeLibs="true"` ensure `libllama_server.so` and `libggml-htp-v73.so` live in executable `applicationInfo.nativeLibraryDir`.
3. `BackendPolicy` passes `GGML_HEXAGON_LIBHTP_DIR`, `ADSP_LIBRARY_PATH`, and `CDSP_LIBRARY_PATH` pointing to `nativeLibraryDir` plus `/vendor/lib64/rfsa/adsp`.
4. **If Hexagon HTP0 initialization or correctness validation fails in the APK sandbox**, `InferenceCoordinator` automatically falls back to `GPUOpenCL` and then validated 4-thread `CPU`.

## Critical Hexagon NPU Correctness Configuration

On SM7675 / Hexagon v73 with `llama.cpp` `b13630`, default HMX matrix kernels produced corrupted / repeated-number outputs despite high reported tok/s. Working configuration:

```text
GGML_HEXAGON_NHMX=0
GGML_HEXAGON_OPPOLL=0
GGML_HEXAGON_POWER_MODE=low_balanced   # Efficiency mode
GGML_HEXAGON_POWER_MODE=balanced       # Performance mode
--device HTP0
--n-gpu-layers 99
--flash-attn on
--threads 2
```

Prompt format validated with Qwen ChatML (`<|im_start|>role\ncontent<|im_end|>`).

## Extending to Other Android Smartphones

- Any `arm64-v8a` device running Android 8.0+ (API 26+) can run **Compatibility Mode (CPU)**.
- Snapdragon devices with Adreno OpenCL (`libOpenCL.so`) can validate **GPU OpenCL**.
- Snapdragon devices matching `libggml-htp-v73.so`, `v75`, `v79`, or `v81` can validate **Hexagon HTP0**.
- Use the **Hardware Diagnostics** screen on each new device model to verify actual sandbox access and correctness before enabling accelerator defaults.
