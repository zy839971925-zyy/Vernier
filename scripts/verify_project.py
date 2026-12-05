#!/usr/bin/env python3
import argparse
import hashlib
import os
import pathlib
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET


def strip_kt(code: str) -> str:
    out = []
    i, n = 0, len(code)
    while i < n:
        c = code[i]
        if c == "/" and i + 1 < n and code[i + 1] == "/":
            while i < n and code[i] != "\n":
                i += 1
        elif c == "/" and i + 1 < n and code[i + 1] == "*":
            i += 2
            while i + 1 < n and not (code[i] == "*" and code[i + 1] == "/"):
                i += 1
            i += 2
        elif code[i : i + 3] == '"""':
            i += 3
            while i < n and code[i : i + 3] != '"""':
                i += 1
            i += 3
        elif c == '"':
            i += 1
            while i < n and code[i] != '"':
                i += 2 if code[i] == "\\" else 1
            i += 1
        elif c == "'":
            i += 1
            while i < n and code[i] != "'":
                i += 2 if code[i] == "\\" else 1
            i += 1
        else:
            out.append(c)
            i += 1
    return "".join(out)


def run_preflight(root: pathlib.Path, check_env: bool = True) -> int:
    proj = root
    errors = []

    if not proj.exists():
        print("[FAIL] Missing android-project/")
        return 1

    source = proj / "app/src"
    # 1. XML parse check
    xmls = sorted(source.rglob("*.xml"))
    for xf in xmls:
        try:
            ET.parse(xf)
        except Exception as e:
            errors.append(f"XML parse error in {xf}: {e}")

    # 2. Kotlin lexical balance & zero WebView check
    kts = sorted(source.rglob("*.kt"))
    for kf in kts:
        raw = kf.read_text(encoding="utf-8")
        if "WebView" in raw:
            errors.append(f"Forbidden WebView reference in {kf}")
        clean = strip_kt(raw)
        if clean.count("{") != clean.count("}"):
            errors.append(f"Brace mismatch in {kf}")
        if clean.count("(") != clean.count(")"):
            errors.append(f"Paren mismatch in {kf}")

    # 3. Manifest permissions & Vernier branding & icons & fonts
    manifest = (proj / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
    for perm in [
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.ACCESS_COARSE_LOCATION",
        "android.permission.ACCESS_FINE_LOCATION",
    ]:
        if perm not in manifest:
            errors.append(f"Missing permission in AndroidManifest.xml: {perm}")

    strings = (proj / "app/src/main/res/values/strings.xml").read_text(encoding="utf-8")
    if ">Vernier<" not in strings:
        errors.append("app_name in strings.xml is not Vernier")

    for req_file in [
        "app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
        "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png",
        "app/src/main/res/drawable/ic_launcher_monochrome.xml",
        "app/src/main/res/font/konghou_matrix_regular.ttf",
        "app/src/main/res/font/konghou_matrix_bold.ttf",
        "app/src/main/java/com/vernierweather/app/data/location/NativeLocationProvider.kt",
    ]:
        if not (proj / req_file).exists():
            errors.append(f"Missing required project asset: {req_file}")

    # 4. Optional environment check (JDK 17 & ANDROID_HOME)
    if check_env:
        java_out = subprocess.run(["java", "-version"], capture_output=True, text=True)
        ver_str = (java_out.stderr or "") + (java_out.stdout or "")
        if 'version "17.' not in ver_str and "openjdk 17" not in ver_str.lower():
            print(f"[WARN] Active Java is not 17.x:\n{ver_str.strip()}")
        sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
        if not sdk or not pathlib.Path(sdk, "platforms/android-35").exists():
            print(f"[WARN] Android SDK 35 not detected at ANDROID_HOME={sdk}")

    if errors:
        for e in errors:
            print("[FAIL]", e)
        return 1

    print(f"[PASS] Preflight static gate OK: {len(xmls)} XML, {len(kts)} Kotlin, 0 WebView, Vernier icons & GPS verified.")
    return 0


def run_postbuild(apk_path: pathlib.Path) -> int:
    if not apk_path.exists() or apk_path.stat().st_size < 100_000:
        print(f"[FAIL] APK missing or too small: {apk_path}")
        return 1

    sha = hashlib.sha256(apk_path.read_bytes()).hexdigest()
    print(f"[INFO] APK: {apk_path} ({apk_path.stat().st_size:,} bytes) SHA256={sha}")

    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    apksigner = shutil.which("apksigner")
    if not apksigner and sdk:
        bt = sorted(pathlib.Path(sdk, "build-tools").glob("*/apksigner"))
        if bt:
            apksigner = str(bt[-1])
    if apksigner:
        res = subprocess.run([apksigner, "verify", "-v", str(apk_path)], capture_output=True, text=True)
        if res.returncode != 0:
            print("[FAIL] apksigner verify failed:\n", res.stdout, res.stderr)
            return 1
        print("[PASS] apksigner verify OK")
    else:
        print("[WARN] apksigner not found in PATH or ANDROID_HOME; skipping signature verification.")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--stage", choices=["preflight", "postbuild"], required=True)
    ap.add_argument("--apk", type=str, default="")
    ap.add_argument("--no-env", action="store_true")
    args = ap.parse_args()
    root = pathlib.Path(__file__).resolve().parent.parent
    if args.stage == "preflight":
        return run_preflight(root, check_env=not args.no_env)
    return run_postbuild(pathlib.Path(args.apk))


if __name__ == "__main__":
    sys.exit(main())
