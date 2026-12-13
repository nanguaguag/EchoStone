#!/usr/bin/env python3
"""Verify source dependencies, then publish only compile-time files into the build cache."""
import hashlib
import io
import os
from pathlib import Path
import re
import urllib.request
import zipfile

root = Path(__file__).resolve().parents[1]
cache = root / ".gradle/search"
cache.mkdir(parents=True, exist_ok=True)
versions = dict(re.findall(r'^(\w+) = "([^"]+)"', (root / "gradle/libs.versions.toml").read_text(), re.M))


def atomic_write(target: Path, content: bytes):
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_name(target.name + f".tmp.{os.getpid()}")
    tmp.write_bytes(content)
    os.replace(tmp, target)


def source(name, url, digest):
    path = cache / name
    expected = versions[digest]
    if path.exists():
        data = path.read_bytes()
        if hashlib.sha256(data).hexdigest() == expected:
            return data
        path.unlink(missing_ok=True)
    with urllib.request.urlopen(url, timeout=90) as response:
        data = response.read()
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError(f"Source checksum mismatch: {name}")
    atomic_write(path, data)
    return data


def extract(data, prefix, files):
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        for name in files:
            output = cache / name
            content = archive.read(prefix + name)
            if not output.exists() or output.read_bytes() != content:
                atomic_write(output, content)


vec = versions["sqliteVec"]
sql = versions["sqliteHeaders"]
ort = versions["ortHeaders"]
extract(source("vec.zip", f"https://github.com/asg017/sqlite-vec/releases/download/v{vec}/"
               f"sqlite-vec-{vec}-amalgamation.zip", "sqliteVecDigest"), "", ["sqlite-vec.c", "sqlite-vec.h"])
extract(source("sql.zip", f"https://www.sqlite.org/2025/sqlite-amalgamation-{sql}.zip", "sqliteHeadersDigest"),
        f"sqlite-amalgamation-{sql}/", ["sqlite3.h", "sqlite3ext.h"])
for header, digest in [("c_api", "ortApiDigest"), ("ep_c_api", "ortEpDigest"), ("error_code", "ortErrorDigest")]:
    name = f"onnxruntime_{header}.h"
    source(name, f"https://raw.githubusercontent.com/microsoft/onnxruntime/v{ort}/"
           f"include/onnxruntime/core/session/{name}", digest)

tag = versions["llamaSource"]
llama = source("llama.zip", f"https://codeload.github.com/ggml-org/llama.cpp/zip/refs/tags/{tag}", "llamaDigest")
with zipfile.ZipFile(io.BytesIO(llama)) as archive:
    for entry in archive.infolist():
        if entry.is_dir():
            continue
        name = entry.filename.split("/", 1)[1]
        if "/" in name and not name.startswith(("src/", "ggml/", "include/", "cmake/")):
            continue
        output = cache / "llama" / name
        content = archive.read(entry)
        if not output.exists() or output.read_bytes() != content:
            atomic_write(output, content)
