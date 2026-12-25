# LilTorch Mobile

**Privacy-first, offline-first Android AI inference platform** built with Kotlin, Jetpack Compose, Material 3, Room, DataStore, and `llama.cpp` (`b13630`).

Optimized first for the **Realme GT 6T (`RMX3853`)** — Snapdragon 7+ Gen 3 (`SM7675`), Adreno 732, Hexagon v73 (`HTP0`), 8 GB RAM, Android 16 — with zero root required and clean extensibility to other `arm64-v8a` smartphones.

## What Is Included

- **Complete Android Studio Project** (`dev.liltorch.mobile`, `minSdk = 26`, `compileSdk/targetSdk = 36`, `arm64-v8a`)
- **Dual Native Inference Integration**
  - `LlamaServerEngine`: runs the verified `llama.cpp` `b13630` Snapdragon ARM64 `llama-server` packaged as `libllama_server.so` over loopback-only (`127.0.0.1`) with per-session CSPRNG Bearer auth, `--offline`, `--no-webui`, and exact `GGML_HEXAGON_*` environment variables.
  - `LlamaJniEngine` + `app/src/main/cpp/{CMakeLists.txt, liltorch_jni.cpp}`: optional in-process C++ JNI bridge verified against `b13630` `include/llama.h`.
- **LilTorch Adaptive Runtime**
  - Evidence-based backend selection across `NPU_HEXAGON` (`HTP0`), `GPU_OPENCL` (`GPUOpenCL`), `HYBRID`, and `CPU`.
  - Critical Hexagon NPU correctness configuration enforced (`GGML_HEXAGON_NHMX=0`, Flash Attention on, `OPPOLL=0`, 2 CPU threads, `-ngl 99`).
  - Boundary-only backend switching (never swaps mid-generation).
  - Conservative `1024`-token initial context budget, dynamic RAM gating, auto conversation trimming, prompt cache reuse, idle unload, and background stop.
- **Thermal & Battery Management**
  - Real `PowerManager` thermal status + `BatteryManager` temperature/level/charging + `ActivityManager.MemoryInfo`.
  - Experimental guardrails (`<38°C` benchmark start, pause at `42°C` / `+3°C` rise / Moderate+ thermal status / `≤15%` battery).
  - CPU/NPU die temps are reported honestly as unavailable without root.
- **All 6 Material 3 Screens** (OLED Dark, Charcoal, Light, System; reduced-animation aware):
  1. Onboarding (intro, hardware detection, SAF GGUF import, backend validation)
  2. AI Chat (streaming Markdown, code blocks with copy button, stop, regenerate, edit & resend, persistent history, mode/model switcher)
  3. Model Library (SAF import, real binary GGUF v2/v3 header parser, streaming SHA-256 verification, load/unload, delete confirmation, extensible `ModelFormatAdapter`)
  4. Performance Dashboard (tok/s, prompt tok/s, TTFT, RAM, battery temp/%, thermal status, context meter, Canvas comparison chart strictly separating `[Ref]` Termux vs `[APK]` measured runs)
  5. Hardware Diagnostics (CPU/GPU/NPU probes, packaged binary check, `b13630` metadata, standalone APK correctness validation)
  6. Settings (profiles, context size, advanced overrides, sampling, thermal policy, appearance, privacy, clear chats, sanitized diagnostics JSON export)
- **Automated Tests**: 9 JVM unit test suites + Android instrumented device test.
- **GitHub Actions CI**: `.github/workflows/android-ci.yml`
- **Documentation & Notices**:
  - [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
  - [docs/HARDWARE_COMPATIBILITY.md](docs/HARDWARE_COMPATIBILITY.md)
  - [docs/SECURITY_AND_PRIVACY.md](docs/SECURITY_AND_PRIVACY.md)
  - [docs/BENCHMARK_METHODOLOGY.md](docs/BENCHMARK_METHODOLOGY.md)
  - [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

## Quick Start (Build Debug & Release APKs)

### Prerequisites
- JDK 21
- Android Studio (Meerkat/Narwhal+) or Android SDK with `platforms;android-36` and `build-tools;35.0.0`
- `curl`, `tar`, `sha256sum`
- Gradle 8.11.1 (or run `gradle wrapper --gradle-version 8.11.1` once to generate `gradle/wrapper/gradle-wrapper.jar`, which is omitted from source checkouts)

### 1. Stage Verified `llama.cpp` `b13630` Snapdragon Binaries

```bash
chmod +x scripts/fetch_llama_cpp.sh
./scripts/fetch_llama_cpp.sh
```

This downloads `llama-b13630-bin-android-arm64-snapdragon.tar.gz`, verifies its SHA-256 (`10a4774be4c4f0ce288cb127d95d3af0057f02f993aa28e3d1ba2b7acec857b8`), and stages `libllama_server.so` + `libggml*.so` + `libggml-htp-v73.so` into `app/src/main/jniLibs/arm64-v8a/`.

### 2. Run Static Checks & Unit Tests

```bash
python3 scripts/verify_project_static.py
./gradlew testDebugUnitTest
```

### 3. Build Debug APK

```bash
./gradlew assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk
```

### 4. Build Release APK

Configure signing in your local `keystore.properties` (never commit keys), then:

```bash
./gradlew assembleRelease
# Output: app/build/outputs/apk/release/app-release-unsigned.apk (or signed)
```

### 5. Optional In-Process NDK JNI Build

Mount the `llama.cpp` `b13630` source tree at `app/src/main/cpp/llama.cpp` and pass:

```bash
./gradlew assembleDebug -Pliltorch.enableJniBuild=true
```

### 6. Import Model on Device

1. Install the APK on your Realme GT 6T (`adb install -r app/build/outputs/apk/debug/app-debug.apk`).
2. Copy `Qwen2.5-3B-Instruct-Q4_0.gguf` (~1.86 GiB) to device storage if not already present.
3. Open LilTorch → Onboarding / Model Library → **Import** via Storage Access Framework.
4. SHA-256 is computed and automatically checked against `670d82d0fbee6289b661eb323612c65bd2e97ec8c65cdbd9131aa44d30e9816a`.
5. Run **Hardware Diagnostics → Standalone APK Backend Validation** to verify real Hexagon NPU sandbox access and response quality before relying on throughput numbers.

## Honest Build & Validation Status (From Generation Environment)

This project was authored in an isolated remote Linux container where:
- `github.com` / `api.github.com` were reachable (used to verify `llama.cpp` `b13630` headers, CLI flags, env vars, `GPUOpenCL` device naming, `timings` JSON schema, and MIT license at commit `feee865ca632e12074ea7bf8b40f4ea4b4de5499`).
- `dl.google.com`, `repo1.maven.org`, `services.gradle.org`, and `release-assets.githubusercontent.com` were **not** reachable.
- No physical Android device or emulator was attached.

Therefore:
- **Verified here**: Static XML validation (11 files), Kotlin syntax/balance lexer & internal import resolution (55 files), `AndroidManifest.xml` resource/security audit, JNI binding parity (real + stub paths), POSIX/Bash script syntax (`sh -n`/`bash -n`), and `g++ -std=c++17 -fsyntax-only` syntax check on `liltorch_jni.cpp` (stub path).
- **NOT yet executed here** (must be run via GitHub Actions CI or local Android Studio):
  - Downloading `llama-b13630-bin-android-arm64-snapdragon.tar.gz` and bundling `.so` binaries
  - Gradle compilation of Debug / Release APKs and generation of `gradle-wrapper.jar`
  - Executing JVM unit tests (`testDebugUnitTest`) and instrumented tests (`connectedDebugAndroidTest`)
  - Physical-device verification of Hexagon `HTP0` access inside the Android 16 APK sandbox
  - Real on-device APK throughput, battery drain, and thermal measurements

See [docs/BENCHMARK_METHODOLOGY.md](docs/BENCHMARK_METHODOLOGY.md) for the exact separation between Termux reference numbers and unmeasured APK results.

## License

MIT License — see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
