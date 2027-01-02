#!/usr/bin/env python3
"""Static consistency checker for LilTorch Mobile (runs offline without Maven/Gradle)."""
import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "app" / "src" / "main"
errors: list[str] = []
warnings: list[str] = []

def check_xml_files() -> None:
    xml_files = sorted(ROOT.rglob("*.xml"))
    xml_files = [f for f in xml_files if "/.gradle/" not in str(f) and "/build/" not in str(f)]
    for path in xml_files:
        try:
            ET.parse(path)
        except ET.ParseError as exc:
            errors.append(f"XML parse error in {path.relative_to(ROOT)}: {exc}")
    print(f"[OK] Checked {len(xml_files)} XML files.")

def strip_kotlin_comments_and_strings(text: str) -> str:
    out: list[str] = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if ch == '/' and nxt == '/':
            while i < n and text[i] != '\n':
                i += 1
        elif ch == '/' and nxt == '*':
            i += 2
            while i + 1 < n and not (text[i] == '*' and text[i + 1] == '/'):
                i += 1
            i += 2
        elif text.startswith('"""', i):
            end = text.find('"""', i + 3)
            i = n if end == -1 else end + 3
        elif ch == '"':
            i += 1
            while i < n:
                if text[i] == '\\':
                    i += 2
                    continue
                if text[i] == '"':
                    i += 1
                    break
                i += 1
        elif ch == "'":
            i += 1
            while i < n:
                if text[i] == '\\':
                    i += 2
                    continue
                if text[i] == "'":
                    i += 1
                    break
                i += 1
        else:
            out.append(ch)
            i += 1
    return "".join(out)

def check_kotlin_files() -> None:
    kt_files = sorted(ROOT.rglob("*.kt"))
    kt_files = [f for f in kt_files if "/build/" not in str(f)]
    for path in kt_files:
        text = path.read_text(encoding="utf-8")
        rel = path.relative_to(ROOT)

        cleaned = strip_kotlin_comments_and_strings(text)

        for open_ch, close_ch in [('{', '}'), ('(', ')'), ('[', ']')]:
            if cleaned.count(open_ch) != cleaned.count(close_ch):
                errors.append(
                    f"Unbalanced {open_ch}{close_ch} in {rel}: "
                    f"{open_ch}={cleaned.count(open_ch)} vs {close_ch}={cleaned.count(close_ch)}"
                )

        m = re.search(r'^\s*package\s+([a-zA-Z0-9_.]+)', text, re.MULTILINE)
        if not m:
            errors.append(f"Missing package declaration in {rel}")
        else:
            pkg = m.group(1)
            rel_posix = rel.as_posix()
            if rel_posix.startswith("flutter_app/packages/liltorch_native/"):
                if not pkg.startswith("dev.liltorch.nativebridge"):
                    errors.append(f"Unexpected package '{pkg}' in {rel}")
            elif not pkg.startswith("dev.liltorch.mobile"):
                errors.append(f"Unexpected package '{pkg}' in {rel}")

        # Ensure no accidental external endpoints in app source
        for hit in re.findall(r'https?://[^\s"\')]+', text):
            if "127.0.0.1" in hit or "localhost" in hit or "LOOPBACK_HOST" in hit:
                continue
            if "github.com/ggml-org/llama.cpp/releases/download/b13630/" in hit:
                continue
            warnings.append(f"External URL in {rel}: {hit}")

    print(f"[OK] Checked {len(kt_files)} Kotlin files.")

def check_manifest_refs() -> None:
    manifest = APP / "AndroidManifest.xml"
    text = manifest.read_text(encoding="utf-8")
    res = APP / "res"

    for attr, folder, ext in [
        (r'@xml/([a-zA-Z0-9_]+)', "xml", ".xml"),
        (r'@mipmap/([a-zA-Z0-9_]+)', "mipmap-anydpi-v26", ".xml"),
    ]:
        for name in re.findall(attr, text):
            target = res / folder / f"{name}{ext}"
            if not target.exists():
                errors.append(f"Manifest references missing resource: {target.relative_to(ROOT)}")

    styles = (res / "values" / "themes.xml").read_text(encoding="utf-8")
    for style in re.findall(r'@style/([a-zA-Z0-9_.]+)', text):
        if f'name="{style}"' not in styles:
            errors.append(f"Manifest references missing style: {style}")

    strings = (res / "values" / "strings.xml").read_text(encoding="utf-8")
    for s in re.findall(r'@string/([a-zA-Z0-9_]+)', text):
        if f'name="{s}"' not in strings:
            errors.append(f"Manifest references missing string: {s}")

    if 'android:extractNativeLibs="true"' not in text:
        errors.append("AndroidManifest.xml must set android:extractNativeLibs=\"true\" for Android 16 W^X compliance.")
    if 'android:allowBackup="false"' not in text:
        warnings.append("android:allowBackup is not false.")
    print("[OK] Checked AndroidManifest.xml resource references and security flags.")

def check_jni_contract() -> None:
    kt = (APP / "java/dev/liltorch/mobile/engine/LlamaJniEngine.kt").read_text(encoding="utf-8")
    cpp = (APP / "cpp/liltorch_jni.cpp").read_text(encoding="utf-8")
    native_methods = re.findall(r'external fun\s+([a-zA-Z0-9_]+)\s*\(', kt)
    for fn in native_methods:
        expected = f"Java_dev_liltorch_mobile_engine_LlamaJniEngine_{fn}"
        count = cpp.count(expected)
        if count < 2:
            errors.append(f"JNI method {expected} expected in both llama and stub paths (found {count}).")
    print(f"[OK] Checked {len(native_methods)} JNI method bindings in both real and stub C++ paths.")

def check_required_deliverables() -> None:
    required = [
        "settings.gradle.kts",
        "build.gradle.kts",
        "gradle/libs.versions.toml",
        "gradle/wrapper/gradle-wrapper.properties",
        "gradlew",
        "gradlew.bat",
        "app/build.gradle.kts",
        "app/proguard-rules.pro",
        "app/src/main/cpp/CMakeLists.txt",
        "app/src/main/cpp/liltorch_jni.cpp",
        ".github/workflows/android-ci.yml",
        "scripts/fetch_llama_cpp.sh",
    ]
    for rel in required:
        if not (ROOT / rel).exists():
            errors.append(f"Missing required project file: {rel}")
    print(f"[OK] Checked {len(required)} required project files.")

def main() -> int:
    check_xml_files()
    check_kotlin_files()
    check_manifest_refs()
    check_jni_contract()
    check_required_deliverables()

    for w in warnings:
        print(f"[WARN] {w}")
    if errors:
        for e in errors:
            print(f"[ERR] {e}")
        return 1
    print("[PASS] All static verification checks passed!")
    return 0

if __name__ == "__main__":
    sys.exit(main())
