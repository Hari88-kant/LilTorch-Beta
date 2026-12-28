# LilTorch Flutter preview (0.4.0-dev.1)

An experimental sibling application, not an update over the production Android package. The existing native Android source and releases are unchanged. This vertical slice implements a Flutter chat UI, local GGUF import, load/unload, multi-turn chat template, incremental UTF-8-safe token delivery, stop between decode calls, and CPU inference on ARM64 Android or CPU/requested Metal on iOS. No model is bundled. Import a licensed local GGUF compatible with llama.cpp b13630, e.g. your existing Qwen2.5-3B-Instruct Q4_0 file. Full GGUF integrity is not established by the header check alone; use a trusted model and verify its publisher checksum separately.

Android uses a newly compiled generic CPU llama.cpp native bridge, not the existing Snapdragon optimized backend. Dimensity compatibility, Metal layer placement, thermal behavior and performance require physical verification. No actual NPU support, automatic acceleration fallback or document/OCR/retrieval parity in this preview. Chats are memory-only and context is limited to 2048 tokens; stop during prompt prefill waits for that native call to return. The current app package and history are untouched.

## Build

Use Flutter 3.38.5, Android SDK 36, NDK 27.0.12077973, Java 17, CMake 3.22.1+ on Android; macOS with Xcode, CocoaPods and CMake 3.28+ on iOS. The bootstrap script generates platform shells from Flutter's pinned template, checks out llama.cpp b13630 at full commit feee865ca632e12074ea7bf8b40f4ea4b4de5499 and builds the iOS XCFramework. Run from this directory:

    bash tool/bootstrap.sh android
    flutter analyze
    flutter test
    flutter build apk --debug --target-platform android-arm64

On macOS:

    bash tool/bootstrap.sh ios
    flutter build ios --release --no-codesign

Use Xcode signing and a physical iPhone to install; unsigned Runner.app is only a compilation artifact. For Android install the preview APK alongside the original, import GGUF, load CPU, send a prompt, stop a longer prompt, try airplane mode. On iOS do the identical CPU test first, then unload and select Metal request, load and verify actual operation placement and correctness. Log OS, hardware, model checksum, context, output, token rate, TTFT, memory and battery/thermal state. Stop when device becomes hot. Do not compare unlike workloads.

CI tests mocked channel contracts and widget gating, attempts native ARM64 Android and unsigned iOS builds, does not perform physical inference. A successful compile does not imply correct inference; no speed claims until device measurements. Generated platform shells and native upstream sources are intentionally ignored; bootstrap is required before platform builds.
