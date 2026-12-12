#!/usr/bin/env python3
"""Audit both standalone EchoDebug packages without contacting a device."""
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SDK = Path(os.environ["ANDROID_HOME"])
TOOLS = SDK / "build-tools/36.0.0"
READELF = SDK / "ndk/28.2.13676358/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf"
IDENTITY = "com.melonhu.echodebug"


def require(condition, message):
    if not condition:
        raise SystemExit("FAIL " + message)


def run(*args):
    return subprocess.check_output(args, text=True, errors="replace")


def audit(abi):
    apk = ROOT / f"app/build/outputs/apk/debug/app-{abi}-debug.apk"
    size = apk.stat().st_size
    require(0 < size < 20_000_000, f"{abi} APK size {size}")
    badging = run(TOOLS / "aapt2", "dump", "badging", apk)
    require(badging.startswith(f"package: name='{IDENTITY}' "), "unexpected application ID")
    require("application-label:'EchoDebug'" in badging, "wrong label")
    manifest = run(TOOLS / "aapt", "dump", "xmltree", apk, "AndroidManifest.xml")
    require(f'"{IDENTITY}.bridge"' in manifest and "com.melonhu.echovault.bridge" not in manifest, "bridge")
    require('":ai"' in manifest and "AiInferenceService" in manifest, "inference service")
    run(TOOLS / "zipalign", "-c", "-P", "16", "4", apk)
    run(TOOLS / "apksigner", "verify", apk)
    callbacks = set()
    libraries = set()
    with tempfile.TemporaryDirectory() as directory, zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            require(not name.endswith((".onnx", ".gguf", ".wav", ".opus", ".enc", "tokens.txt")), name)
            if name.endswith(".so"):
                require(name.startswith(f"lib/{abi}/"), "foreign ABI " + name)
                binary = archive.extract(name, directory)
                headers = run(READELF, "-lW", binary)
                loads = [line.split()[-1] for line in headers.splitlines() if line.strip().startswith("LOAD ")]
                require(loads and set(loads) == {"0x4000"}, name)
                libraries.add(Path(name).name)
                print(f"{name} {len(loads)} LOAD 0x4000")
            if re.fullmatch(r"classes[0-9]*\.dex", name):
                dex = archive.extract(name, directory)
                # Stream dexdump to avoid holding a full framework dump in memory.
                with subprocess.Popen([TOOLS / "dexdump", dex], stdout=subprocess.PIPE,
                                      text=True, errors="replace") as process:
                    hook = False
                    for line in process.stdout:
                        if "Class descriptor" in line:
                            hook = "Lcom/echovault/xposed/SystemServerHook$" in line
                            if "Lcom/echovault/xposed/IpcBridgeClient;" in line:
                                callbacks.add("client")
                        elif hook and "name " in line:
                            for method in ("beforeHookedMethod", "afterHookedMethod"):
                                if f"'{method}'" in line:
                                    callbacks.add(method)
                    require(process.wait() == 0, "dexdump")
    require({"libechovault_jni.so", "libc++_shared.so", "libsqlcipher.so", "libsherpa-onnx-jni.so",
             "libonnxruntime.so"} <= libraries, "required libraries missing")
    require(callbacks == {"client", "beforeHookedMethod", "afterHookedMethod"}, "Xposed callback missing")
    print(f"PASS {abi} {size} bytes, {len(libraries)} libraries, signature, identity, ZIP and Xposed")


if __name__ == "__main__":
    for target in ("arm64-v8a", "x86_64"):
        audit(target)
