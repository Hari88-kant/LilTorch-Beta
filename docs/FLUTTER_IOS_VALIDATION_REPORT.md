# LilTorch Flutter & iOS Validation Report

**Branch:** `plan/flutter-ios-migration` (Draft PR [#1](https://github.com/Hari88-kant/LilTorch-Beta/pull/1))
**Verified Green Baseline Commit (all workflows & jobs):** `794af70bb3c69abf047a4a5fab45143958535c13` (runs `53243358458` + `53243358482`)
**Version:** `0.4.0-dev.2+2` *(retained until virtual-device benchmark & acceptance tests execute; NOT bumped to `0.4.0-dev.3` prematurely)*
**Preserved `main` Baseline:** `037957d6e39fcb36c1de0bcd337d88f6b6d5817f` (`v0.3.1-alpha`, untouched)
**Date:** 2027-01-02

---

## 1. Root Causes & Optimization Pass Summary

| Issue / Optimization | Root Cause | Resolution | Status |
|---|---|---|---|
| `LilTorch Android CI` failed on `1e29edb` | `scripts/verify_project_static.py` only allowed `dev.liltorch.mobile.*`, rejecting `dev.liltorch.nativebridge` | Scoped package check per directory (`app/` vs `flutter_app/packages/liltorch_native/`) | **FIXED & CI VERIFIED** |
| `flutter pub get` failed on `file_picker: 10.3.11` | `10.3.11` is **retracted** on pub.dev; versions `<= 10.3.10` are affected by **CVE-2026-38093** (CWE-22 path traversal via unsanitized Android `DISPLAY_NAME`) | Removed `file_picker` completely; implemented hardened native OS pickers inside `liltorch_native` | **FIXED & CI VERIFIED** |
| `ios-sim` linker errors (`_llama_sampler_init_{temp,greedy,dist}`) | `liltorch_native.podspec` lacked `preserve_paths`, SDK-conditional `FRAMEWORK_SEARCH_PATHS`, and explicit `OTHER_LDFLAGS = -framework llama` | Updated `liltorch_native.podspec` (`1f96409` / `345aec8c`); verified `lipo -info` + per-arch `nm -gU` (fixed `SIGPIPE` in `5e947ab5`) | **FIXED & CI VERIFIED** |
| Per-turn model/context teardown & full re-prefill | `LilTorchCore.cpp` freed `ctx`/`batch`/`sampler` every turn; `app_controller.dart` called `configure()` and `reset()` on every turn | Reuses loaded model (`lt_load_ex`), compatible `llama_context`/`batch`/`llama_set_n_threads`, greedy sampler, and safe LCP KV prefix via `llama_memory_seq_rm` (keeps >= 1 token for logits; falls back to `llama_memory_clear`); batch cap `256` on `ctx >= 1024`; retains **latest** 16 messages (`892b53fd`) | **CI COMPILED & UNIT-TESTED (`53243358458`)** |
| OS memory-pressure retention | `handleMemoryWarning` / `onTrimMemory` only called `lt_reset()` | Added `lt_trim_memory()` freeing `ctx`/`batch`/`sampler`/scratch buffers while keeping mmap model handle (`TRIM_MEMORY_RUNNING_LOW+`, `didReceiveMemoryWarning`) | **CI COMPILED (`53243358458`)** |
| UI-isolate document parsing & unbounded reads | Sync `readAsBytes`/`readAsString` and parsing on UI isolate; full-column lists in memory | Added `indexPlainTextFileStream`, `indexDelimitedFileStream` (O(1) running stats), ZIP `headerUncompSize` pre-inflate guard, `parseFileOffUiThread`, `retrieveOffUiThread`, and `Isolate.run` for large JSON in `PersistenceStore` | **CI UNIT-TESTED (`53243358458`)** |
| Unvalidated resumable downloads | `ModelDownloader` lacked `ETag`/`If-Range`, `Content-Range`, `416`, redirect checks, throttling, and SHA-256 verification | Added `.part.meta` sidecar, `If-Range`/`ETag`, strict `Content-Range` bounds (`206`/`416`), HTTPS-only redirects, `>= 150 ms` / `>= 1 MiB` progress throttling, and optional pre-promotion SHA-256 verification | **CI UNIT-TESTED (`optimization_test.dart`)** |
| Full-app widget rebuilds on telemetry/download ticks | `main.dart` wrapped `MaterialApp` in `ListenableBuilder(_controller)`; 3s telemetry & every TCP chunk called `notifyListeners()` | Scoped `MaterialApp` to `themeNotifier`; per-tab `ListenableBuilder`s; `telemetryNotifier`, `downloadProgressNotifier`, `statusMessageNotifier`; `RepaintBoundary` around streaming card & bubbles (`5s` idle / `3s` generating); fixed missing `app_models.dart` import in `main.dart` (`794af70b`) | **CI TESTED & BUILT (`53243358458`)** |
| Adaptive profiles ignored RAM/charging/simulator | Static thread/context mapping regardless of RAM or charging state | Refined `Efficiency`/`Balanced`/`Performance` for low-RAM caps (`<= 4.5 GiB` total or `< 2.15 GiB` free), core count, discharging low-battery, simulator Metal gating, and `>= 40°C` warn / `>= 42°C` pause guardrails | **CI UNIT-TESTED (`53243358458`)** |

---

## 2. Dependency Compatibility Report

- **CI Flutter / Dart:** Flutter `3.38.5` (Linux & `macos-26` runners)
- **Direct Dependencies (`flutter_app/pubspec.yaml`):**
  - `flutter` (SDK)
  - `path_provider: 2.1.5` (official Flutter package)
  - `liltorch_native` (local path plugin; links pinned `llama.cpp` `b13630` commit `feee865ca632e12074ea7bf8b40f4ea4b4de5499`)
  - `integration_test` (Flutter SDK, `dev_dependencies` only)
- **Removed:** `file_picker: 10.3.11` (retracted; `<= 10.3.10` vulnerable to CVE-2026-38093)
- **Android Build Toolchain:** SDK `36`, build-tools `35.0.0`, NDK `27.0.12077973`, CMake `3.22.1`, Java `17`, `minSdk 26`, `arm64-v8a`
- **iOS Build Toolchain:** `macos-26` Apple Silicon runner, `IPHONEOS_DEPLOYMENT_TARGET = 16.4`, CocoaPods, CMake, `llama.cpp` `build-xcframework.sh ios-device ios-sim` (`GGML_METAL=ON`, `GGML_METAL_EMBED_LIBRARY=ON`, `GGML_BLAS_DEFAULT=ON`)

---

## 3. Verified CI Results Ledger

| Workflow / Job | Commit | Run / Job ID | Result | Evidence / Notes |
|---|---|---|---|---|
| `LilTorch Android CI` (existing Kotlin app) | `794af70b` | `53243358482` / `164883557797` | **PASS** (3m40s) | Static checks, JVM tests, signed Debug & Release APKs, `apksigner`; `main` and `latest-build` untouched |
| `flutter-test` (`pub get`, `analyze`, `test`) | `794af70b` | `53243358458` / `164883561313` | **PASS** (55s) | Analyzes `integration_test/app_test.dart`; runs `runtime_test.dart`, `core_services_test.dart`, `benchmark_runner_test.dart`, `optimization_test.dart` |
| `android-preview` (APK + AAB + SHA-256) | `794af70b` | `53243358458` / `164883875272` | **PASS** (7m58s) | Artifact `liltorch-flutter-android-preview` (ID `18442594396`, 69,100,357 bytes) — `app-debug.apk` SHA-256 `1f1385650399fbdc732a364494454684c157ec8bd4ee46873d189edb098bb63d`, `app-release.aab` SHA-256 `a3d959b3eb5fa86aa6edeb890fc8f216be01f958144e704f42be680b37098990` |
| `ios-preview` (`macos-26`: XCFramework + `ios-sim` + `--release --no-codesign` + archive) | `794af70b` | `53243358458` / `164883875319` | **PASS** (8m10s) | Artifact `liltorch-flutter-ios-unsigned` (ID `18443896370`, 11,666,535 bytes), `LilTorch-iOS-unsigned.zip` SHA-256 `cd0a8e5dd32f3f27023846713f7cb2008ec0b6dde2d6dbc583f0a05b34e08799` — **unsigned device bundle, NOT directly installable on stock iPhones** (note: `ios-sim` debug bundle compiled & linked cleanly; simulator `.app` is not separately archived by CI) |
| Prior baseline (`5e947ab5`) | `5e947ab5` | `53233238334` | **PASS** | Pre-optimization green baseline (`ios-preview` 11m46s, `android-preview` 9m07s) |

### Verified `llama.xcframework` `lipo` & `nm` Diagnostics (`53243358458`)
- `ios-arm64/llama.framework/llama` (`Non-fat file`, `arm64`):
  - `0000000000261b30 T _llama_sampler_init_dist`
  - `0000000000261ad8 T _llama_sampler_init_greedy`
  - `0000000000262118 T _llama_sampler_init_temp`
- `ios-arm64_x86_64-simulator/llama.framework/llama` (`fat file`, `x86_64 arm64`, verified per-arch via `nm -arch arm64` and `nm -arch x86_64`):
  - `0000000000269194 T _llama_sampler_init_dist`
  - `000000000026913c T _llama_sampler_init_greedy`
  - `000000000026977c T _llama_sampler_init_temp`

### Missing Before/After Benchmark Data (Honest Disclosure)
No iOS Simulator or Android Emulator benchmark reports (JSON/CSV/Markdown) exist in this repository or workspace, and this cloud host is Linux x86_64 without macOS/Xcode/iOS Simulator or `/dev/kvm`/Android Emulator system images. **Zero percentage speedup claims are reported.** `BenchmarkRunner` now includes a cold-vs-warm multi-turn KV-cache reuse probe (`kvReuseProbe`) alongside the `128/512/1024/2048` ctx × `64/128/256` max tokens × `1/2/4/8` threads matrix and decode cancellation probe so before/after deltas can be measured honestly on a MacBook and ARM64 API 36 AVD.

---

## 4. Virtual-Device & Physical-Device Testing Status (Honest Separation)

| Environment | Status | Reason / Evidence |
|---|---|---|
| Local build host (`Linux devbox x86_64`, 4 vCPUs, 15 GiB RAM, no `/dev/kvm`, no Xcode, no Android Emulator system images) | **Partial (static + bash checks)** | `scripts/verify_project_static.py` and `bash -n` passed; `pub.dev` and Azure artifact blob downloads are blocked by sandbox egress policy |
| GitHub Actions `ubuntu-latest` (`flutter-test`, `android-preview`) | **PASS** | Compiled & unit-tested; APK + AAB uploaded |
| GitHub Actions `macos-26` (`ios-preview`) | **PASS** | Compiled `llama.xcframework`, `ios-sim` debug bundle, and unsigned `--release --no-codesign` device archive |
| iPhone Simulator runtime launch & `integration_test` | **NOT EXECUTED (no macOS host locally)** | Turnkey script provided: `flutter_app/tool/run_macos_qa.sh` |
| Android ARM64 API 36 Emulator runtime & `integration_test` | **NOT EXECUTED (no `/dev/kvm` or AVD images locally)** | Command documented in `flutter_app/README.md` |
| Real GGUF benchmark sweep (`128/512/1024/2048` ctx × `64/128/256` tok × `1/2/4/8` threads, 1 warm-up + 3 runs) | **HARNESS READY — NOT EXECUTED** | Implemented in `flutter_app/lib/services/benchmark_runner.dart` & `flutter_app/integration_test/app_test.dart` (zero mocked inference; explicit skip if no GGUF path supplied) |
| Physical devices (Snapdragon `RMX3853`, MediaTek Dimensity, signed Apple A-series iPhone) | **NOT EXECUTED** | No physical devices attached; do NOT extrapolate CI/Termux baselines to APK/iOS |

---

## 5. Feature Status Matrix

| Category | Implemented | CI Compiled / Tested | Physically Verified |
|---|---|---|---|
| Shared 5-tab Flutter UI (`Chat`, `Models`, `Docs`, `Metrics`, `Settings`) + OLED/Charcoal/Light themes | Yes | Yes (`flutter-test`, `android-preview`, `ios-preview`) | No |
| Versioned bridge `dev.liltorch/runtime.v1` + `ctx 128–4096` + `llama_set_abort_callback` + `lt_stats` | Yes | Yes (Android APK/AAB + iOS XCFramework/Sim/Release) | No |
| Native OS pickers (Android SAF/PhotoPicker, iOS `UIDocumentPicker`/`PHPicker`) | Yes | Yes (Android + iOS compile/link) | No |
| GGUF header validator, streaming native SHA-256, resumable HTTPS download | Yes | Yes (Dart tests + Android/iOS builds) | No |
| Offline Document Intelligence (TXT/MD/code, CSV/TSV math, bounded OOXML DOCX/XLSX, BM25 RAG + citations) | Yes | Yes (`core_services_test.dart` + `benchmark_runner_test.dart`) | No |
| Native PDF extraction (Android API 35+ `PdfRenderer`, iOS `PDFKit`) & iOS `Vision` OCR | Yes | Yes (Android + iOS compile/link) | No |
| Virtual-device QA harness (`benchmark_runner.dart`, `integration_test/app_test.dart`, `run_macos_qa.sh`) | Yes | Unit tests & analyzer | Ready for MacBook / AVD |
| Android ML Kit OCR inside Flutter bridge | Pending | N/A | Use Kotlin `v0.3.1-alpha` app |
| Qualcomm Hexagon `HTP0` / Adreno OpenCL / Vulkan / MediaTek LiteRT-LM in Flutter bridge | Not active | N/A | CPU-only in Flutter preview |
| Apple Metal GPU acceleration | Wired as optional toggle (`simulator host-backed` label) | XCFramework compiled with `GGML_METAL=ON` | No (requires signed physical iPhone) |
| Apple Neural Engine / Core ML | Separate future track | N/A | Not used by GGUF/Metal |

---

## 6. Pending Work & MacBook / Emulator Execution

1. **On a MacBook with Xcode & CocoaPods:**
   ```bash
   cd flutter_app
   LILTORCH_MODEL_PATH=/path/to/Qwen2.5-3B-Instruct-Q4_0.gguf bash tool/run_macos_qa.sh
   ```
   Collects host info, `flutter doctor -v`, `simctl` runtimes, `lipo -info` + `nm -gU`, simulator + unsigned device builds, SHA-256 checksums, `integration_test` output, and JSON/CSV/Markdown benchmark reports under `build/qa_<timestamp>/`.
2. **On an Android Studio host with an ARM64 API 36 AVD:**
   ```bash
   cd flutter_app
   flutter test integration_test/app_test.dart -d emulator-5554 \
     --dart-define=LILTORCH_MODEL_PATH=/data/local/tmp/Qwen2.5-3B-Instruct-Q4_0.gguf \
     --dart-define=LILTORCH_RUN_BENCHMARK=true
   ```
3. **Physical-device testing:** Snapdragon (`RMX3853`), MediaTek Dimensity (ARM64), and signed Apple A-series iPhone (open `flutter_app/ios/Runner.xcworkspace`, select Apple Developer Team, install Release build, verify CPU first then optional Metal).
4. **Do NOT merge `plan/flutter-ios-migration` into `main`** until Android regression and iOS physical-device acceptance tests pass.

