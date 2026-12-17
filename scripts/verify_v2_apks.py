#!/usr/bin/env python3
"""Audit standalone EchoDebug packages or a local production module without device access."""
import argparse
import os
from pathlib import Path
import platform
import re
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SDK = Path(os.environ["ANDROID_HOME"])


def require(condition, message):
    if not condition:
        raise SystemExit("FAIL " + message)


def resolve_build_tools(sdk_root: Path) -> Path:
    bt_root = sdk_root / "build-tools"
    candidates = []
    if bt_root.is_dir():
        for child in bt_root.iterdir():
            if child.is_dir() and (child / "aapt2").exists() and (child / "zipalign").exists():
                parts = [int(p) if p.isdigit() else 0 for p in re.split(r"[._-]", child.name)]
                candidates.append((parts, child))
    require(candidates, f"no usable Android build-tools found under {bt_root}")
    candidates.sort(key=lambda item: item[0], reverse=True)
    return candidates[0][1]


def resolve_readelf(sdk_root: Path) -> Path:
    ndk_root = sdk_root / "ndk"
    ndk_dirs = sorted([d for d in ndk_root.iterdir() if d.is_dir()], reverse=True) if ndk_root.is_dir() else []
    preferred_host = {
        "darwin": ["darwin-arm64", "darwin-x86_64"],
        "linux": ["linux-x86_64", "linux-aarch64"],
    }.get(platform.system().lower(), [])
    for ndk_dir in ndk_dirs:
        prebuilt = ndk_dir / "toolchains/llvm/prebuilt"
        if not prebuilt.is_dir():
            continue
        ordered = [prebuilt / h for h in preferred_host] + sorted(prebuilt.iterdir())
        for host_dir in ordered:
            candidate = host_dir / "bin/llvm-readelf"
            if candidate.exists():
                return candidate
    raise SystemExit(f"FAIL llvm-readelf not found under {ndk_root}")


TOOLS = resolve_build_tools(SDK)
READELF = resolve_readelf(SDK)
IDENTITY = "com.melonhu.echodebug"


def run(*args):
    return subprocess.check_output(args, text=True, errors="replace")


def audit(abi, apk, identity=IDENTITY):
    size = apk.stat().st_size
    require(0 < size < 30_000_000, f"{abi} APK size {size}")
    badging = run(TOOLS / "aapt2", "dump", "badging", apk)
    require(badging.startswith(f"package: name='{identity}' "), "unexpected application ID")
    label = "EchoDebug" if identity == IDENTITY else "回响之石"
    require(f"application-label:'{label}'" in badging, "wrong label")
    manifest = run(TOOLS / "aapt", "dump", "xmltree", apk, "AndroidManifest.xml")
    other = "com.melonhu.echovault" if identity == IDENTITY else IDENTITY
    require(f'"{identity}.bridge"' in manifest and f"{other}.bridge" not in manifest, "bridge")
    components = re.split(r"\n      E: ", manifest)
    for component in ("EchoKeepAliveService", "EchoInCallService", "DirectBootReceiver",
                      "EchoBridgeProvider", "ShredReceiver", "GuardianControlService"):
        matches = [item for item in components if f'.{component}"' in item]
        require(len(matches) == 1 and '":guardian"' in matches[0], component)
        if component == "GuardianControlService":
            require(re.search(r"android:exported.*=\(type 0x12\)0x0\s", matches[0]), "control exposed")
    ai = [part for part in components if '.AiInferenceService"' in part]
    require(len(ai) == 1 and '":ai"' in ai[0], "inference service")
    require(re.search(r"android:exported.*=\(type 0x12\)0x0\s", ai[0]), "inference service exposed")
    run(TOOLS / "zipalign", "-c", "-P", "16", "4", apk)
    run(TOOLS / "apksigner", "verify", apk)
    callbacks = set()
    libraries = set()
    xposed_meta = set()
    with tempfile.TemporaryDirectory() as directory, zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            require(not name.startswith("assets/models/"), name)
            require(not name.lower().endswith((".mnn", ".onnx", ".gguf", ".wav", ".opus", ".enc", "tokens.txt")), name)
            if name in ("META-INF/xposed/module.prop", "META-INF/xposed/java_init.list", "META-INF/xposed/scope.list"):
                xposed_meta.add(name)
                if name == "META-INF/xposed/module.prop":
                    prop_text = archive.read(name).decode("utf-8", errors="replace")
                    require("targetApiVersion=102" in prop_text, "libxposed 102 targetApiVersion missing")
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
                    hook = None
                    for line in process.stdout:
                        if "Class descriptor" in line:
                            if "Lcom/echovault/xposed/SystemServerHook$" in line:
                                hook = "server"
                            elif "Lcom/echovault/xposed/SystemUiPrivacyHook$" in line:
                                hook = "systemui"
                            elif "Lcom/echovault/xposed/VoipAudioHook$" in line:
                                hook = "voip"
                            else:
                                hook = None
                            if "Lcom/echovault/xposed/HookEntry;" in line:
                                callbacks.add("entry")
                            if "Lcom/echovault/xposed/SystemServerHook;" in line:
                                callbacks.add("server")
                            if "Lcom/echovault/xposed/SystemUiPrivacyHook;" in line:
                                callbacks.add("systemui")
                            if "Lcom/echovault/xposed/AntiKillPolicy;" in line:
                                callbacks.add("antikill")
                            if "Lcom/echovault/xposed/VoipAudioHook;" in line:
                                callbacks.add("voip")
                            if "Lcom/echovault/xposed/IpcBridgeClient;" in line:
                                callbacks.add("client")
                            if "Lio/github/libxposed/service/XposedProvider;" in line:
                                callbacks.add("service_provider")
                        elif hook and "name " in line:
                            if "'intercept'" in line:
                                callbacks.add(f"{hook}:intercept")
                    require(process.wait() == 0, "dexdump")
    require({"libechovault_jni.so", "libc++_shared.so", "libsqlcipher.so", "libsherpa-onnx-jni.so",
             "libonnxruntime.so", "libechovault_llm.so", "libechovault_search.so"} <= libraries, "required libraries missing")
    require(xposed_meta == {
        "META-INF/xposed/module.prop",
        "META-INF/xposed/java_init.list",
        "META-INF/xposed/scope.list",
    }, f"libxposed metadata missing: {sorted(xposed_meta)}")
    require(callbacks == {
        "entry", "server", "systemui", "antikill", "voip", "client", "service_provider",
        "server:intercept", "systemui:intercept", "voip:intercept",
    }, f"Xposed callback missing: {sorted(callbacks)}")
    print(f"PASS {abi} {size} bytes, {len(libraries)} libraries, signature, identity, ZIP and Xposed")
    return libraries


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--module", type=Path)
    parser.add_argument("--abi", choices=("arm64-v8a", "x86_64"), default="arm64-v8a")
    args = parser.parse_args()
    if args.module:
        with zipfile.ZipFile(args.module) as archive, tempfile.TemporaryDirectory() as directory:
            entry = "system/priv-app/EchoVault/EchoVault.apk"
            require([path for path in archive.namelist() if path.endswith(".apk")] == [entry], "APK entries")
            require(archive.testzip() is None and 0 < args.module.stat().st_size < 64_000_000, "module")
            for required_entry in (
                "module.prop",
                "customize.sh",
                "service.sh",
                "uninstall.sh",
                "system/etc/permissions/privapp-permissions-echovault.xml",
                "system/etc/sysconfig/echovault-sysconfig.xml",
            ):
                require(archive.read(required_entry) == (ROOT / "magisk-module" / required_entry).read_bytes(), required_entry)
            extracted_apk = Path(archive.extract(entry, directory))
            expected_libs = audit(args.abi, extracted_apk, "com.melonhu.echovault")
            lib_arch = "arm64" if args.abi == "arm64-v8a" else "x86_64"
            lib_prefix = f"system/priv-app/EchoVault/lib/{lib_arch}/"
            zip_libs = {
                name.removeprefix(lib_prefix): name
                for name in archive.namelist()
                if name.startswith(lib_prefix) and name.endswith(".so")
            }
            require(expected_libs <= set(zip_libs.keys()),
                    f"missing pre-extracted priv-app native libs: {sorted(expected_libs - set(zip_libs.keys()))}")
            with zipfile.ZipFile(extracted_apk) as inner_apk:
                for so_name in expected_libs:
                    require(
                        archive.read(zip_libs[so_name]) == inner_apk.read(f"lib/{args.abi}/{so_name}"),
                        f"mismatched native lib in module: {so_name}",
                    )
            print(f"PASS module {args.module.stat().st_size} bytes (+{len(zip_libs)} pre-extracted libs in {lib_prefix})")
    else:
        for target in ("arm64-v8a", "x86_64"):
            audit(target, ROOT / f"app/build/outputs/apk/debug/app-{target}-debug.apk")
