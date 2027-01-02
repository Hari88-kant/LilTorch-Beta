# LilTorch Flutter & iOS Validation Report

**Branch:** `plan/flutter-ios-migration` (Draft PR [#1](https://github.com/Hari88-kant/LilTorch-Beta/pull/1))
**Verified Green Baseline Commit (all workflows & jobs):** `5e947ab5a6046cc21141eeee714dfd64ca6b5f32` (runs `53233238334` + `53233238261`)
**Preserved `main` Baseline:** `037957d6e39fcb36c1de0bcd337d88f6b6d5817f` (`v0.3.1-alpha`, untouched)
**Date:** 2027-01-02

---

## 1. Root Causes Found & Fixed

| Issue | Root Cause | Resolution | Status |
|---|---|---|---|
| `LilTorch Android CI` failed on `1e29edb` | `scripts/verify_project_static.py` only allowed `dev.liltorch.mobile.*`, rejecting `dev.liltorch.nativebridge` | Scoped package check per directory (`app/` vs `flutter_app/packages/liltorch_native/`) | **FIXED & CI VERIFIED** |
| `flutter pub get` failed on `file_picker: 10.3.11` | `10.3.11` is **retracted** on pub.dev; versions `<= 10.3.10` are affected by **CVE-2026-38093** (CWE-22 path traversal via unsanitized Android `DISPLAY_NAME`) | Removed `file_picker` completely; implemented hardened native OS pickers inside `liltorch_native` (Android SAF `ACTION_OPEN_DOCUMENT` / Photo Picker with `sanitizeFilename` + canonical containment check; iOS `UIDocumentPickerViewController` + `PHPickerViewController`) | **FIXED & CI VERIFIED** |
| Missing `dart:typed_data` / `copyWith` syntax / redundant imports | Dart analyzer errors in `document_intelligence.dart`, `gguf_inspector.dart`, `app_controller.dart`, and 2 info hints | Fixed imports and named-arg colons; added compact single-line `::error` CI annotations | **FIXED & CI VERIFIED** |
| `macos-14` runner rejected | GitHub Actions retired `macos-14` on Nov 2, 2026 | Switched `ios-preview` to `macos-26` (Apple Silicon) + added `concurrency` group | **FIXED & CI VERIFIED** |
| `ios-sim` linker errors (`_llama_sampler_init_{temp,greedy,dist}`) | `liltorch_native.podspec` lacked `preserve_paths`, SDK-conditional `FRAMEWORK_SEARCH_PATHS`, and explicit `OTHER_LDFLAGS = -framework llama` (verified `llama-sampler.cpp` is compiled into `libllama.a` and `-force_load`ed into `llama.framework` at `b13630`) | Updated `liltorch_native.podspec` (`1f96409` / `345aec8c`); added per-arch `lipo -info` + `nm -gU` verification | **FIXED & CI VERIFIED (`52331942046`, `53233238334`)** |
| CI `nm | grep -q` false failure (`20fe9874` / `53232032896`) | Under `bash` `set -o pipefail`, `grep -q` exiting early sent `SIGPIPE` (141) to `nm -gU` on the fat simulator binary despite all symbols being present | Replaced `nm | grep -q` with pure-bash `case` matching + explicit `arm64`/`x86_64` per-arch checks (`5e947ab5`) | **FIXED & CI VERIFIED (`53233238334`)** |
| `lt_configure` min context & abort cancellation | Context floor `512` blocked `128` benchmark sweep; `lt_cancel()` waited for batch decode completion; `computeSha256:` did not check `NSStreamStatusError` | Lowered context floor to `128`, added `llama_set_abort_callback` + clean cancel return on abort, added `streamError` check in `computeSha256:`, canonical path containment in iOS `documentPicker`, and honest `simulator host-backed` Metal label (`20fe9874`) | **FIXED & CI VERIFIED (`53233238334`)** |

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
| `LilTorch Android CI` (existing Kotlin app) | `5e947ab5` | `53233238261` / `164850985612` | **PASS** (5m38s) | Static checks, JVM tests, signed Debug & Release APKs, `apksigner`; `main` and `latest-build` untouched |
| `flutter-test` (`pub get`, `analyze`, `test`) | `5e947ab5` | `53233238334` / `164850989866` | **PASS** (58s) | Analyzes `integration_test/app_test.dart` & `benchmark_runner.dart`; runs `runtime_test.dart`, `core_services_test.dart`, `benchmark_runner_test.dart` |
| `android-preview` (APK + AAB + SHA-256) | `5e947ab5` | `53233238334` / `164851354777` | **PASS** (9m07s) | Artifact `liltorch-flutter-android-preview` (ID `18438464138`, 69,044,194 bytes) — `app-debug.apk` SHA-256 `54e1da9ed9d809d491f95b691b046e96bb14fea2da9d10c3901a21156e06cc4a`, `app-release.aab` SHA-256 `c1840f9725dc37afd9b031e2ef427626292a23a6adf8fe8037d2d1b7d791f8fc` |
| `ios-preview` (`macos-26`: XCFramework + `ios-sim` + `--release --no-codesign` + archive) | `5e947ab5` | `53233238334` / `164851354807` | **PASS** (11m46s) | Artifact `liltorch-flutter-ios-unsigned` (ID `18438909051`, 11,639,607 bytes), `LilTorch-iOS-unsigned.zip` SHA-256 `b4ae9293673139528fc9f1625966e2fa8b0f4a27a04612d0e4680387816424d8` — **unsigned, NOT directly installable on stock iPhones** |
| `ios-preview` (earlier podspec fix verification) | `f012c154` | `52331942046` / `164842125350` | **PASS** (12m50s) | Artifact `liltorch-flutter-ios-unsigned` (ID `18438263700`, 11,626,905 bytes) |
| `ios-preview` (prior pre-fix run) | `9311d8e2` | `52325295092` / `161830737424` | **FAIL** | `Undefined symbol: _llama_sampler_init_{temp,greedy,dist}` — resolved in `1f96409` / `345aec8c` |

### Verified `llama.xcframework` `lipo` & `nm` Diagnostics (`53233238334`)
- `ios-arm64/llama.framework/llama` (`Non-fat file`, `arm64`):
  - `0000000000261b30 T _llama_sampler_init_dist`
  - `0000000000261ad8 T _llama_sampler_init_greedy`
  - `0000000000262118 T _llama_sampler_init_temp`
- `ios-arm64_x86_64-simulator/llama.framework/llama` (`fat file`, `x86_64 arm64`, verified per-arch via `nm -arch arm64` and `nm -arch x86_64`):
  - `0000000000269194 T _llama_sampler_init_dist`
  - `000000000026913c T _llama_sampler_init_greedy`
  - `000000000026977c T _llama_sampler_init_temp`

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

