#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
OUT_ZIP="${1:-/home/antigravity/LilTorchMobile-source.zip}"

rm -f "${OUT_ZIP}"
(
    cd "${ROOT_DIR}/.."
    zip -r "${OUT_ZIP}" "LilTorchMobile" \
        -x "LilTorchMobile/.gradle/*" \
        -x "LilTorchMobile/.cache/*" \
        -x "LilTorchMobile/build/*" \
        -x "LilTorchMobile/app/build/*" \
        -x "LilTorchMobile/local.properties" \
        -x "LilTorchMobile/app/src/main/jniLibs/arm64-v8a/*.so" \
        -x "LilTorchMobile/.git/*" \
        -x "*.apk"
)
echo "Created source ZIP: ${OUT_ZIP}"
ls -lh "${OUT_ZIP}"
