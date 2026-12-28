# LilTorch Flutter & iOS Validation Report

**Branch:** `plan/flutter-ios-migration` (Draft PR [#1](https://github.com/Hari88-kant/LilTorch-Beta/pull/1))
**Latest Tested Commit:** `345aec8c55b5e64717fbfa773d9c5350b6ab18d5`
**Preserved `main` Baseline:** `037957d6e39fcb36c1de0bcd337d88f6b6d5817f` (`v0.3.1-alpha`, untouched)
**Date:** 2026-12-28

---

## 1. Root Causes Found & Fixed

| Issue | Root Cause | Resolution | Status |
|---|---|---|---|
| `LilTorch Android CI` failed on `1e29edb` | `scripts/verify_project_static.py` only allowed `dev.liltorch.mobile.*`, rejecting `dev.liltorch.nativebridge` | Scoped package check per directory (`app/` vs `flutter_app/packages/liltorch_native/`) | **FIXED & CI VERIFIED** |
| `flutter pub get` failed on `file_picker: 10.3.11` | `10.3.11` is **retracted** on pub.dev; versions `<= 10.3.10` are affected by **CVE-2026-38093** (CWE-22 path traversal via unsanitized Android `DISPLAY_NAME`) | Removed `file_picker` completely; implemented hardened native OS pickers inside `liltorch_native` (Android SAF `ACTION_OPEN_DOCUMENT` / Photo Picker with `sanitizeFilename` + canonical containment check; iOS `UIDocumentPickerViewController` + `PHPickerViewController`) | **FIXED & CI VERIFIED** |
| Missing `dart:typed_data` / `copyWith` syntax / redundant imports | Dart analyzer errors in `document_intelligence.dart`, `gguf_inspector.dart`, `app_controller.dart`, and 2 info hints | Fixed imports and named-arg colons; added inline `::error` CI annotations | **FIXED & CI VERIFIED** |
| `macos-14` runner rejected | GitHub Actions retired `macos-14` on Nov 2, 2026 | Switched `ios-preview` to `macos-26` (Apple Silicon) + added `concurrency` group to prevent duplicate macOS queue contention | **FIXED & VERIFIED** |
| `ios-sim` linker errors (`_llama_sampler_init_{temp,greedy,dist}`) | `liltorch_native.podspec` lacked `preserve_paths`, SDK-conditional `FRAMEWORK_SEARCH_PATHS`, and explicit `OTHER_LDFLAGS = -framework llama` | Updated `liltorch_native.podspec` and added `lipo -info` / `nm -gU` diagnostics in CI | **PUSHED — AWAITING `macos-26` RUNNER** |

---

## 2. Dependency Compatibility Report

- **CI Flutter / Dart:** Flutter `3.38.5` (Linux & macOS runners); local environment verified with Flutter `3.50.0` / Dart `3.14.0`
- **Direct Runtime Dependencies (`flutter_app/pubspec.yaml`):**
  - `flutter` (SDK)
  - `path_provider: 2.1.5` (official Flutter package)
  - `liltorch_native` (local path plugin; links pinned `llama.cpp` `b13630` commit `feee865ca632e12074ea7bf8b40f4ea4b4de5499`)
- **Removed:** `file_picker: 10.3.11` (retracted; `<= 10.3.10` vulnerable to CVE-2026-38093)
- **Android Build Toolchain:** SDK `36`, build-tools `35.0.0`, NDK `27.0.12077973`, CMake `3.22.1`, Java `17`, `minSdk 26`, `arm64-v8a`
- **iOS Build Toolchain:** `macos-26` Apple Silicon runner, `IPHONEOS_DEPLOYMENT_TARGET = 16.4`, CocoaPods, CMake, `llama.cpp` `build-xcframework.sh ios-device ios-sim` (`GGML_METAL=ON`, `GGML_METAL_EMBED_LIBRARY=ON`, `GGML_BLAS_DEFAULT=ON`)

---

## 3. Verified CI Results Ledger

| Workflow / Job | Commit | Run / Job ID | Result | Evidence / Notes |
|---|---|---|---|---|
| `LilTorch Android CI` (existing Kotlin app) | `345aec8c` | `52328759950` | **PASS** | Static checks, JVM tests, signed Debug & Release APKs, `apksigner`; `latest-build` untouched |
| `flutter-test` (`pub get`, `analyze`, `test`) | `345aec8c` | `52328759957` / `161842070032` | **PASS** (1m05s) | `runtime_test.dart` + `core_services_test.dart` green |
| `android-preview` (APK + AAB + SHA-256) | `345aec8c` | `52328759957` / `161842883825` | **PASS** (7m42s) | Artifact `liltorch-flutter-android-preview` (ID `18062949010`, 67,617,207 bytes) |
| `ios-preview` XCFramework build (`macos-26`) | `9311d8e2` | `52325295092` / `161830737424` | **PASS** (step) | Built `llama.xcframework` (`ios-device` + `ios-sim`) with Metal embedded |
| `ios-preview` (`ios-sim` link) | `9311d8e2` | `52325295092` / `161830737424` | **FAIL** | `Undefined symbol: _llama_sampler_init_{temp,greedy,dist}` — podspec fix pushed in `345aec8c` |
| `ios-preview` (with podspec fix) | `345aec8c` | `52328759957` / `161842883735` | **BLOCKED (infra)** | Queued 15m04s; GitHub returned `"The job was not acquired by Runner of type hosted even after multiple attempts"` (`macos-26` pool saturation) |

---

## 4. Feature Status Matrix (Honest Separation)

| Category | Implemented | CI Compiled / Tested | Physically Verified |
|---|---|---|---|
| Shared 5-tab Flutter UI (`Chat`, `Models`, `Docs`, `Metrics`, `Settings`) + OLED/Charcoal/Light themes | Yes | Yes (`flutter-test`, `android-preview`) | No |
| Versioned bridge `dev.liltorch/runtime.v1` + immediate atomic cancel + `lt_stats` | Yes | Yes (Android APK/AAB; iOS XCFramework step) | No |
| Native OS pickers (Android SAF/PhotoPicker, iOS `UIDocumentPicker`/`PHPicker`) | Yes | Yes (Android); iOS awaiting `macos-26` link run | No |
| GGUF header validator, streaming native SHA-256, resumable HTTPS download | Yes | Yes (Dart tests + Android build) | No |
| Offline Document Intelligence (TXT/MD/code, CSV/TSV math, bounded OOXML DOCX/XLSX, BM25 RAG + citations) | Yes | Yes (`core_services_test.dart` + Android build) | No |
| Native PDF extraction (Android API 35+ `PdfRenderer`, iOS `PDFKit`) & iOS `Vision` OCR | Yes | Yes (Android); iOS awaiting `macos-26` link run | No |
| Android ML Kit OCR inside Flutter bridge | Pending | N/A | Use Kotlin `v0.3.1-alpha` app |
| Qualcomm Hexagon `HTP0` / Adreno OpenCL / Vulkan / MediaTek LiteRT-LM in Flutter bridge | Not active | N/A | CPU-only in Flutter preview |
| Apple Metal GPU acceleration | Wired as optional toggle | XCFramework compiled with `GGML_METAL=ON` | No (requires signed physical iPhone) |
| Apple Neural Engine / Core ML | Separate future track | N/A | Not used by GGUF/Metal |

---

## 5. Pending Work & Next Steps

1. **Re-run iOS CI job** once GitHub's `macos-26` runner pool clears:
   ```bash
   gh run rerun 52328759957 -R Hari88-kant/LilTorch-Beta --failed
   ```
   Verify `nm -gU` symbol notices and green `ios-sim` + `--release --no-codesign` steps.
2. **Physical-device testing** (not executed in this cloud environment; no devices attached):
   - **Qualcomm Snapdragon (`RMX3853`):** Install preview APK side-by-side with `v0.3.1-alpha`, import `Qwen2.5-3B-Instruct-Q4_0.gguf`, verify offline chat, 5 correctness prompts, prefill/decode tok/s, TTFT, load ms, peak RAM, battery/thermal behavior, and airplane mode.
   - **MediaTek Dimensity (ARM64):** Validate portable CPU binary compatibility and ensure no Qualcomm-only flags are applied.
   - **Apple A-series iPhone:** Open `flutter_app/ios/Runner.xcworkspace` in Xcode on a Mac, configure Apple Developer signing, install on device, test CPU first then optional Metal request, Files import, PDFKit/Vision OCR, `ProcessInfo.thermalState`, and `os_proc_available_memory()`.
3. **Do NOT merge `plan/flutter-ios-migration` into `main`** until Android regression, iOS link/build, and physical-device acceptance tests pass.
