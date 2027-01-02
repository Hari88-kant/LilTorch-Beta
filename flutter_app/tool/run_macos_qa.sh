#!/usr/bin/env bash
set -euo pipefail

# Turnkey macOS / Xcode Simulator QA, Build, Symbol Check, and Benchmark Script
# Run on a MacBook with Flutter, Xcode, CocoaPods, and CMake installed.
# Optional: pass a local GGUF path to execute real native inference & benchmarks:
#   LILTORCH_MODEL_PATH=/path/to/Qwen2.5-3B-Instruct-Q4_0.gguf bash tool/run_macos_qa.sh

cd "$(dirname "$0")/.."
OUT_DIR="build/qa_$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$OUT_DIR"

echo "=== Host Environment ===" | tee "$OUT_DIR/env.log"
uname -a | tee -a "$OUT_DIR/env.log"
sysctl -n machdep.cpu.brand_string hw.ncpu hw.memsize 2>/dev/null | tee -a "$OUT_DIR/env.log" || true
flutter doctor -v | tee "$OUT_DIR/flutter_doctor.log"
xcodebuild -version | tee -a "$OUT_DIR/env.log"
pod --version | tee -a "$OUT_DIR/env.log"
cmake --version | tee -a "$OUT_DIR/env.log"
xcrun simctl list runtimes | tee "$OUT_DIR/simctl_runtimes.log"

echo "=== Static Analysis & Unit Tests ==="
flutter pub get | tee "$OUT_DIR/pub_get.log"
flutter analyze | tee "$OUT_DIR/analyze.log"
flutter test --reporter expanded | tee "$OUT_DIR/unit_tests.log"

echo "=== Bootstrap iOS & Build llama.cpp b13630 XCFramework ==="
bash tool/bootstrap.sh ios | tee "$OUT_DIR/bootstrap_ios.log"

echo "=== Verify XCFramework Slices & Required Symbols ==="
XCFW="packages/liltorch_native/ios/Frameworks/llama.xcframework"
for slice in "$XCFW"/*/llama.framework/llama; do
  [ -f "$slice" ] || continue
  echo "--- $slice ---" | tee -a "$OUT_DIR/symbols.log"
  lipo -info "$slice" | tee -a "$OUT_DIR/symbols.log"
  nm -gU "$slice" | grep -E '_llama_sampler_init_(temp|greedy|dist)$' | tee -a "$OUT_DIR/symbols.log"
done

echo "=== Build iOS Simulator (Debug) & Unsigned Device (Release) ==="
flutter build ios --simulator --debug | tee "$OUT_DIR/build_ios_sim.log"
flutter build ios --release --no-codesign | tee "$OUT_DIR/build_ios_release.log"

ditto -c -k --keepParent build/ios/iphoneos/Runner.app "$OUT_DIR/LilTorch-iOS-unsigned.zip"
shasum -a 256 "$OUT_DIR/LilTorch-iOS-unsigned.zip" | tee "$OUT_DIR/checksums.sha256"

echo "=== Boot Available iPhone Simulator & Run integration_test ==="
SIM_ID="$(xcrun simctl list devices available | awk -F '[()]' '/iPhone/{print $2; exit}')"
if [ -n "$SIM_ID" ]; then
  echo "Selected simulator: $SIM_ID" | tee -a "$OUT_DIR/env.log"
  xcrun simctl boot "$SIM_ID" || true
  xcrun simctl bootstatus "$SIM_ID" -b
  flutter devices | tee "$OUT_DIR/flutter_devices.log"

  EXTRA_DEFINES=()
  if [ -n "${LILTORCH_MODEL_PATH:-}" ]; then
    EXTRA_DEFINES+=("--dart-define=LILTORCH_MODEL_PATH=${LILTORCH_MODEL_PATH}")
    EXTRA_DEFINES+=("--dart-define=LILTORCH_RUN_BENCHMARK=true")
  fi
  if [ "${LILTORCH_REQUEST_METAL:-false}" = "true" ]; then
    EXTRA_DEFINES+=("--dart-define=LILTORCH_REQUEST_METAL=true")
  fi
  flutter test integration_test/app_test.dart -d "$SIM_ID" "${EXTRA_DEFINES[@]}" | tee "$OUT_DIR/integration_test.log"
else
  echo "No available iPhone simulator found." | tee -a "$OUT_DIR/env.log"
fi

echo "QA bundle written to: $OUT_DIR"
