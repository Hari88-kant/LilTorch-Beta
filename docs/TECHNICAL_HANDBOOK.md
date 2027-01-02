# LilTorch Technical Handbook

## 1. System Overview

LilTorch Mobile is a privacy-first, offline-first Android AI workspace built on Kotlin, Jetpack Compose, Material 3, Room, DataStore, bundled offline ML Kit Text Recognition, and `llama.cpp` `b13630` (`feee865ca632e12074ea7bf8b40f4ea4b4de5499`).

### Preserved Primary Target Baseline
- **Device**: Realme GT 6T (`RMX3853`) • Snapdragon 7+ Gen 3 (`SM7675`) • Adreno 732 • Hexagon v73 (`HTP0`) • 8 GB RAM • Android 16 (API 36)
- **Model**: `Qwen2.5-3B-Instruct-Q4_0.gguf` (~1.86 GiB, user-imported via SAF)
- **Validated Termux Config**: `HTP0`, `GGML_HEXAGON_NHMX=0`, `GGML_HEXAGON_OPPOLL=0`, `--flash-attn on`, `-t 2`, `-ngl 99`, `low_balanced` (Efficiency) / `balanced` (Performance).
- **Important**: Termux reference throughput (20.77 tok/s `low_balanced`, 23.82 tok/s `balanced`, 13.33 tok/s OpenCL, 9.27 tok/s CPU 4T) is NOT guaranteed APK performance; standalone APK benchmarks must be recorded on physical hardware via **Hardware Diagnostics**.

## 2. Offline Document Intelligence

Supports **PDF, DOCX, XLSX, CSV, TSV, TXT, Markdown**.

- **PDF (`PdfDocumentExtractor.kt`)**:
  - API 35+: Native `PdfRenderer.Page.getTextContents()` processed **one page at a time** (preserving `Page N` references).
  - Older APIs (< 35): Reviewed lightweight `LegacyPdfTextExtractor` (FlateDecode + `Tj`/`TJ`).
  - Detects `/Encrypt` password-protected PDFs safely without crashing.
  - Detects scanned/image-only pages (`< 25` chars) and routes single-page bitmaps sequentially into the OCR engine.
- **Word (`DocxParser.kt`)**:
  - Bounded OOXML ZIP/SAX streaming (zero DOM loading).
  - Extracts headings (`Heading1..6`/`Title`), paragraphs, and table rows preserving heading & `¶N` citations.
  - Skips `vbaProject.bin` / macros and ignores external relationships.
- **Excel (`XlsxParser.kt` + `SpreadsheetAnalytics.kt`)**:
  - Row-by-row SAX streaming over `workbook.xml`, `workbook.xml.rels`, `sharedStrings.xml`, and worksheet XMLs.
  - Tracks sheet name, row number, cell ref (`B4`), and cell type; **distinguishes `<f>` formulas from `<v>` cached values** (never claims cached formula values were recalculated!).
  - Deterministic `SUM`, `AVG`, `MIN`, `MAX`, `COUNT`, `filterRows`, and `groupBy`.
- **Archive & XML Security (`SafeArchiveGuard.kt`)**:
  - Rejects path-traversal entries (`..`, leading `/`), enforces max entry count / per-entry / cumulative uncompressed caps, blocks macro payloads, and disables DTD/XXE/external entities on every SAX parser.
- **Local Retrieval (`DocumentIndexStore.kt` + `LocalBm25Retriever.kt`)**:
  - Probes SQLite `ENABLE_FTS5` for FTS5/`bm25()`, falls back cleanly to SQLite FTS4, and always supports deterministic Kotlin BM25 lexical ranking.
  - Wraps retrieved chunks in `<untrusted_document_evidence>` delimiters — treats document content strictly as untrusted data, never system instructions, and reports insufficient evidence when no chunk matches.

## 3. Optimized Image Intelligence (OCR)

- **Input**: Android Photo Picker (`PickMultipleVisualMedia`) supporting JPG, PNG, WebP (zero storage permissions).
- **Pre-processing (`ImageIntelligenceEngine.kt`)**: EXIF orientation transform (`ExifInterface`), bounded `inJustDecodeBounds` + `inSampleSize` decoding (max 1600px), sequential `Mutex`, prompt `bitmap.recycle()`.
- **OCR Engine**: Bundled offline Google ML Kit Text Recognition (`com.google.mlkit:text-recognition:16.0.1`, Latin). Preserves bounding-box coordinates (`OcrBounds`) and line confidences when available.
- **Receipts (`ReceiptParser.kt`)**: Deterministic extraction of vendor, date, tax (`GST`/`VAT`), currency, and total from OCR text.
- **Tamil OCR Evaluation**: Tracked cleanly in `OcrLanguageRegistry` (`tamil_tesseract_eval`) as *Evaluation Required* using Tesseract + Apache-2.0 `tam.traineddata` (not bundled in the base APK until physical-device accuracy/RAM/latency benchmarks are measured).
- **Honest Mode Labeling**: Because `Qwen2.5-3B-Instruct` is a text-only model, UI & prompts explicitly label photo flows as **OCR-based analysis (text only)**.

## 4. Cross-Platform Runtime (Snapdragon + MediaTek Dimensity)

Modular `InferenceBackend` implementations:
1. **`ArmCpuBackend`** — Portable ARM64 `llama.cpp` CPU path with runtime `/proc/cpuinfo` feature detection (`asimd`, `asimddp`, `i8mm`, `fp16`, `sve`, KleidiAI eligibility). Never requires unsupported ISA instructions.
2. **`SnapdragonOpenClBackend`** — Qualcomm Adreno `GPUOpenCL` only.
3. **`SnapdragonHexagonBackend`** — Preserved validated `b13630` config (`HTP0`, `GGML_HEXAGON_NHMX=0`, `OPPOLL=0`, `-fa on`, `-t 2`, `-ngl 99`). **Strictly blocked on MediaTek/non-Qualcomm SoCs.**
4. **`VulkanGpuBackend`** — Candidate GPU evaluation slot (checks `FEATURE_VULKAN_HARDWARE_LEVEL`; inactive in this APK because the `b13630` Snapdragon archive does not ship `libggml-vulkan.so`).
5. **`MediaTekLiteRtLmBackend`** — Separate `.litertlm` format slot referencing official Google LiteRT-LM + MediaTek NeuroPilot docs:
   - https://developers.google.com/edge/litert/next/mediatek
   - https://developers.google.com/edge/litert/next/litert_lm_npu
   - Explicitly refuses `.gguf` on MediaTek NPU; **no NNAPI primary path**; **never falsely reports NPU active**.
   - Dimensity 7300, 8300, 9000, 9200, 9300, 9400, 9500 are ALL honestly marked `RESEARCH_ONLY` until tested on physical hardware.

## 5. Vision-Language Model Interface (`libmtmd`)

- Evaluated candidates (`VisionMemoryAdmission`):
  - **SmolVLM-500M-Instruct** (`Apache 2.0`, ~1.6 GiB est. RAM with `mmproj`) — best lightweight future candidate.
  - **Gemma 3 4B IT Multimodal** (`Gemma Terms`, ~5.4 GiB est. RAM) — exceeds comfortable 8 GB phone budget.
- Neither is auto-activated. `VisionMemoryAdmission.evaluateLoad(...)` enforces unloading the text model before loading any vision model, and warns that vision encoders/projectors are NOT assumed supported on Snapdragon or MediaTek NPUs.

## 6. Verification & Known Limitations

- **Verified in CI (`main` / `v0.3.1-alpha`)**: Static XML/Kotlin/JNI checks, all 12 JVM unit test suites (including `DocumentIntelligenceTest`, `FileSignatureValidatorTest`, `ImageAndBackendTest`), signed Debug & Release APKs with `apksigner` verification.
- **Not yet run on physical hardware**: Airplane-mode E2E testing, real APK RAM/tok/s/TTFT before-vs-after measurements, Hexagon `HTP0` sandbox verification, OCR accuracy benchmarking on real Tamil/receipt photos, and MediaTek Dimensity hardware evaluation.

## 7. Cross-Platform Flutter & iOS Architecture (`plan/flutter-ios-migration`)

- **Isolation**: `flutter_app/` is developed on branch `plan/flutter-ios-migration` as a sibling preview (`0.4.0-dev.2+2`). The production Kotlin Android app (`dev.liltorch.mobile`, `0.3.1-alpha`) and `main` branch remain untouched until regression and physical-device acceptance gates pass.
- **Dependency Security Fix (`file_picker` CVE-2026-38093)**:
  - `file_picker: 10.3.11` was **retracted** on pub.dev, and versions `<= 10.3.10` are affected by **CVE-2026-38093** (CWE-22 path traversal via unsanitized `DISPLAY_NAME`).
  - Rather than downgrading to a vulnerable release, `file_picker` was **removed completely** and replaced with hardened native OS pickers inside `packages/liltorch_native/`:
    - Android: SAF `ACTION_OPEN_DOCUMENT` & API 33+ `MediaStore.ACTION_PICK_IMAGES` with strict `sanitizeFilename(...)`, canonical path containment checks, streaming byte-cap copy, and zero unrestricted storage permissions.
    - iOS: `UIDocumentPickerViewController` (security-scoped URL access) & `PHPickerViewController`, plus `UIFileSharingEnabled` / `LSSupportsOpeningDocumentsInPlace` in `Info.plist`.
- **Shared Versioned Bridge (`dev.liltorch/runtime.v1`)**:
  - `LilTorchCore.cpp` uses verified `llama.cpp` `b13630` APIs (`feee865ca632e12074ea7bf8b40f4ea4b4de5499`), including `llama_batch_ext`, `llama_process`, `LLAMA_LOAD_MODE_MMAP`, configurable `context_length` (`128–4096`), `threads`, `temperature`, `top_p`, `llama_set_abort_callback` + atomic `lt_cancel()` for immediate mid-prefill/decode cancellation, persistent model/context/batch/greedy-sampler reuse, thread updates via `llama_set_n_threads`, safe LCP KV-cache prefix reuse (`llama_memory_seq_rm`, always keeping >= 1 token for logits; falls back to `llama_memory_clear`), `lt_trim_memory()` for OS memory pressure, bounded batching (`256` on `ctx >= 1024`, `128` below), and real `lt_stats` timings (`load_ms`, `prefill_ms` over newly evaluated tokens, `decode_ms`, `kv_reused_tokens`, `ctx_reused`).
  - Android exposes portable ARM64 CPU only (never reports Hexagon/OpenCL/MediaTek NPU active from the Flutter preview bridge), real `PowerManager.currentThermalStatus`, `BatteryManager`, `ActivityManager.MemoryInfo`, API 35+ `PdfRenderer.Page.getTextContents()`, `onTrimMemory`/`onLowMemory` -> `lt_trim_memory()`, and streaming `MessageDigest` SHA-256.
  - iOS compiles `llama.xcframework` (`build-xcframework.sh ios-device ios-sim`; verified on `macos-26` runs `52331942046`, `53233238334`, `53243358458`, exporting `T _llama_sampler_init_{dist,greedy,temp}` in `ios-arm64` and per-arch `arm64`/`x86_64` simulator slices) with explicit SDK-conditional `FRAMEWORK_SEARCH_PATHS` and `OTHER_LDFLAGS = -framework llama` in `liltorch_native.podspec`. Defaults to Apple ARM64 CPU with optional Metal GPU request (labeled `simulator host-backed` inside Xcode Simulator). **Explicitly notes that Metal/GGUF does NOT use Apple Neural Engine** (ANE requires separate Core ML models). Uses `PDFKit`, `VNRecognizeTextRequest` Vision OCR (explicitly labeled OCR-based text only), `ProcessInfo.thermalState`, `os_proc_available_memory()`, `didReceiveMemoryWarning` -> `lt_trim_memory()`, `CommonCrypto` SHA-256 (with `NSStreamStatusError` verification), canonical path containment in `UIDocumentPicker`, and reports battery temperature as unavailable via public iOS APIs.
- **Offline Flutter Workspace (`flutter_app/lib/`)**:
  - 5-tab adaptive UI (`Chat`, `Models`, `Docs`, `Metrics`, `Settings`) with OLED Black, Charcoal, and Light themes, glass-inspired cards, visible bordered composer, Markdown + copyable code blocks, history search/rename/delete/Markdown export, hardened resumable HTTPS downloader (`.part.meta`, `If-Range`/`ETag`, strict `Content-Range`, `416`, HTTPS-only redirects, progress throttling, optional pre-promotion SHA-256), GGUF header inspection, isolate-offloaded atomic JSON persistence (`PersistenceStore`), bounded ZIP/OOXML DOCX/XLSX parser (with pre-inflate header size guard), streaming CSV/TSV (O(1) running numeric stats) and TXT/MD indexers off the UI isolate (`parseFileOffUiThread`), and BM25 RAG retrieval (`retrieveOffUiThread`) with `<untrusted_document_evidence>` prompt-injection guard and citations.
  - Rebuild isolation: `MaterialApp` listens only to `themeNotifier`; tabs have individual `ListenableBuilder`s; live OS telemetry (`5s` idle / `3s` generating), download progress, and status text update via dedicated `ValueNotifier`s; chat bubbles and streaming cards use `RepaintBoundary`.
  - Adaptive profiles (`RuntimePolicy`): `Efficiency`, `Balanced`, and `Performance` adapt to CPU cores, low-RAM caps (`<= 4.5 GiB` total or `< 2.15 GiB` free), discharging low-battery (`<= 15%`), simulator Metal gating, and OS thermal protections (`>= 40°C` warn / `>= 42°C` pause).
- **Automated Virtual-Device QA & Benchmark Harness**:
  - `flutter_app/lib/services/benchmark_runner.dart` runs real, non-mocked native inference sweeps (`128/512/1024/2048` ctx × `64/128/256` max tokens × `1/2/4/8` threads, 1 warm-up + 3 measured repetitions, decode cancellation latency, and a cold-vs-warm multi-turn KV-cache reuse probe) and emits JSON, CSV, and Markdown reports with median, min, max, mean, spread, and standard deviation.
  - `flutter_app/integration_test/app_test.dart` tests 5-tab navigation, theme switching, reduced-motion toggle, controlled document/corrupt-GGUF fixtures, native capability/telemetry probes, and optional real GGUF correctness + benchmark runs (`--dart-define=LILTORCH_MODEL_PATH=...`; explicitly skips native generation when absent).
  - `flutter_app/tool/run_macos_qa.sh` automates MacBook/Xcode Simulator setup, `lipo`/`nm` symbol verification, simulator + unsigned device builds, SHA-256 checksums, and `integration_test` execution.

