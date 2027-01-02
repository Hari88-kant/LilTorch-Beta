# LilTorch cross-platform migration plan
**Status:** baseline audit complete; user authorized immediate Flutter/iOS preview implementation in a separate sibling app. See [Flutter preview](../flutter_app/README.md) for scope, build commands, and parity gaps. Production Android is unchanged; device gates still apply.
**Baseline:** `037957d6e39fcb36c1de0bcd337d88f6b6d5817f` (Android `0.3.1-alpha`, 2026-12-26 CI). Preserve `main` and its rolling release until acceptance gates pass.

## 1. Verified repository baseline

- Kotlin / Jetpack Compose / Material 3, Room, DataStore, offline attachment/document/OCR modules; `dev.liltorch.mobile`, arm64-v8a, min SDK 26, target/compile SDK 36.
- `app/src/main/java/dev/liltorch/mobile/domain/runtime/InferenceEngine.kt`: load/unload, device list, cancellable token/completion/error Flow. `LilTorchApp.kt` owns the service container and lifecycle/telemetry.
- Existing app uses packaged llama-server and optional JNI; retain b13630, model hash, validation, settings, signing and data schema. Do not expose the server externally or move inference into Dart.
- `CrossPlatformBackend.kt`: MediaTek LiteRT-LM is **RESEARCH_ONLY**; load returns UnsupportedOperationException even for a compatible format. Vulkan is **candidate only**; required Vulkan library not packaged in the Snapdragon archive; load also returns UnsupportedOperationException. CPU wrapper exists but portability of the packaged Snapdragon binary on a MediaTek phone is unverified. Separate real runtime support from source-level capability declarations.
- Exact existing evidence: [Android CI #8](https://github.com/Hari88-kant/LilTorch-Beta/actions/runs/51932039367), completed successfully at the baseline commit. Static checks, JVM tests, debug/release build, signature verification and artifact uploads reported success. This is historical CI evidence, not a new run or physical benchmark.
- Artifacts: [debug APK](https://github.com/Hari88-kant/LilTorch-Beta/actions/runs/51932039367/artifacts/17905199772), [release APK](https://github.com/Hari88-kant/LilTorch-Beta/actions/runs/51932039367/artifacts/17906326980), [unit test reports](https://github.com/Hari88-kant/LilTorch-Beta/actions/runs/51932039367/artifacts/17905239852). No independently measured physical-device results are available in this audit.

## 2. Architecture and sequencing

Create a separate Flutter application/module in the existing repository; keep the existing Android release build untouched until parity. Use Dart for widgets, state and shared presentation logic; platform adapters keep native runtime and OS-specific services. Preserve native document intelligence first; port genuinely portable logic only if tests demonstrate parity. Use typed platform channels (Pigeon where appropriate); use event streams or batched callbacks for generation/progress/telemetry; FFI only where appropriate and benchmarked. Never send whole model weights or full bitmaps across platform channels.

```text
Flutter / Dart (Chat, Models, Workspace, Metrics, Settings)
  -> RuntimePort (capabilities, model import/load/unload, token stream,
                  cancel, attachments, diagnostics, thermal and storage)
      -> Android adapter -> current Kotlin services / native llama.cpp
      -> iOS adapter -> Swift / C or C++ bridge / llama.xcframework
  -> Platform-owned persistence and file access
```

| Milestone | Implementation | Exit gate |
|---|---|---|
| M0 | Freeze baseline; gather APK identity, commit, model hash, CI and test data | Known recoverable Android build and physical baseline on GT 6T |
| M1 | MediaTek portable ARM64 CPU build/packaging; ensure Qualcomm-only flags never applied; compare CPU on a real Dimensity | Correct offline generation, actual backend evidence, memory/temperature logs; fail gracefully otherwise |
| M2 | Extract versioned RuntimePort contract over existing Kotlin services, keep Room/DataStore and signing | Contract tests, one request at a time, ordered stream and single completion/error, cancellation, lifecycle cleanup |
| M3 | Flutter feature-equivalent frontend; integrate native adapter incrementally, keep native app available | Flutter analyze/tests + Android build + real Snapdragon parity; preserve chats/models/settings or documented migration |
| M4 | iOS adapter: pinned llama.cpp C API / XCFramework, CPU then Metal; separate Swift document/photo pickers, PDFKit/Vision OCR, app sandbox and thermal/memory APIs | macOS/Xcode CI build + physical iPhone correctness, memory, cancellation and offline tests |
| M5 | Optional Android Vulkan and MediaTek LiteRT-LM/NeuroPilot; optional compatible Core ML Apple model | Driver/vendor runtime/model licensing and actual per-device validation; no automatic selection until proven |
| M6 | Stability/performance, accessibility, battery/thermal, release eligibility | Matched before/after measurements, no unresolved blocking regression, artifact verification and owner approval |

M1 and M2 can overlap as independent work after M0. Actual MediaTek NPU support is a separate deliverable from CPU compatibility. No unsupported GPU/NPU backend should be activated or reported as active. `.litertlm` requires appropriate compatible packages and SoC-specific model; GGUF is not a direct substitute. Apple Neural Engine use requires separately compatible Core ML model/runtime, not a claim inferred from Metal.

## 3. Flutter UI parity checklist

Recreate original OLED/Charcoal/Light design, navigation, accessibility and reduced motion. Preserve onboarding, model import/hash verification, chats/history, streaming Markdown and code copy, cancel/edit/regenerate, document attachments/previews and cited answers, local retrieval, OCR text-only labels, spreadsheet deterministic calculations, diagnostics, actual backend state, profile controls and thermal guardrails. Verify Room migrations rather than reimplementing data storage prematurely. Confirm Android release app ID and signing continuity before any in-place upgrade; never require uninstall to test the migration. Use a separate debug/test identity where needed. iOS app identifier and provisioning require owner setup; never commit signing credentials.

## 4. Test and run protocol

### Automated CI
- Current Android baseline: `gradle testDebugUnitTest`, `gradle assembleDebug`, `gradle assembleRelease`; run existing static checks and verify packaged libs and signing. Keep the current workflow intact.
- After Flutter scaffold exists: pinned Flutter SDK, `flutter pub get`, `dart format --output=none --set-exit-if-changed .`, `flutter analyze`, `flutter test`, and Android debug build. Test adapter error cases and event batching, disposal/cancellation, permission failures, missing/invalid model, corrupted attachments, migration against fixture data, and offline/no-network workflows.
- After iOS native framework exists: macOS runner with pinned Xcode, build unsigned simulator app for smoke tests and unsigned device compile where supported. Use Xcode/authorized signing for installable physical-device builds; simulator success is not evidence of real Metal/NPU acceleration.
- Store CI junit reports/diagnostics and SHA-256 checksums with artifacts; draft PR checks should not publish or overwrite `latest-build`.

### Physical device matrix
| Device / execution | Required scenario | Current evidence |
|---|---|---|
| Realme GT 6T / CPU, OpenCL, HTP0 | Before/after same model/config, real quality and backend, thermal | User reports Android app works; physical APK numbers not supplied in this audit |
| One Dimensity ARM64 phone / CPU | Install, import, chat offline, benchmark and accelerator rejection | Pending |
| Dimensity / Vulkan | Bundle proper backend, validate driver and quality, compare CPU | Evaluation slot only |
| Dimensity / LiteRT-LM | Obtain SDK/runtime/SoC-specific model; verify real backend and correctness | Research-only slot |
| Supported iPhone / CPU, Metal | Model import, loading, chat, streaming/cancel, documents, performance | Not implemented or tested |
| iPhone / Core ML | Model compatibility and actual runtime validation | Optional future work |

Run small representative prompts first: 17+25=42, 12×9=108, capital of India, Python reverse string, RAM/storage explanation. Test invalid file, PDF citations, scanned OCR, XLSX calculations, multiline chat, context trimming, change profile only at safe boundaries, stop/background/idle unload, airplane mode. Do not fabricate support or timings. On thermal warning, stop; retain Android app guardrails. On iOS use `ProcessInfo.thermalState` and available memory APIs; unavailable battery temperature must be reported as unavailable, not simulated. Avoid sustained stress runs until short tests pass and the phone is cool.

For matched benchmarks: same model hash and engine version, prompt/context length, sampling, output cap, thread count/backend, power profile, device/OS, and starting thermal/battery state. Run 3 short repeats after warm-up with cool-down between; log each run, median and spread; measure cold load separately from warm TTFT. Distinct model formats cannot be compared as exact same-model tests unless equivalent, and must be labeled. Collect real requested vs active accelerator, tokens generated, prefill and decode speed, median TTFT, peak accessible app/native memory (define units and measurement), thermal samples, battery change, crashes/cancellation, correctness. Do not interpret battery percentage alone as precise energy use. Compare UI frame jank with Flutter profile/release builds; profile on real hardware. Treat target changes as proposals: no correctness or persistence regressions; investigate any material before/after slowdown (e.g., >10% median decode or TTFT deterioration, controlling variation).

## 5. Results ledger (initial baseline, not new migration results)

| Gate | Observed result | Evidence |
|---|---|---|
| Baseline static checks | PASS | CI run #8 step 8 |
| Baseline JVM unit tests | PASS | CI run #8 step 9; artifact exists; individual count not inspected |
| Baseline debug / release build | PASS | CI run #8 steps 10–11 |
| Signature verification step | PASS | CI run #8 step 12; exact cert identity not inspected |
| CPU/accelerator physical APK metrics | PENDING | Device runs required; earlier Termux reference only |
| Flutter lint/build/test | NOT RUN | No Flutter implementation in baseline |
| iOS build / physical run | NOT RUN | Requires native adapter, macOS/Xcode, device and signing |
| Flutter vs native performance comparison | NOT RUN | Requires both builds under matched conditions |

For each new run, record commit, workflow/run ID, device+OS, APK/app build, model hash/format, requested/active backend, configuration, start/end battery/thermal, correctness, load/TTFT/prefill/decode, peak memory, expected vs actual, pass/fail/blocked, artifact reference and date. Keep sensitive prompts, private documents and signing secrets out of public logs. Use redacted test fixtures.

## 6. Gate for next implementation

Approve M0/M1/M2 before larger migration. Keep this planning branch and draft PR separate from `main`. No release or code migration is implied by this plan. Do not mark MediaTek NPU/Vulkan, Flutter, or iOS as supported until the relevant implementation and device tests pass.

Official implementation references:
- [Flutter platform channels](https://docs.flutter.dev/platform-integration/platform-channels)
- [Flutter iOS setup](https://docs.flutter.dev/platform-integration/ios/setup)
- [llama.cpp Apple XCFramework](https://github.com/ggml-org/llama.cpp/blob/master/docs/xcframework.md)
- [MediaTek LiteRT](https://developers.google.com/edge/litert/next/mediatek)
- [LiteRT-LM NPU](https://developers.google.com/edge/litert/next/litert_lm_npu)
- [Core ML compute units](https://developer.apple.com/documentation/coreml/mlcomputeunits)
