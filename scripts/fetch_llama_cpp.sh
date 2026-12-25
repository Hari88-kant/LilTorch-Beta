#!/usr/bin/env bash
# Downloads the tested llama.cpp b13630 Snapdragon Android ARM64 release, verifies its SHA-256,
# and stages the executable + shared libraries into app/src/main/jniLibs/arm64-v8a/.
set -euo pipefail

TAG="b13630"
URL="https://github.com/ggml-org/llama.cpp/releases/download/${TAG}/llama-${TAG}-bin-android-arm64-snapdragon.tar.gz"
EXPECTED_SHA256="10a4774be4c4f0ce288cb127d95d3af0057f02f993aa28e3d1ba2b7acec857b8"

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
WORK_DIR="${ROOT_DIR}/.cache/llama-${TAG}"
OUT_DIR="${ROOT_DIR}/app/src/main/jniLibs/arm64-v8a"
ARCHIVE="${WORK_DIR}/llama-${TAG}-bin-android-arm64-snapdragon.tar.gz"

mkdir -p "${WORK_DIR}" "${OUT_DIR}"

if [ ! -f "${ARCHIVE}" ]; then
    echo "Downloading ${URL} ..."
    curl -fL --retry 3 --retry-delay 2 -o "${ARCHIVE}" "${URL}"
fi

echo "Verifying SHA-256..."
ACTUAL_SHA256="$(sha256sum "${ARCHIVE}" | awk '{print $1}')"
if [ "${ACTUAL_SHA256}" != "${EXPECTED_SHA256}" ]; then
    echo "ERROR: SHA-256 mismatch!" >&2
    echo "  Expected: ${EXPECTED_SHA256}" >&2
    echo "  Actual:   ${ACTUAL_SHA256}" >&2
    exit 1
fi
echo "SHA-256 verified OK."

EXTRACT_DIR="${WORK_DIR}/extracted"
rm -rf "${EXTRACT_DIR}"
mkdir -p "${EXTRACT_DIR}"
tar -xzf "${ARCHIVE}" -C "${EXTRACT_DIR}"

# Stage llama-server as libllama_server.so so Android 10-16 extracts it to nativeLibraryDir (executable)
SERVER_BIN="$(find "${EXTRACT_DIR}" -type f -name "llama-server" | head -n 1 || true)"
if [ -z "${SERVER_BIN}" ]; then
    echo "ERROR: llama-server binary not found inside archive!" >&2
    exit 1
fi
cp -f "${SERVER_BIN}" "${OUT_DIR}/libllama_server.so"
chmod 0755 "${OUT_DIR}/libllama_server.so"

# Stage all shared libraries (libllama*.so, libggml*.so, libggml-htp-*.so, etc.)
find "${EXTRACT_DIR}" -type f -name "*.so*" | while read -r lib; do
    base="$(basename "${lib}")"
    # Keep versioned SONAME target cleanly as a real file for APK jniLibs packaging
    case "${base}" in
        *.so)
            cp -f "${lib}" "${OUT_DIR}/${base}"
            chmod 0644 "${OUT_DIR}/${base}"
            ;;
        *.so.*)
            # If no unversioned .so exists beside it, copy it; Android only extracts *.so files
            short="${base%%.so.*}.so"
            if [ ! -e "$(dirname "${lib}")/${short}" ] && [ ! -e "${OUT_DIR}/${short}" ]; then
                cp -f "${lib}" "${OUT_DIR}/${short}"
                chmod 0644 "${OUT_DIR}/${short}"
            fi
            ;;
    esac
done

echo "Staged files in ${OUT_DIR}:"
ls -lh "${OUT_DIR}"
