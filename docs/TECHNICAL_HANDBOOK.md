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

- **Verified in CI**: Static XML/Kotlin/JNI checks, all 12 JVM unit test suites (including `DocumentIntelligenceTest`, `FileSignatureValidatorTest`, `ImageAndBackendTest`), Debug APK & unsigned Release APK compilation.
- **Not yet run on physical hardware**: Airplane-mode E2E testing, real APK RAM/tok/s/TTFT before-vs-after measurements, Hexagon `HTP0` sandbox verification, OCR accuracy benchmarking on real Tamil/receipt photos, and MediaTek Dimensity hardware evaluation.
