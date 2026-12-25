# Benchmark Methodology & Validation Status

LilTorch strictly separates **Termux reference measurements**, **measured standalone APK results**, and **untested features**.

## 1. Termux Reference Measurements (Physical Realme GT 6T, RMX3853)

Obtained externally on the target device via Termux using `Qwen2.5-3B-Instruct-Q4_0.gguf` and `llama.cpp` `b13630`. These are **reference baselines**, NOT guaranteed APK throughput, battery efficiency, or sustained performance:

| Configuration | Reference tok/s | Notes |
|---|---:|---|
| CPU 2 threads | 8.71 | Reference |
| CPU 4 threads | 9.27 | Best CPU thread count (6T=5.53, 8T=6.39) |
| GPU OpenCL (8 / 24 / full offload) | 6.89 / 10.07 / 13.33 | Full offload requested |
| NPU HTP0 w/o Flash Attention (8 / 24 / full) | 15.14 / 15.59 / 16.92 | Before FA optimization |
| Hybrid NPU/GPU experiment | 10.67 | Slower than NPU-only |
| NPU corrected (`NHMX=0`, FA on, 1/2/4/8T) | 24.20 / 24.61 / 24.55 / 24.42 | Synthetic sweep |
| NPU poll sweep (poll 0 / 25 / 50) | 24.67 / 24.30 / 23.75 | Poll 0 best |
| NPU `power_saver` | 16.47 | Conservative profile |
| NPU `low_balanced` | 22.04 | Synthetic peak |
| NPU `balanced` | 24.25 | Synthetic peak |
| Thermal monitored `low_balanced` | 20.77 | Battery 37.5°C start → 37.5°C max |
| Thermal monitored `balanced` | 23.82 | Battery 37.5°C start → 38.0°C max |
| Extended synthetic (60 × 256 tokens) | 21.84 avg | Device became noticeably warm |

## 2. Standalone APK Measured Results

**Status: Not yet executed on physical hardware.**
This environment does not have an attached Android device or external Maven/release-asset access. Once built via CI or Android Studio and installed on the Realme GT 6T, run **Hardware Diagnostics → Standalone APK Backend Validation** and **Performance Dashboard → Run Validation & Record APK Benchmark**. Real runs are saved to Room with `isReferenceTermux = false` and rendered in green (`[APK]`) alongside reference bars (`[Ref]`).

## 3. Experimental Thermal Guardrails

- Start benchmark only below `38.0°C` battery temperature.
- Stop benchmark generation at `42.0°C`, a `+3.0°C` rise, `Moderate`-or-higher Android thermal status, or battery `≤ 15%` (when not charging).
- These are experimental app-level policies, **not** guaranteed hardware safety limits.
- CPU and NPU die temperatures are reported as `Unavailable` on non-root Android 16; battery temperature is never misrepresented as die temperature.
