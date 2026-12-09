#!/usr/bin/env python3
"""
Vernier Dual-Platform Static Engineering Gate (Android + iOS/iPadOS).
Enforces executable architectural invariants so recurring regressions are caught
deterministically without bloating AI agent context files.
"""
import argparse
import hashlib
import os
import pathlib
import re
import shutil
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET


def strip_c_like(code: str) -> str:
    """Strips line/block comments and string literals for balanced delimiter checking."""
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


def check_dual_platform_weather_parity(proj: pathlib.Path, errors: list[str]) -> None:
    kt_models = (proj / "app/src/main/java/com/vernierweather/app/domain/model/WeatherModels.kt").read_text(encoding="utf-8")
    swift_sky = (proj / "ios/Sources/SkyPalette.swift").read_text(encoding="utf-8")

    m_kt = re.search(r"enum class WeatherGlyphType\s*\{([^}]+)\}", kt_models, re.S)
    if not m_kt:
        errors.append("Cannot locate enum WeatherGlyphType in Android WeatherModels.kt")
        return
    kt_states = [s.strip().rstrip(",") for s in m_kt.group(1).splitlines() if s.strip() and not s.strip().startswith("//")]

    m_sw = re.search(r"enum AtmosphericKind:\s*String\s*\{(.+?)\n\s*init\(", swift_sky, re.S)
    swift_states = re.findall(r'=\s*"([A-Z_]+)"', m_sw.group(1)) if m_sw else []
    if set(kt_states) != set(swift_states) or len(kt_states) != 12:
        errors.append(f"Dual-platform 12-state weather parity mismatch: Android={kt_states} vs iOS={swift_states}")


def check_vma_atlas(proj: pathlib.Path, errors: list[str]) -> None:
    vma_path = proj / "ios/Resources/VernierMatrix.vma"
    if not vma_path.exists():
        errors.append("Missing iOS dot-matrix atlas: ios/Resources/VernierMatrix.vma")
        return
    data = vma_path.read_bytes()
    if len(data) < 12 or data[:4] != b"VMA1":
        errors.append("Invalid VMA header in ios/Resources/VernierMatrix.vma (expected VMA1)")
        return
    dot_count, samples, rate, type_count = struct.unpack(">HHHH", data[4:12])
    if dot_count < 800 or type_count != 12:
        errors.append(f"Unexpected VMA atlas dimensions: dots={dot_count}, types={type_count} (expected >=800 dots, 12 types)")


def check_ios_sources(proj: pathlib.Path, errors: list[str]) -> tuple[int, int]:
    ios_dir = proj / "ios/Sources"
    swifts = sorted(ios_dir.rglob("*.swift"))
    metals = sorted(ios_dir.rglob("*.metal"))
    forbidden_ios = [
        ("UIScreen.main", "iPhone Duo HIG forbids UIScreen.main; size from container geometry"),
        ("UIDevice.current.orientation", "iPhone Duo HIG forbids UIDevice.current.orientation for layout"),
        ("userInterfaceIdiom == .phone", "iPhone Duo HIG forbids idiom-based layout branching"),
        ("userInterfaceIdiom == .pad", "iPhone Duo HIG forbids idiom-based layout branching"),
    ]
    for sf in swifts:
        raw = sf.read_text(encoding="utf-8")
        clean = strip_c_like(raw)
        if clean.count("{") != clean.count("}"):
            errors.append(f"Swift brace mismatch in {sf.relative_to(proj)}")
        if clean.count("(") != clean.count(")"):
            errors.append(f"Swift paren mismatch in {sf.relative_to(proj)}")
        for needle, reason in forbidden_ios:
            if needle in clean:
                errors.append(f"Forbidden iOS pattern '{needle}' in {sf.relative_to(proj)}: {reason}")
    for mf in metals:
        raw = mf.read_text(encoding="utf-8")
        clean = strip_c_like(raw)
        if clean.count("{") != clean.count("}"):
            errors.append(f"Metal brace mismatch in {mf.relative_to(proj)}")
        has_stitchable = "[[ stitchable ]]" in raw
        has_render_pipeline = ("vertex " in raw and "fragment " in raw)
        if not (has_stitchable or has_render_pipeline):
            errors.append(f"Metal shader missing [[ stitchable ]] or vertex/fragment entry in {mf.relative_to(proj)}")
    return len(swifts), len(metals)


def check_vernier_7_architecture(proj: pathlib.Path, errors: list[str]) -> None:
    metal_view = (proj / "ios/Sources/VernierMetalSkyView.swift").read_text(encoding="utf-8")
    metal_shader = (proj / "ios/Sources/AtmosphereEngine2.metal").read_text(encoding="utf-8")
    sky_palette = (proj / "ios/Sources/SkyPalette.swift").read_text(encoding="utf-8")
    render_state_swift = (proj / "ios/Sources/WeatherRenderState.swift").read_text(encoding="utf-8")
    android_hdr = (proj / "app/src/main/java/com/vernierweather/app/core/optics/AndroidDisplayHdrController.kt").read_text(encoding="utf-8")
    android_sched = (proj / "app/src/main/java/com/vernierweather/app/core/optics/AtmosphereScheduler.kt").read_text(encoding="utf-8")

    for req in ["wantsExtendedDynamicRangeContent", "rgba16Float", "extendedLinearDisplayP3", "window?.windowScene?.screen"]:
        if req not in metal_view:
            errors.append(f"VernierMetalSkyView.swift missing real Metal EDR contract '{req}'")
    if "vertex SkyVertexOut vernierSkyVertex" not in metal_shader or "fragment float4 vernierSkyFragment" not in metal_shader:
        errors.append("AtmosphereEngine2.metal missing vernierSkyVertex/vernierSkyFragment entry points")
    if "connectedScenes\n            .compactMap({ $0 as? UIWindowScene })\n            .first?.screen" in sky_palette:
        errors.append("SkyPalette.swift must not regress to connectedScenes.first EDR query")
    if "AtmosphereRenderDemand" not in render_state_swift:
        errors.append("WeatherRenderState.swift missing adaptive AtmosphereRenderDemand")
    if "HdrCapabilityResolver" not in android_hdr or "COLOR_MODE_HDR" not in android_hdr:
        errors.append("AndroidDisplayHdrController.kt missing HdrCapabilityResolver/COLOR_MODE_HDR")
    if "AtmosphereScheduler" not in android_sched:
        errors.append("AtmosphereScheduler.kt missing adaptive frame scheduler")


def check_motion_and_stage_manager_guards(proj: pathlib.Path, errors: list[str]) -> None:
    app_swift = (proj / "ios/Sources/VernierApp.swift").read_text(encoding="utf-8")
    atmo_swift = (proj / "ios/Sources/WeatherAtmosphere.swift").read_text(encoding="utf-8")
    atmo_kt = (proj / "app/src/main/java/com/vernierweather/app/ui/components/LiveWeatherAtmosphereLayer.kt").read_text(encoding="utf-8")

    if "GeometryReader" not in app_swift or "VernierLayoutMetrics.resolve" not in app_swift:
        errors.append("VernierApp.swift must resolve layout metrics directly from parent GeometryReader")
    if "@State private var liveViewportSize" in app_swift or "onGeometryChange(for: CGSize.self)" in app_swift:
        errors.append("VernierApp.swift must not re-introduce onGeometryChange -> @State liveViewportSize feedback loop")
    if ".ignoresSafeArea(.all)" not in app_swift:
        errors.append("VernierApp.swift must decouple full-screen background via .ignoresSafeArea(.all)")
    if "1.0 / 30.0" not in atmo_swift:
        errors.append("WeatherAtmosphere.swift missing 30Hz TimelineView cap (1.0 / 30.0)")
    if "MIN_FRAME_INTERVAL_NANOS" not in atmo_kt:
        errors.append("LiveWeatherAtmosphereLayer.kt missing MIN_FRAME_INTERVAL_NANOS 31Hz cap")


def check_secret_leaks(proj: pathlib.Path, errors: list[str]) -> None:
    secret_patterns = [
        (re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----"), "Embedded private key"),
        (re.compile(r"X-QW-Api-Key[\"']?\s*[:=]\s*[\"'][A-Za-z0-9]{16,}[\"']"), "Hardcoded QWeather API key"),
        (re.compile(r"storePassword\s*=\s*[\"'][^\"']{4,}[\"']"), "Hardcoded keystore password"),
        (re.compile(r"URLQueryItem\s*\(\s*name:\s*\"key\""), "Forbidden QWeather URL query API key parameter"),
        (re.compile(r"addQueryParameter\s*\(\s*\"key\""), "Forbidden QWeather URL query API key parameter"),
    ]
    scan_roots = [proj / "app/src", proj / "ios/Sources", proj / "ios/Tests"]
    for root in scan_roots:
        if not root.exists():
            continue
        for f in root.rglob("*"):
            if not f.is_file() or f.suffix not in {".kt", ".swift", ".metal", ".xml", ".json", ".yml", ".kts"}:
                continue
            text = f.read_text(encoding="utf-8", errors="ignore")
            for pat, label in secret_patterns:
                if pat.search(text):
                    errors.append(f"Security violation ({label}) in {f.relative_to(proj)}")


def check_markdown_links(proj: pathlib.Path, errors: list[str]) -> None:
    md_files = [proj / "AGENTS.md", proj / "README.md"] + sorted((proj / "docs").glob("*.md"))
    link_re = re.compile(r"\[[^\]]+\]\(([^)]+)\)")
    for md in md_files:
        if not md.exists():
            continue
        text = md.read_text(encoding="utf-8")
        for target in link_re.findall(text):
            if target.startswith(("http://", "https://", "mailto:", "#")):
                continue
            clean_target = target.split("#", 1)[0]
            if not clean_target:
                continue
            resolved = (md.parent / clean_target).resolve()
            if not resolved.exists():
                errors.append(f"Broken doc link in {md.relative_to(proj)}: {target}")


def run_preflight(root: pathlib.Path, check_env: bool = True) -> int:
    proj = root
    errors: list[str] = []

    source = proj / "app/src"
    xmls = sorted(source.rglob("*.xml"))
    for xf in xmls:
        try:
            ET.parse(xf)
        except Exception as e:
            errors.append(f"XML parse error in {xf.relative_to(proj)}: {e}")

    kts = sorted(source.rglob("*.kt"))
    for kf in kts:
        raw = kf.read_text(encoding="utf-8")
        if "WebView" in raw:
            errors.append(f"Forbidden WebView reference in {kf.relative_to(proj)}")
        clean = strip_c_like(raw)
        if clean.count("{") != clean.count("}"):
            errors.append(f"Kotlin brace mismatch in {kf.relative_to(proj)}")
        if clean.count("(") != clean.count(")"):
            errors.append(f"Kotlin paren mismatch in {kf.relative_to(proj)}")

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

    swift_count, metal_count = check_ios_sources(proj, errors)
    check_dual_platform_weather_parity(proj, errors)
    check_vma_atlas(proj, errors)
    check_motion_and_stage_manager_guards(proj, errors)
    check_vernier_7_architecture(proj, errors)
    check_secret_leaks(proj, errors)
    check_markdown_links(proj, errors)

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

    print(
        f"[PASS] Dual-platform static gate OK: {len(xmls)} XML, {len(kts)} Kotlin, "
        f"{swift_count} Swift, {metal_count} Metal, 12-state parity, VMA1 atlas, "
        f"iPhone Duo HIG, Stage Manager guards, 0 secrets, doc links verified."
    )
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
