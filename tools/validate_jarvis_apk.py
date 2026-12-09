#!/usr/bin/env python3
"""Fail the build if required Jarvis GLB assets are missing or malformed."""
import json
import struct
import sys
import zipfile
from pathlib import Path

REQUIRED = (
    "assets/models/jarvis_core.glb",
    "assets/models/jarvis_hologram_android.glb",
    "assets/models/jarvis_archive_chamber.glb",
    "assets/models/jarvis_hud_modules.glb",
)

def validate_glb(name, payload):
    if len(payload) < 20 or payload[:4] != b"glTF":
        raise SystemExit(f"Invalid GLB magic/size: {name}")
    version, declared_length = struct.unpack_from("<II", payload, 4)
    if version != 2 or declared_length != len(payload):
        raise SystemExit(f"Invalid GLB header/length: {name}")
    json_length, json_type = struct.unpack_from("<II", payload, 12)
    if json_type != 0x4E4F534A or 20 + json_length > len(payload):
        raise SystemExit(f"Invalid GLB JSON chunk: {name}")
    try:
        document = json.loads(payload[20:20 + json_length].decode("utf-8").rstrip(" \\t\\r\\n\\0"))
    except (UnicodeDecodeError, json.JSONDecodeError) as error:
        raise SystemExit(f"Invalid GLB JSON document: {name}: {error}") from error
    if not document.get("meshes") or not document.get("nodes") or not document.get("scenes"):
        raise SystemExit(f"GLB has no renderable scene graph: {name}")
    if not document.get("accessors") or not document.get("bufferViews"):
        raise SystemExit(f"GLB has no geometry buffers: {name}")
    if any("uri" in buffer for buffer in document.get("buffers", [])):
        raise SystemExit(f"GLB unexpectedly references an external buffer: {name}")
    if not any(mesh.get("primitives") for mesh in document["meshes"]):
        raise SystemExit(f"GLB has no mesh primitives: {name}")
    return len(document["meshes"]), len(document["nodes"])

apk = Path(sys.argv[1])
if not apk.is_file():
    raise SystemExit(f"APK not found: {apk}")
with zipfile.ZipFile(apk) as archive:
    names = set(archive.namelist())
    missing = [name for name in REQUIRED if name not in names]
    if missing:
        raise SystemExit("Missing APK assets: " + ", ".join(missing))
    for name in REQUIRED:
        payload = archive.read(name)
        mesh_count, node_count = validate_glb(name, payload)
        if name.endswith("jarvis_hud_modules.glb") and mesh_count < 5:
            raise SystemExit("HUD module asset must contain at least five material-separated 3D mesh groups")
        print(f"OK {name}: {len(payload)} bytes, {mesh_count} meshes, {node_count} nodes")
print(f"APK asset validation passed: {apk.stat().st_size} bytes")
