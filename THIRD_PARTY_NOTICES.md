# Third-Party Licenses and Notices

LilTorch Mobile uses the following open-source software components.

## 1. llama.cpp (ggml-org/llama.cpp, build b13630)

- Commit: `feee865ca632e12074ea7bf8b40f4ea4b4de5499`
- Release Asset: `llama-b13630-bin-android-arm64-snapdragon.tar.gz`
- SHA-256: `10a4774be4c4f0ce288cb127d95d3af0057f02f993aa28e3d1ba2b7acec857b8`
- License: MIT License

```text
MIT License

Copyright (c) 2023-2026 The ggml authors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## 2. Qwen2.5-3B-Instruct (Initial Model — Not Bundled)

- Format: GGUF (`Qwen2.5-3B-Instruct-Q4_0.gguf`, user-imported locally)
- SHA-256: `670d82d0fbee6289b661eb323612c65bd2e97ec8c65cdbd9131aa44d30e9816a`
- License: Qwen Research License (check upstream model card for redistribution terms; LilTorch does not redistribute model weights).

## 3. Android & Kotlin Ecosystem Dependencies

The following libraries are linked at build time via Google Maven / Maven Central under the Apache License, Version 2.0 (unless otherwise noted):

- **Kotlin Standard Library & kotlinx.coroutines / kotlinx.serialization** — Apache 2.0 (JetBrains)
- **AndroidX Core KTX, Core SplashScreen, Activity Compose, Lifecycle, Navigation Compose, Room, DataStore, ExifInterface** — Apache 2.0 (Google)
- **Jetpack Compose UI, Material 3, Animation, Foundation** — Apache 2.0 (Google)
- **Google ML Kit Text Recognition (bundled Latin v16.0.1)** — Google APIs Terms of Service / ML Kit Terms (on-device bundled model, offline execution)
- **JUnit 4** (test scope only) — Eclipse Public License 1.0
- **AndroidX Test JUnit / Espresso** (androidTest scope only) — Apache 2.0 (Google)

Qualcomm, Snapdragon, Adreno, and Hexagon are trademarks of Qualcomm Incorporated.
MediaTek, Dimensity, Immortalis, and NeuroPilot are trademarks of MediaTek Inc.
