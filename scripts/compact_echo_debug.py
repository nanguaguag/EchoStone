#!/usr/bin/env python3
"""Recompress EchoDebug APK entries without changing their contents or signing identity."""
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile


def run(*command, **kwargs):
    return subprocess.check_output(command, **kwargs)


def payload(path):
    with zipfile.ZipFile(path) as archive:
        return [(name, hashlib.sha256(archive.read(name)).digest()) for name in sorted(archive.namelist())]


def compact(apk, tools, keystore, alias):
    signer = tools / "apksigner"
    identity = run(tools / "aapt2", "dump", "badging", apk)
    if not (identity.startswith(b"package: name='com.melonhu.echodebug' ") or
            identity.startswith(b"package: name='com.melonhu.echovault' ")):
        raise ValueError("Unexpected APK identity")
    cert = run(signer, "verify", "--print-certs", apk)
    with tempfile.TemporaryDirectory(dir=apk.parent) as temp:
        raw, aligned, signed = [Path(temp) / name for name in ("raw.apk", "aligned.apk", "signed.apk")]
        with zipfile.ZipFile(apk) as original, zipfile.ZipFile(raw, "w") as target:
            for entry in original.infolist():
                data = original.read(entry)
                entry.extra = b""
                target.writestr(entry, data, compresslevel=9)
        run(tools / "zipalign", "-P", "16", "4", raw, aligned)
        run(signer, "sign", "--ks", keystore, "--ks-key-alias", alias, "--ks-pass", "stdin",
            "--v1-signing-enabled", "false", "--v4-signing-enabled", "false", "--out", signed, aligned, input=sys.stdin.buffer.readline())
        after = run(signer, "verify", "--print-certs", signed)
        if cert != after:
            raise ValueError(f"Certificate report changed {len(cert)} vs {len(after)}")
        changed = set(payload(apk)) ^ set(payload(signed))
        if changed:
            raise ValueError(f"APK payload changed {[name for name, _ in changed][:8]}")
        run(tools / "zipalign", "-c", "-P", "16", "4", signed)
        os.replace(signed, apk)


if __name__ == "__main__":
    compact(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3], sys.argv[4])
