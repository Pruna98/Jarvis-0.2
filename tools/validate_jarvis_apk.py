#!/usr/bin/env python3
"""Fail the build if required Jarvis 3D assets are missing or malformed."""
import gzip
import struct
import sys
import zipfile
from pathlib import Path

apk = Path(sys.argv[1])
required = [
    "assets/models/jarvis_core.glb.gz",
    "assets/models/jarvis_hologram_android.glb.gz",
    "assets/models/jarvis_archive_chamber.glb.gz",
]
if not apk.is_file():
    raise SystemExit(f"APK not found: {apk}")
with zipfile.ZipFile(apk) as archive:
    names = set(archive.namelist())
    missing = [name for name in required if name not in names]
    if missing:
        raise SystemExit("Missing APK assets: " + ", ".join(missing))
    for name in required:
        payload = gzip.decompress(archive.read(name))
        if len(payload) < 20 or payload[:4] != b"glTF":
            raise SystemExit(f"Invalid GLB payload: {name}")
        version, declared_length = struct.unpack_from("<II", payload, 4)
        if version != 2 or declared_length != len(payload):
            raise SystemExit(f"Invalid GLB header/length: {name}")
        print(f"OK {name}: {len(payload)} bytes uncompressed")
print(f"APK asset validation passed: {apk.stat().st_size} bytes")
