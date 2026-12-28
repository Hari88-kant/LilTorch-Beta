#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
platform="${1:-both}"
case "$platform" in android|ios|both);; *) echo "Usage: $0 android|ios|both"; exit 2;; esac
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
# Platform shells generated from the pinned Flutter SDK; never replace checked-in Dart source.
flutter create --no-pub --platforms=android,ios --org dev.liltorch --project-name liltorch_flutter "$tmp/liltorch_flutter"
if [ ! -d android ]; then cp -R "$tmp/liltorch_flutter/android" android; fi
if [ ! -d ios ]; then cp -R "$tmp/liltorch_flutter/ios" ios; fi
if [ ! -f .metadata ]; then cp "$tmp/liltorch_flutter/.metadata" .metadata; fi
python3 - <<'PY'
from pathlib import Path
p=Path("android/app/build.gradle.kts")
s=p.read_text().replace("minSdk = flutter.minSdkVersion", "minSdk = 26").replace("ndkVersion = flutter.ndkVersion", 'ndkVersion = "27.0.12077973"')
p.write_text(s)
p=Path("ios/Runner.xcodeproj/project.pbxproj")
p.write_text(__import__('re').sub(r'IPHONEOS_DEPLOYMENT_TARGET = [0-9.]+;', 'IPHONEOS_DEPLOYMENT_TARGET = 16.4;',p.read_text()))
PY
# CocoaPods integration for the native plugin and file picker.
cp tool/Podfile ios/Podfile
rev=feee865ca632e12074ea7bf8b40f4ea4b4de5499
src=packages/liltorch_native/android/vendor/llama.cpp
mkdir -p "$(dirname "$src")"
if [ ! -d "$src/.git" ]; then
  git clone --depth 1 --branch b13630 https://github.com/ggml-org/llama.cpp.git "$src"
fi
test "$(git -C "$src" rev-parse HEAD)" = "$rev"
if [[ "$platform" == ios || "$platform" == both ]]; then
  [ "$(uname)" = Darwin ] || { echo "iOS framework needs macOS and Xcode"; exit 1; }
  dest=packages/liltorch_native/ios/Frameworks
  mkdir -p "$dest"
  if [ ! -d "$dest/llama.xcframework" ]; then
    (cd "$src" && bash build-xcframework.sh ios-device ios-sim)
    cp -R "$src/build-apple/llama.xcframework" "$dest/"
  fi
fi
flutter pub get
