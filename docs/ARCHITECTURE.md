# LilTorch Mobile — Architecture

LilTorch Mobile is a privacy-first, offline-first Android AI inference platform engineered around `llama.cpp` (`b13630`, commit `feee865ca632e12074ea7bf8b40f4ea4b4de5499`).

## Layered Architecture Diagram

```mermaid
flowchart TD
    UI["Jetpack Compose + Material 3 UI\n(Onboarding, Chat, Models, Dashboard, Diagnostics, Settings)"]
    VM["State & ViewModels\n(ChatViewModel, Compose state holders)"]
    COORD["InferenceCoordinator\n(Memory gate, fallback loop, thermal-guarded validation)"]
    ADAPT["LilTorch Adaptive Runtime\n(Backend ranking, boundary-only switching, context budgeting)"]
    POLICY["BackendPolicy\n(b13630 flags & GGML_HEXAGON_* env)"]
    VALID["CorrectnessValidator\n(5 quality checks + Hexagon corruption detector)"]
    MON["HardwareInspector & ThermalBatteryMonitor\n(PowerManager thermal API, BatteryManager, ActivityManager RAM)"]
    STORE["Persistence & Security\n(Room DB, DataStore, SAF, Streaming SHA-256, Android Keystore)"]
    ENG["CompositeInferenceEngine"]
    SRV["LlamaServerEngine\n(Packaged libllama_server.so, 127.0.0.1 + Bearer API key)"]
    JNI["LlamaJniEngine\n(Optional in-process libliltorch_jni.so via NDK/CMake)"]
    HW["Snapdragon 7+ Gen 3 (SM7675)\nHexagon v73 (HTP0) • Adreno 732 (GPUOpenCL) • ARM64 CPU"]

    UI --> VM --> COORD
    UI --> STORE
    COORD --> ADAPT
    COORD --> VALID
    COORD --> MON
    ADAPT --> POLICY
    COORD --> ENG
    ENG --> SRV
    ENG --> JNI
    SRV --> HW
    JNI --> HW
```

## Key Design Decisions

1. **Dual Native Execution Path**
   - **Default (Zero-NDK build)**: Packages verified `llama.cpp` `b13630` Snapdragon ARM64 `llama-server` as `jniLibs/arm64-v8a/libllama_server.so` with `useLegacyPackaging = true` and `android:extractNativeLibs="true"`. Android 10–16 (including Android 16 W^X SELinux) extracts it into executable `applicationInfo.nativeLibraryDir` with zero root required.
   - **Optional In-Process JNI**: `app/src/main/cpp/CMakeLists.txt` + `liltorch_jni.cpp` compiles directly against `include/llama.h` (`b13630`) when `-Pliltorch.enableJniBuild=true` and `app/src/main/cpp/llama.cpp` is present.

2. **Hexagon NPU Correctness Enforcement**
   - Always exports `GGML_HEXAGON_NHMX=0`, `GGML_HEXAGON_OPPOLL=0`, `GGML_HEXAGON_LIBHTP_DIR=<nativeLibraryDir>`, `ADSP_LIBRARY_PATH`, and `CDSP_LIBRARY_PATH`, with Flash Attention enabled (`--flash-attn on`) and `--n-gpu-layers 99`.
   - Runs `CorrectnessValidator` (math, factual, code, prose, repetition/corruption detection) before trusting backend throughput numbers.

3. **Boundary-Only Adaptive Switching**
   - `AdaptiveRuntime` selects between `NPU_HEXAGON` (`HTP0`), `GPU_OPENCL` (`GPUOpenCL`), `HYBRID` (`HTP0,GPUOpenCL`), and `CPU` (`none`) **only at safe request/load boundaries**, never mid-generation.
   - Hybrid is deliberately ranked below NPU-only and GPU-only based on physical target measurements (`10.67 tok/s` hybrid vs `24.67 tok/s` NPU-only) unless real on-device APK measurements prove otherwise.

4. **Extensible Format & Storage Providers**
   - `ModelFormatAdapter` (with binary `GgufHeaderParser` implemented today) supports future local formats such as LiteRT or ONNX Runtime GenAI.
   - `ModelStorageProvider` separates Android SAF local storage from future optional LAN/USB/remote providers.
