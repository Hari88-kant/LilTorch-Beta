#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
platform="${1:-both}"
case "$platform" in
  android|ios|both) ;;
  *) echo "Usage: $0 android|ios|both"; exit 2 ;;
esac

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# Platform shells generated from the pinned Flutter SDK; never overwrite checked-in Dart source.
flutter create --no-pub --platforms=android,ios --org dev.liltorch --project-name liltorch_flutter "$tmp/liltorch_flutter"
if [ ! -d android ]; then cp -R "$tmp/liltorch_flutter/android" android; fi
if [ ! -d ios ]; then cp -R "$tmp/liltorch_flutter/ios" ios; fi
if [ ! -f .metadata ]; then cp "$tmp/liltorch_flutter/.metadata" .metadata; fi

python3 - <<'PY'
import plistlib
import re
from pathlib import Path

# Android Gradle hardening & SDK alignment
gradle_file = Path("android/app/build.gradle.kts")
if gradle_file.exists():
    s = gradle_file.read_text(encoding="utf-8")
    s = s.replace("minSdk = flutter.minSdkVersion", "minSdk = 26")
    s = s.replace("ndkVersion = flutter.ndkVersion", 'ndkVersion = "27.0.12077973"')
    gradle_file.write_text(s, encoding="utf-8")

# AndroidManifest privacy default (disable cloud backup of private models/chats)
manifest = Path("android/app/src/main/AndroidManifest.xml")
if manifest.exists():
    m = manifest.read_text(encoding="utf-8")
    if "android:allowBackup=" not in m:
        m = m.replace("<application", '<application\n        android:allowBackup="false"', 1)
        manifest.write_text(m, encoding="utf-8")

# iOS deployment target alignment for llama.cpp b13630 XCFramework
pbx = Path("ios/Runner.xcodeproj/project.pbxproj")
if pbx.exists():
    pbx.write_text(
        re.sub(
            r"IPHONEOS_DEPLOYMENT_TARGET = [0-9.]+;",
            "IPHONEOS_DEPLOYMENT_TARGET = 16.4;",
            pbx.read_text(encoding="utf-8"),
        ),
        encoding="utf-8",
    )

# iOS Info.plist: Files app sharing, local display name, photo library disclosure
info_plist = Path("ios/Runner/Info.plist")
if info_plist.exists():
    with info_plist.open("rb") as f:
        data = plistlib.load(f)
    data["CFBundleDisplayName"] = "LilTorch"
    data["UIFileSharingEnabled"] = True
    data["LSSupportsOpeningDocumentsInPlace"] = True
    data["NSPhotoLibraryUsageDescription"] = (
        "LilTorch reads selected photos strictly on-device for offline OCR text extraction."
    )
    data["NSLocalNetworkUsageDescription"] = (
        "LilTorch runs inference locally on-device without transmitting prompts to external servers."
    )
    with info_plist.open("wb") as f:
        plistlib.dump(data, f)
PY

# CocoaPods integration for the native plugin (zero external file_picker pod needed).
cp tool/Podfile ios/Podfile

rev="feee865ca632e12074ea7bf8b40f4ea4b4de5499"
src="packages/liltorch_native/android/vendor/llama.cpp"
mkdir -p "$(dirname "$src")"
if [ ! -d "$src/.git" ]; then
  git clone --depth 1 --branch b13630 https://github.com/ggml-org/llama.cpp.git "$src"
fi
actual_rev="$(git -C "$src" rev-parse HEAD)"
if [ "$actual_rev" != "$rev" ]; then
  echo "::error title=llama.cpp revision mismatch::Expected $rev, got $actual_rev"
  exit 1
fi

if [[ "$platform" == ios || "$platform" == both ]]; then
  [ "$(uname)" = Darwin ] || { echo "iOS XCFramework build requires macOS and Xcode"; exit 1; }
  dest="packages/liltorch_native/ios/Frameworks"
  mkdir -p "$dest"
  if [ ! -d "$dest/llama.xcframework" ]; then
    (cd "$src" && bash build-xcframework.sh ios-device ios-sim)
    cp -R "$src/build-apple/llama.xcframework" "$dest/"
  fi
fi

flutter pub get
