# LilTorch Mobile — Development Changelog

## v0.4.0-dev.2 (`plan/flutter-ios-migration`) — Flutter Cross-Platform Upgrade, iOS Native Bridge & CI Security Fix
- **CI Fixes**:
  - Fixed `scripts/verify_project_static.py` to accept `dev.liltorch.nativebridge` under `flutter_app/packages/liltorch_native/` (resolved `LilTorch Android CI` exit code 1 from `1e29edb`).
  - Removed retracted `file_picker: 10.3.11` (and avoided vulnerable `<= 10.3.10`, **CVE-2026-38093** CWE-22 path traversal). Replaced with hardened native OS pickers inside `liltorch_native` (Android SAF `ACTION_OPEN_DOCUMENT` / `MediaStore.ACTION_PICK_IMAGES` with strict `DISPLAY_NAME` sanitization + canonical path check; iOS `UIDocumentPickerViewController` + `PHPickerViewController`).
  - Updated `.github/workflows/flutter-preview.yml` to run on `plan/flutter-ios-migration` pushes with `flutter analyze`, `flutter test`, Android ARM64 APK + AAB + SHA-256 checksums, and macOS iOS Simulator + unsigned device bundle (`--release --no-codesign`) + SHA-256 checksums.
- **Native Runtime Bridge (`packages/liltorch_native/`)**:
  - Hardened `LilTorchCore.cpp` with `lt_cancel()` checked during both prompt prefill and token decode, `lt_configure(ctx, threads, temp, top_p)`, `lt_load_ex(..., use_mmap)`, and `lt_stats` real timing metrics using verified `llama.cpp` `b13630` APIs.
  - Extended Android (`LilTorchNativePlugin.kt`, `jni.cpp`) with native pickers, `onTrimMemory` (ignoring normal `UI_HIDDEN`), `PowerManager`/`BatteryManager` telemetry, API 35+ `PdfRenderer` text extraction, and streaming `MessageDigest` SHA-256.
  - Extended iOS (`LilTorchNativePlugin.mm`, `liltorch_native.podspec`) with `UIDocumentPickerViewController`, `PHPickerViewController`, `PDFKit`, `Vision` `VNRecognizeTextRequest` OCR, `MTLCreateSystemDefaultDevice` probe, `ProcessInfo.thermalState`, `os_proc_available_memory()`, `CommonCrypto` SHA-256, and honest reporting of unavailable iOS battery temperature & separate Core ML/ANE requirements.
- **Flutter App (`flutter_app/lib/`)**:
  - Replaced single-file preview with modular 5-tab architecture (`Chat`, `Models`, `Docs`, `Metrics`, `Settings`), OLED Black / Charcoal / Light themes, visible bordered composer, Markdown + code copy, conversation search/rename/delete/Markdown export, resumable HTTPS downloader, GGUF header inspection, atomic JSON persistence, bounded OOXML DOCX/XLSX + CSV/TSV + BM25 RAG retrieval with `<untrusted_document_evidence>` prompt-injection guard, and expanded unit/widget tests (`runtime_test.dart`, `core_services_test.dart`).
- **iOS Build Fix, Cancellation Hardening & QA Harness (`2027-01-02`)**:
  - **Verified `macos-26` iOS build PASS (`52331942046`, commit `f012c154`)**: `ios-preview` completed in `12m50s` — `llama.xcframework` built cleanly (`ios-arm64` + fat `x86_64 arm64` simulator slices, each exporting `20 sampler_init` and `42 batch_ext` symbols), both `flutter build ios --simulator --debug` and `flutter build ios --release --no-codesign` linked cleanly (podspec fix from `1f96409` / `345aec8c` confirmed), and artifact `liltorch-flutter-ios-unsigned` (`18438263700`, `11,626,905` bytes) uploaded. `flutter-test` (`164842127052`, `1m03s`) and `android-preview` (`164842126769`, `7m22s`, artifact `18065142931`, `67,617,201` bytes) also passed, and `LilTorch Android CI` (`52331942015`) passed.
  - Lowered `lt_configure` minimum context from `512` to `128`, wired `llama_set_abort_callback` for immediate mid-prefill/decode cancellation (returning `0` cleanly on abort), and added `effective_batch = min(kBatch, g_context_limit)` in `LilTorchCore.cpp`.
  - Added `#if TARGET_OS_SIMULATOR` honest Metal labeling (`simulator host-backed`), `isSimulator` capability flag, canonical path containment in `documentPicker:didPickDocumentsAtURLs:`, and `NSStreamStatusError` / `streamError` checks in `computeSha256:` (`LilTorchNativePlugin.mm`).
  - Added real, non-mocked virtual-device QA & benchmark harness: `flutter_app/lib/services/benchmark_runner.dart`, `flutter_app/test/benchmark_runner_test.dart`, `flutter_app/integration_test/app_test.dart` (with UTF-8 chunk decoding + explicit skip when no GGUF is supplied), and turnkey `flutter_app/tool/run_macos_qa.sh`.
  - Compacted CI error annotations under GitHub's 10-annotation cap, replaced `nm | grep -q` (which hit `SIGPIPE` on fat binaries under `pipefail` in `53232032896`) with pure-bash `case` matching + per-arch `arm64`/`x86_64` checks, and emitted SHA-256 checksums via `::notice` annotations (`5e947ab5`).
  - **Final Verified Green CI (`5e947ab5`)**: `LilTorch Android CI` (`53233238261`, `5m38s`), `flutter-test` (`53233238334` / `164850989866`, `58s`), `android-preview` (`164851354777`, `9m07s`, artifact `18438464138`, APK `54e1da9e…06cc4a`, AAB `c1840f97…91f8fc`), and `ios-preview` on `macos-26` (`164851354807`, `11m46s`, artifact `18438909051`, unsigned zip `b4ae9293…6424d8`) ALL **PASS**.
- **Full ledger**: `docs/FLUTTER_IOS_VALIDATION_REPORT.md`.
- **Pending Verification**: Local host is Linux x86_64 without Xcode, `/dev/kvm`, or Android Emulator system images; simulator launch, AVD execution, real GGUF benchmark sweep, physical-device tests (Snapdragon `RMX3853`, MediaTek Dimensity, signed Apple A-series iPhone), and Android ML Kit OCR inside the Flutter bridge remain pending.

## v0.3.1-alpha — Composer Text Box Fix, Persistent APK Updates & UI Polish
- **Fixed chat composer text box & Android 16 IME insets**:
  - Updated `LilTorchRoot` (`LilTorchNavHost.kt`) to handle edge-to-edge `WindowInsets.ime` cleanly on Android 15/16 (hides bottom `NavigationBar` while keyboard is open, applies `.imePadding()` without double inset gap, and auto-scrolls messages).
  - Replaced invisible-border `OutlinedTextField` in `ChatScreen.kt` with a clearly visible bordered rounded input container (`BasicTextField` with explicit `onSurface` text color, Periwinkle cursor, focused Indigo/Periwinkle hairline border, multiline growth, and `ImeAction.Send`).
- **Seamless In-Place APK Updates (No Uninstall Required)**:
  - Configured `signingConfigs.create("persistent")` in `app/build.gradle.kts` backed by repository secrets (`LILTORCH_KEYSTORE_*`) or local `keystore.properties`, with V1/V2/V3 signing enabled and monotonic CI `versionCode = 10 + GITHUB_RUN_NUMBER`.
  - Both `app-release.apk` (R8-minified, smaller, recommended) and `app-debug.apk` are now consistently signed and verified via `apksigner` in CI so future builds update directly over the existing installation while preserving chats, models, and settings.
- **UI Redesign Pass (Jetpack Compose)**:
  - Refined obsidian OLED, Charcoal, and Light palettes (`Color.kt`, `Theme.kt`) with elevated card gradient tokens (`cardGradientTop`/`cardGradientBottom`) and dedicated `codeBlockBackground`.
  - Upgraded reusable components (`LilTorchComponents.kt`): gradient-sheen `GlassCard`, unified `BrandEmblem`, circular bordered `CircleIconButton`, indigo→violet gradient active pills in `ModeSelectorRow`, and accent-dot `MetricTile`.
  - Styled obsidian code blocks (`MarkdownRenderer.kt`), bottom `NavigationBar` with crisp top hairline divider and periwinkle active indicators (`LilTorchNavHost.kt`), refined `ChatScreen` header/streaming card/message bubbles/collapsible `Show sources (N)` chevron, `OnboardingScreen` intro emblem, and `AttachmentOptionCard` icon badge.
  - Note: Implemented directly in Jetpack Compose (Google Stitch plugin was not connected in the build environment). Keeps `versionName = "0.3.1-alpha"` while CI increments `versionCode` for seamless in-place updates.

## v0.3.0-alpha — Intelligent Workspace, Document & Image Intelligence, Cross-Platform Backends
- **Baseline checkpoint**: `checkpoint/pre-intelligence-v0.2.0` (`3d532d2` / remote `44c53f7`).
- **Document Intelligence**: Added bounded offline parsers for PDF (API 35+ `PdfRenderer.Page.getTextContents()` + `LegacyPdfTextExtractor` + `/Encrypt` detection + scanned-page OCR routing), DOCX (headings/paragraphs/tables, macro skip), XLSX (shared strings, formula vs cached value distinction, deterministic `SUM`/`AVG`/`MIN`/`MAX`/`COUNT`/filter/groupBy), CSV/TSV (quote-aware streaming), TXT, and Markdown.
- **Local Retrieval**: Added `DocumentIndexStore` (SQLite FTS5/BM25 probe → FTS4 fallback → `LocalBm25Retriever`) with `<untrusted_document_evidence>` prompt-injection guard, explicit source citations, and insufficient-evidence handling.
- **Image Intelligence**: Added bundled offline Google ML Kit Text Recognition (`16.0.1`), `ExifInterface` (`1.3.7`) orientation handling, bounded `inSampleSize` decoding + prompt recycle, sequential `Mutex`, `ReceiptParser`, OCR bounding boxes/confidence, explicit OCR-only UI labeling, and Tamil Tesseract evaluation registry entry.
- **Cross-Platform Runtime**: Added `InferenceBackend` abstraction with `ArmCpuBackend` (runtime `/proc/cpuinfo` ISA + KleidiAI eligibility), `SnapdragonOpenClBackend`, `SnapdragonHexagonBackend` (strictly blocked on MediaTek/non-Qualcomm SoCs!), `VulkanGpuBackend` (evaluation slot), and `MediaTekLiteRtLmBackend` (distinct `.litertlm` format, Dimensity 7300–9500 marked `RESEARCH_ONLY`, no NNAPI primary path).
- **Vision Interface**: Added `VisionModelBackend`, `VisionMemoryAdmission` (enforces unloading text model before any future VLM), and SmolVLM-500M / Gemma 3 4B candidate evaluations (not auto-activated).
- **UI**: Added expandable source citations, OCR-based analysis badge, document processing stage badges, Cross-Platform Backend Matrix, Dimensity compatibility table, OCR packs card, and Vision candidate status card.
- **Tests**: Added `DocumentIntelligenceTest` and `ImageAndBackendTest`.

## v0.2.0-alpha — Secure File Attachment System
- **Baseline checkpoint**: `checkpoint/pre-attachments-v0.1.0` (`4082056`).
- Added composer `+` button, animated `AttachmentPickerSheet` (Files, Documents, Photos via Photo Picker, Spreadsheets), `AttachmentTray`, `MessageAttachmentsRow`.
- Added `FileSignatureValidator` (magic-byte & OOXML/ODF structural validation, executable blocking, filename sanitization), `AttachmentStorageManager`, and `AttachmentProcessor` (`Semaphore(2)`, 64 KiB streaming byte guard, `RGB_565` 256px thumbnails, cancel/retry/remove).
- Added Room non-destructive `MIGRATION_1_2` (`messages.attachmentsJson`), Settings attachment limits, and backup exclusions.
- Added `FileSignatureValidatorTest`.
- **CI verified**: GitHub Actions run `51783772350` (`success` in 4m14s, `app-debug.apk` ~96.2 MiB).

## v0.1.0-alpha — Initial LilTorch Mobile Release
- Complete Kotlin + Jetpack Compose + Material 3 offline AI app targeting Realme GT 6T (`RMX3853`).
- Verified `llama.cpp` `b13630` Snapdragon integration (`HTP0`, `GGML_HEXAGON_NHMX=0`, `OPPOLL=0`, `-fa on`, `-t 2`, `-ngl 99`), loopback auth, Adaptive Runtime, GGUF header parser, thermal/battery monitor, all 6 screens, 9 JVM test suites, and GitHub Actions CI.
- **CI verified**: GitHub Actions run `51727843354` (`success` in 6m31s, `app-debug.apk` ~96.1 MiB).
