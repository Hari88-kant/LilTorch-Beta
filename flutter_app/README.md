# LilTorch Flutter Cross-Platform App (`0.4.0-dev.2+2`)

Experimental sibling application on branch `plan/flutter-ios-migration`. Does **not** overwrite the production Kotlin Android app (`dev.liltorch.mobile`, `0.3.1-alpha`).

## Implemented Features

- **5-Tab Adaptive UI**: `Chat`, `Models`, `Docs`, `Metrics`, `Settings` with OLED Black, Charcoal, and Light themes, glass-inspired cards, reduced-motion support, and IME-aware bottom navigation.
- **Shared Versioned Native Bridge (`dev.liltorch/runtime.v1`)**:
  - Uses pinned `llama.cpp` `b13630` (`feee865ca632e12074ea7bf8b40f4ea4b4de5499`).
  - Supports configurable context (`128–4096`), thread count, temperature, top-p, `mmap`, immediate atomic cancel during both prefill and decode (`llama_set_abort_callback`), and measured timing metrics (`loadMs`, `prefillMs`, `decodeMs`, `promptTokens`, `generatedTokens`, TTFT).
  - Hardened zero-third-party-picker design replacing retracted `file_picker: 10.3.11` (and avoiding CVE-2026-38093 in `<= 10.3.10`):
    - Android: SAF `ACTION_OPEN_DOCUMENT` / API 33+ Photo Picker with strict `DISPLAY_NAME` sanitization and canonical path containment.
    - iOS: `UIDocumentPickerViewController` (security-scoped URLs) + `PHPickerViewController`.
- **Model Management**: Local GGUF import, header validation, user-initiated resumable HTTPS download (`.part` resume), streaming native SHA-256 verification, RAM/storage admission checks, load/unload/switch, delete confirmation. No models are bundled.
- **Offline Document Intelligence & OCR**: TXT, Markdown, code files, CSV/TSV deterministic math (`SUM`/`AVG`/`MIN`/`MAX`/`COUNT`), bounded OOXML DOCX/XLSX ZIP parsing (blocks path traversal & macros), native PDF extraction (iOS `PDFKit`, Android API 35+ `PdfRenderer`), iOS Apple `Vision` OCR (explicitly labeled OCR-based text only), and BM25 RAG retrieval with `<untrusted_document_evidence>` guard & citations.
- **Hardware & Thermal Honesty**:
  - Android Flutter preview runs portable **ARM64 CPU only** (never claims Hexagon/OpenCL/MediaTek NPU active from this bridge).
  - iOS defaults to **Apple ARM64 CPU** with optional **Metal GPU** request (labeled `simulator host-backed` when running in Xcode Simulator). Metal/GGUF does **not** use Apple Neural Engine (ANE requires separate Core ML models). Battery temperature is reported as `N/A` on iOS.

## Dependencies

- Flutter `3.38.5` (CI) / tested locally with Flutter `3.50.0` • Dart `>=3.8.0 <4.0.0`
- `path_provider: 2.1.5` (official Flutter package)
- `liltorch_native` (local path plugin; links `llama.cpp` `b13630`)
- `integration_test` (Flutter SDK, `dev_dependencies` only)
- No `file_picker` dependency (eliminates CVE-2026-38093).

## Build & Test Commands

```bash
# Android (Linux/macOS/CI)
cd flutter_app
bash tool/bootstrap.sh android
flutter analyze
flutter test --reporter expanded
flutter build apk --debug --target-platform android-arm64
flutter build appbundle --release --target-platform android-arm64

# iOS (macOS with Xcode 16+, CocoaPods, CMake 3.28+)
cd flutter_app
bash tool/bootstrap.sh ios
flutter build ios --simulator --debug
flutter build ios --release --no-codesign

# Turnkey macOS / Xcode Simulator QA, symbol audit & real GGUF benchmark sweep
cd flutter_app
LILTORCH_MODEL_PATH=/path/to/Qwen2.5-3B-Instruct-Q4_0.gguf bash tool/run_macos_qa.sh
# Optional Metal simulator probe (labeled host-backed):
# LILTORCH_MODEL_PATH=/path/to/model.gguf LILTORCH_REQUEST_METAL=true bash tool/run_macos_qa.sh

# Android ARM64 Emulator QA & benchmark sweep (requires Android API 36 ARM64 AVD)
cd flutter_app
flutter test integration_test/app_test.dart -d emulator-5554 \
  --dart-define=LILTORCH_MODEL_PATH=/data/local/tmp/Qwen2.5-3B-Instruct-Q4_0.gguf \
  --dart-define=LILTORCH_RUN_BENCHMARK=true
```

## Installing on a Physical iPhone

CI produces an **unsigned** compilation artifact (`LilTorch-iOS-unsigned.zip`). Unsigned builds are **not** directly installable on stock iPhones. To install on a physical iPhone:

1. On a Mac with Xcode, run `bash tool/bootstrap.sh ios` inside `flutter_app/`.
2. Open `flutter_app/ios/Runner.xcworkspace` in Xcode.
3. Select the `Runner` target → **Signing & Capabilities** → select your Apple Developer Team and set a unique Bundle Identifier.
4. Connect your iPhone (Developer Mode enabled on iOS 16+) and press **Run** (Release profile recommended for real performance checks).
5. Copy `Qwen2.5-3B-Instruct-Q4_0.gguf` into **Files → On My iPhone → LilTorch** or import via **Models → Import**.

## Current Limitations & Physical Verification Gaps

- No physical-device runs have been executed in CI on Realme GT 6T (`RMX3853`), MediaTek Dimensity, or Apple A-series iPhones.
- Android OCR inside the Flutter bridge is pending ML Kit binding (use the production Kotlin app `v0.3.1-alpha` for bundled ML Kit OCR on Android).
- Qualcomm Hexagon `HTP0`, Adreno OpenCL, Vulkan, MediaTek LiteRT-LM/NeuroPilot, and Apple Core ML/ANE remain unactivated in this Flutter bridge until validated separately on physical hardware.
